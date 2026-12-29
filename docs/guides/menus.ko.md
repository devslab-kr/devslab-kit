# 동적 메뉴

**동적 메뉴**는 사용자마다 자기 권한으로 볼 수 있는 항목만 보이는 내비게이션 트리입니다. 전체
메뉴를 **한 번만** 정의하고 항목마다 필요 권한을 붙여 두면, kit이 사용자마다 걸러진 사본을
내려줍니다. 프론트엔드 곳곳에 `v-if="canSeeX"`를 흩뿌릴 필요가 없습니다.

처음이면 [튜토리얼](../getting-started/tutorial.md)부터 — 이 가이드는 권한 몇 개가 정의된
실행 중인 앱이 있다고 가정합니다.

## 개념 잡기

```
한 번 정의 (테넌트 단위)              kit이 요청마다 필터링            화면 렌더링
─────────────────────────            ────────────────────            ──────────
Dashboard   (권한 없음)        ┐
Users       (user.read 필요)   ├──►  menusFor(현재 사용자)  ──►   MenuTree JSON
  └ Invite  (user.write 필요)  │     못 보는 항목 제거,             → 사이드바
Billing     (billing.read 필요)┘     빈 가지 정리
```

세 부분으로 나뉩니다:

1. **메뉴 항목**은 kit에 저장됩니다(한 줄에 라벨, 경로, 선택적 `requiredPermission`, 표시
   순서, 중첩용 선택적 부모).
2. **`MenuProvider`**가 특정 사용자 기준 트리를 만듭니다 — `requiredPermission`이 없는 사용자
   에게서 항목을 **빼고**, 그 결과 비어 버린 가지를 **정리**합니다.
3. **프론트엔드**는 걸러진 트리를 받아 그대로 그립니다. 가시성을 스스로 판단하지 않습니다.

## 1단계 — 메뉴 항목 정의

항목마다: `code`(고정 id), `label`(사용자가 보는 글자), `path`(링크 위치), 선택적 `icon`,
선택적 `requiredPermission`, `displayOrder`, 선택적 `parentId`(최상위면 생략).

=== "관리자 콘솔"

    1. [관리자 콘솔](admin-console.md) → **Menus** 열기.
    2. **New** 클릭 후 label / path / icon 입력.
    3. **Required permission**에서, 이 항목을 보려면 가져야 할 권한 선택(비우면 "모두에게").
    4. 중첩하려면 새 항목의 **Parent**를 기존 항목으로 설정.
    5. 드래그로 순서 변경 — `displayOrder`로 저장됩니다.

    전체 화면은 [관리자 콘솔 가이드 → Menus](admin-console.md#menus) 참고.

=== "REST API"

    ```bash
    # user.read 보유자에게만 보이는 최상위 "Users" 항목:
    curl -X POST localhost:8080/admin/api/v1/menus \
      -H 'Authorization: Bearer <token>' \
      -H 'Content-Type: application/json' \
      -d '{
            "tenantId": "default",
            "code": "users",
            "label": "Users",
            "path": "/users",
            "icon": "pi pi-users",
            "requiredPermission": "user.read",
            "displayOrder": 20,
            "parentId": null
          }'
    ```

    `requiredPermission`과 `parentId`는 선택 — 공개·최상위 항목이면 생략(또는 `null`).
    `menus` 리소스 전체(목록, 트리, 수정, 삭제)는 [관리자 REST API](../reference/admin-api.md) 참고.

## 2단계 — 걸러진 트리를 프론트엔드에 내려주기

현재 사용자의 트리를 돌려주는 엔드포인트 하나를 두세요. 필터링은 kit이 하니, `menusFor`가
주는 걸 그대로 반환하면 됩니다:

```java
// src/main/java/com/example/myapp/NavController.java
import kr.devslab.kit.menu.MenuProvider;
import kr.devslab.kit.menu.MenuTree;
import kr.devslab.kit.identity.CurrentUserProvider;

@RestController
class NavController {

    private final MenuProvider menus;
    private final CurrentUserProvider users;

    NavController(MenuProvider menus, CurrentUserProvider users) {
        this.menus = menus;
        this.users = users;
    }

    @GetMapping("/api/nav")
    MenuTree nav() {
        return menus.menusFor(users.current().orElseThrow());
    }
}
```

응답은 `MenuTree` — 루트 `MenuItem` 목록이고, 각 항목의 허용된 자식이 `children` 아래에
중첩됩니다:

```json
{
  "roots": [
    { "code": "dashboard", "label": "Dashboard", "path": "/", "icon": "pi pi-home",
      "requiredPermission": null, "children": [] },
    { "code": "users", "label": "Users", "path": "/users", "icon": "pi pi-users",
      "requiredPermission": "user.read", "children": [
        { "code": "users.invite", "label": "Invite", "path": "/users/invite",
          "icon": "pi pi-user-plus", "requiredPermission": "user.write", "children": [] }
      ] }
  ]
}
```

`user.read`가 **없는** 사용자에게는 `users` 노드 자체가 안 보이고 — 유일한 자식도 같이
사라지므로 — 덩그러니 남는 게 없습니다.

## 3단계 — 화면에 그리기

프론트엔드는 트리를 그대로 렌더링합니다. 최소 예:

```vue
<script setup>
import { ref, onMounted } from 'vue'
import axios from 'axios'
const roots = ref([])
onMounted(async () => { roots.value = (await axios.get('/api/nav')).data.roots })
</script>

<template>
  <nav>
    <RouterLink v-for="item in roots" :key="item.code" :to="item.path">
      <i :class="item.icon" /> {{ item.label }}
      <!-- 중첩 메뉴는 item.children 재귀 -->
    </RouterLink>
  </nav>
</template>
```

## 캐싱

사용자별 트리는 공유 [캐시](cache.md)에 (user id 키로) 캐시되어, 반복되는 내비게이션 요청
마다 다시 계산하지 않습니다.

트리를 계산하는 데 쓰인 것이 kit의 서비스(admin API와 콘솔이 쓰는 경로)를 통해 바뀌면 kit이
메뉴 캐시를 비웁니다:

- 메뉴 항목을 생성, 수정, 삭제할 때
- 역할이나 권한을 삭제할 때, 역할에 권한을 부여하거나 회수할 때
- 사용자나 그룹에 역할을 배정하거나 해제할 때
- 사용자가 그룹에 들어가거나 나올 때, 그룹을 삭제할 때
- 사용자를 삭제할 때
- 설정 동기화 import를 적용할 때

부여 하나가 몇 명에게 영향을 줄지 알 수 없으므로, 사용자별 항목이 아니라 메뉴 캐시 전체를
비웁니다. 무효화는 변경이 커밋된 뒤에 실행되며, 한 트랜잭션에서 몇 번을 바꾸든 **트랜잭션마다
한 번**입니다(설정 import는 부여마다가 아니라 한 번만 캐시를 비움). 트랜잭션이 롤백되면 비우지
않습니다.

한계:

- `cache.type: in-memory`에서는 변경을 수행한 노드의 캐시만 비워집니다. 다른 노드는 항목이
  만료될 때까지 그대로 갖고 있습니다. 노드가 둘 이상이면 `redis`를 쓰세요.
- 데이터베이스에서 직접 바꾼 행, 또는 kit의 서비스가 아니라 리포지토리로 바꾼 내용은 아무것도
  무효화하지 않습니다.
- kit의 서비스를 예전 생성자(`ApplicationEventPublisher` 없는 것)로 직접 만들면 변경을 알리지
  않으므로 무효화도 일어나지 않습니다.
- 변경이 커밋되기 전에 시작된 메뉴 요청은, 이전 상태로 만든 트리를 캐시가 비워진 직후에 저장할 수
  있습니다. 그 항목은 다음 변경이나 만료 때까지 남습니다.

트리는 호출 스레드에 로그인한 사람이 아니라 **`menusFor(user)`에 넘긴 사용자**의 권한으로
걸러집니다. 이를 위해 커스텀 `PermissionChecker`는 `permissionCodesOf(UserId)`를 구현해야
합니다. 기본 메서드는 `UnsupportedOperationException`을 던져, 구현이 빠졌을 때 엉뚱한 사용자
기준으로 조용히 답하는 일이 없게 합니다. `PermissionChecker` 빈이 이 메서드를 구현하지 않았으면
애플리케이션이 기동할 때 경고를 남깁니다.

메뉴는 자기 자신의 상위 메뉴가 될 수 없습니다. `MenuAdminService.replace`는 메뉴를 자기 자신이나
자기 하위 메뉴 아래로 옮기는 것을 거부하고, 설정 import는 `parentCode`가 고리를 이루는 번들을
거부합니다. 트리는 루트에서부터 아래로 만들어지므로, 고리에 속한 메뉴와 그 아래의 모든 메뉴는
화면에 나오지 않게 되기 때문입니다.

!!! note "의존 방향"
    메뉴는 권한을 참조하지만, 권한은 메뉴를 전혀 모릅니다 — 의존이 거꾸로 뒤집히지 않습니다
    (핵심 [설계 원칙](../index.md#why-a-starter)).

## 더 보기

- [Access (RBAC + ABAC)](access.md) — 항목에 붙일 권한을 정의.
- [관리자 콘솔 → Menus](admin-console.md#menus) — 트리 편집기.
- [관리자 REST API](../reference/admin-api.md) — `menus` 리소스.
