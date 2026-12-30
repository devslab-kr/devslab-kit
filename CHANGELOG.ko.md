# 변경 이력 (Changelog)

이 프로젝트의 주요 변경 사항을 기록합니다.

형식은 [Keep a Changelog](https://keepachangelog.com/ko/1.1.0/)를 따르며,
[유의적 버전(SemVer)](https://semver.org/lang/ko/)을 준수합니다.

라이브러리 메이저는 Spring Boot 메이저와 정렬됩니다: `4.x.y`는 Spring Boot 4.x를 대상으로 합니다.

English: [CHANGELOG.md](CHANGELOG.md)

## [Unreleased]

## [0.6.0] — 2026-12-30

보안 강화. **아래 항목 가운데 여러 개는 동작을 바꾸며 업그레이드할 때 조치가 필요합니다.** 해당
항목에는 표시를 달고 마이그레이션 방법을 적었습니다.

### Security
- **동작 변경: JWT 서명 시크릿에 기본값이 없습니다.** 0.5.0까지는
  `devslab.kit.identity.jwt.secret`을 설정하지 않으면 공개된 플레이스홀더 값을 썼습니다. 이
  프로퍼티를 빠뜨린 애플리케이션은 누구나 읽을 수 있는 키로 토큰에 서명한 셈입니다. 이제 시크릿이
  없거나, 32바이트보다 짧거나, 그 플레이스홀더와 같으면 프로퍼티 이름을 알려 주며 기동에
  실패합니다. 튜토리얼과 샘플 애플리케이션에 적혀 있던 예시 값
  (`dev-only-change-me-32-bytes-minimum!`, `dev-only-32byte-jwt-key-please-override!`)도
  똑같이 공개된 값입니다. 로컬 개발에서는 계속 쓸 수 있지만, 이름이 `prod` 또는 `production`인
  프로파일(대소문자 구분 없음)이 활성화된 상태에서 이 값을 쓰면 기동을 거부합니다. 튜토리얼은 이제
  시크릿을 `DEVSLAB_JWT_SECRET`에서 읽습니다.
  *마이그레이션:* 테스트를 포함한 모든 환경에서 `devslab.kit.identity.jwt.secret`을 32바이트
  이상의 무작위 값으로 설정하세요(예: `openssl rand -base64 48`). 플레이스홀더로 운영하고
  있었다면 지금까지 발급된 토큰은 모두 위조 가능했다고 보아야 합니다. 시크릿을 바꾸면 그 토큰들은
  무효가 됩니다.
- **동작 변경: 설정 동기화에 권한과 허용된 프로파일이 필요합니다.** `GET /config/export`와
  `POST /config/import`는 인증만 되면 누구나 호출할 수 있었습니다. 이제 `admin.config.sync`를
  요구합니다(토큰이 없으면 `401`, 권한이 없으면 `403`). 최초 관리자 부트스트랩이
  `PLATFORM_ADMIN`에 이 권한을 부여하며 기존 설치에도 적용됩니다. 환경 가드는 `prod` /
  `production` 차단 목록에서 허용 목록(`devslab.kit.config-sync.allowed-profiles`, 기본
  `[local, dev]`)으로 바뀌었습니다. `enabled=true`일 때 활성 프로파일이 목록에 없으면 기동에
  실패하며, 활성 프로파일이 **없는** 환경도 더 이상 기동하지 않습니다. 이름이 `prod` 또는
  `production`인 프로파일은 대소문자가 어떻든(`Prod`, `PRODUCTION`) 허용된 프로파일 옆에 있어도
  이 기능을 막습니다. 같은 철자로 그 이름을 목록에 넣었을 때만 예외입니다.
  *마이그레이션:* 설정 동기화를 써야 하는 역할에 `admin.config.sync`를 부여하세요(부트스트랩이
  켜져 있으면 `PLATFORM_ADMIN`은 할 일이 없습니다). `local` / `dev` 밖에서 설정 동기화를 켠다면
  그 프로파일을 `allowed-profiles`에 넣거나 기본 프로파일 중 하나로 실행하세요.
- **동작 변경: 로그인 실패가 이제 집계되고, 계정이 잠깁니다.** 실패 횟수와 잠금은 거부된
  로그인이 롤백하는 트랜잭션 안에서 기록됐기 때문에, `max-failed-attempts`와
  `lockout-duration`이 한 번도 적용되지 않았습니다. 이제 로그인이 예외를 던져도 기록은
  커밋됩니다. 설정한 횟수만큼 실패하면 계정이 잠기고, `lockedUntil`이 지켜지며, 로그인에
  성공하면 횟수가 초기화됩니다. 로그인을 시도하는 동안 데이터베이스에서 그 계정 행을 잠그므로,
  동시에 보낸 틀린 비밀번호도 하나씩 집계됩니다. 정확히 `max-failed-attempts`번째에 계정이
  잠기고, 잠겨 있는 동안에는 비밀번호를 더 비교하지 않습니다. 따라서 같은 계정에 대한 로그인
  시도는 차례로 처리됩니다.
  *마이그레이션:* 이제 실제로 계정이 잠깁니다. 기본값으로는 비밀번호를 5번 틀리면 15분 동안입니다.
  업그레이드 전에 `devslab.kit.identity.max-failed-attempts`와 `lockout-duration`을 검토하고,
  지원 담당자에게 잠긴 계정 문의가 생길 수 있음을 알리세요. 일찍 풀어 주려면
  `PUT /admin/api/v1/users/{id}/unlock`(또는 콘솔)을 쓰며, 이때 실패 횟수도 지워집니다.
  *열린 세션:* 이 일시 잠금은 `lockedUntil`이 지날 때까지 새 로그인을 거부합니다(`401`). 이미
  열린 세션은 끝내지 **않습니다**. 로그인 id만 알면 누구나 비밀번호를 몇 번 틀려 이 잠금을 걸 수
  있으므로, 잠금이 로그아웃까지 시킨다면 모르는 사람이 아무 사용자의 세션이나 마음대로 끊을 수
  있게 됩니다. 관리자가 건 잠금(`PUT /users/{id}/lock`)은 다릅니다. 끝나는 시각이 없고, 열린
  세션을 다음 요청에서 끝내며, 일시 잠금을 대체하고, 누군가 잠금을 풀 때까지 유지됩니다.
  *참고:* `LocalLoginService.login`을 여러분의 트랜잭션 안에서 호출하고 그 트랜잭션을 롤백하면
  기록도 함께 롤백됩니다.
- **동작 변경: 계정이 유효하지 않게 되면 토큰도 멈춥니다.** 지금까지 토큰은 계정이 삭제,
  비활성화, 잠금 처리되거나 비밀번호가 변경 또는 초기화된 뒤에도 만료될 때까지 유효했습니다. 이제
  admin API 요청마다 계정을 확인하고(기본 키 조회 한 번, 캐시하지 않음), 계정이 없거나,
  `ACTIVE`가 아니거나, 잠겨 있거나, 토큰 발급 뒤에 비밀번호가 바뀌었으면 `401`로 답합니다.
  `auth/change-password`는 변경을 수행한 세션이 쓸 새 토큰을 돌려줍니다.
  *마이그레이션:* 클라이언트는 `401`을 받으면 다시 로그인해야 합니다. `platform_user_account`에
  없는 사용자 id로 서명된 토큰은 admin API에서 더 이상 받아들여지지 않습니다. 커스텀
  `AuthTokenService`는 발급 시각을 알 수 있도록 새 `verify(String)`을 구현하세요. 기본 구현을
  그대로 두면, 비밀번호를 한 번이라도 바꾼 계정의 토큰은 거부됩니다. 토큰의 시각은 초 단위이므로
  비밀번호 변경과 같은 초 안에서 변경 직전에 발급된 토큰은 계속 유효합니다. 비교에는 애플리케이션의
  시계를 쓰므로, 노드끼리 시계가 어긋나 있으면 그 차이만큼 이 구간이 넓어집니다.
  *세션을 끝내는 잠금:* 관리자가 건 잠금(`PUT /users/{id}/lock`)뿐입니다. 로그인 실패로 걸리는
  일시 잠금은 새 로그인만 거부하고 열린 세션은 그대로 둡니다. 다음 항목을 보세요.
- **동작 변경: 인증되지 않은 admin API 요청은 `403`이 아니라 `401`을 받습니다.** 토큰이 없거나,
  유효하지 않거나, 만료됐거나, 더 이상 쓸 수 없는 토큰의 요청은 `401`입니다. `403`은 이제 언제나
  "인증은 됐지만 허용되지 않음"을 뜻합니다.
  *마이그레이션:* `403`을 "다시 로그인"으로 처리하던 클라이언트는 `401`에서 그렇게 하세요.
- **역할, 권한, 사용자를 삭제해도 부여가 남지 않습니다.** 역할을 삭제해도 사용자 배정, 그룹 배정,
  권한 부여가 그대로 남아, 보유자가 그 역할의 권한을 계속 갖고 있었습니다. 이제 서비스가 같은
  트랜잭션에서 종속 행을 지우고, 권한 조회는 역할이 없는 부여를 무시하며, 사용자를 삭제하면 그
  사용자의 역할 배정과 그룹 소속이 지워집니다.
- **동작 변경: 정지된 테넌트의 사용자는 로그인할 수 없습니다.** 테넌트가 등록돼 있고 상태가
  `ACTIVE`가 아니면 로그인이 거부됩니다(`401`, 사유 `TENANT_NOT_ACTIVE`). 정지 전에 발급된
  토큰은 만료될 때까지 계속 동작합니다. 행이 *삭제된* 테넌트는 막히지 않습니다. 테넌트 등록은
  선택 사항이라 행이 없는 id는 통과시키기 때문입니다. 사용자를 막으려면 테넌트를 삭제하지 말고
  정지하거나 보관하세요.
  *마이그레이션:* `LoginFailureReason`으로 분기하는 코드에는 새 상수에 대한 분기가 필요합니다.
- **로그인 실패 메트릭으로 시리즈를 무한히 만들 수 없습니다.**
  `devslab.identity.login.failure`는 인증되지 않은 요청에서 받은 테넌트 id를 태그로 썼습니다.
  이제 기본 테넌트이거나 등록된 테넌트일 때만 그 id를 태그로 쓰고, 그 밖에는 `unknown`을
  씁니다.
- **커스텀 `PermissionChecker` 구현에 대한 동작 변경: `permissionCodesOf(UserId)`를
  구현하세요.** 메뉴 트리는 이제 현재 스레드의 호출자가 아니라 `menusFor(user)`에 넘긴 사용자
  기준으로 걸러지며(다른 사람의 메뉴를 계산하면 호출자 기준의 결과가 나오던 문제), kit의 메뉴
  필터는 이 새 메서드로 그 사용자의 권한을 묻습니다. 기본 구현은
  `UnsupportedOperationException`을 던지므로, 이 메서드를 재정의하지 않은 checker는 모든
  `menusFor(...)` 호출을 실패시킵니다. 애플리케이션은 기동할 때 해당 클래스 이름과 함께 경고를
  남깁니다. kit에 메뉴를 요청하지 않는 애플리케이션은 영향이 없으므로 기동은 계속됩니다.
  *마이그레이션:* `PermissionChecker`에 `permissionCodesOf(UserId)`를 구현하거나, kit의 메뉴를
  쓰지 않는다면 `devslab.kit.menu.enabled=false`로 설정하세요.

### Fixed
- **`TenantContextHolder`가 채워집니다.** 아무도 값을 넣지 않아 `current()`가 늘 비어
  있었습니다. 이제 서블릿 필터가 요청마다 해석된 테넌트를 바인딩하고 요청이 끝나면 비웁니다.
  유효한 kit 토큰이 있으면 토큰의 테넌트를 씁니다. 이 필터는 Spring Security보다 먼저
  실행되고(순서 -101) 요청이 끝나면 홀더를 비우므로, 그보다 앞서 실행된 여러분의 필터가 넣은
  값을 덮어씁니다. 홀더를 직접 채우고 있었다면 그 코드를 지우고 `TenantResolver` 빈을 제공하거나,
  여러분의 `TenantContextFilter` 빈을 정의하세요(kit의 필터를 대체합니다). 홀더는 요청이 어느
  테넌트를 가리키는지를 말할 뿐, 호출자가 그 테넌트로 행동해도 된다는 뜻은 아닙니다. `header`와
  `subdomain` 리졸버에서는, 그리고 유효한 kit 토큰이 없는 모든 요청에서는 이 값이 요청 자체에서
  나옵니다. 인가는 따로 확인하세요.
- **메뉴나 부여가 바뀌면 메뉴 캐시가 비워집니다.** 이전에는 캐시 항목이 만료될 때까지 오래된
  메뉴가 보였습니다. 변경한 트랜잭션이 커밋된 뒤에 메뉴 캐시 전체를 비우며, 한 트랜잭션에서 몇
  번을 바꾸든 한 번만 비우고, 롤백되면 비우지 않습니다. 인메모리 캐시에서는 무효화가 노드
  단위이므로, 노드가 둘 이상이면 Redis를 쓰세요. 커밋 전에 시작된 메뉴 조회는 이전 상태로 만든
  트리를 비운 뒤에 다시 저장할 수 있습니다. 그 항목은 다음 변경이나 만료 때까지 남습니다.
- **설정 import가 멱등합니다.** 부모가 바뀐 메뉴는 이제 실제로 옮겨지고, 번들이 비워 둔
  필드(`path`, `icon`, `requiredPermissionCode`)는 실행할 때마다 updated로 보고되기만 하고
  기록되지 않던 대신 실제로 지워지며, `mirror`는 누군가 아직 갖고 있는 역할을 더 이상 삭제하지
  않습니다. 그룹을 통해 갖고 있는 경우와 다른 테넌트의 사용자나 그룹이 갖고 있는 경우도
  포함됩니다. 같은 번들을 두 번 적용하면 두 번째에는 변경이 보고되지 않습니다.
  **동작 변경:** `merge`는 이제 번들이 비워 둔 메뉴의 `path`, `icon`,
  `requiredPermissionCode`를 지우고, `parentCode`가 없는 메뉴를 루트로 옮깁니다. 번들은 거기에
  적힌 각 메뉴의 전체 정의입니다.
  **동작 변경:** 메뉴의 부모가 고리를 이루게 되는 import(`a`가 `b` 아래, `b`가 `a` 아래. 길이와
  상관없고, 번들에 없는 메뉴의 저장된 부모를 거치는 경우도 포함)는 dry-run에서도 통째로 `400`으로
  거부되며 아무것도 기록되지 않습니다. 이전에는 그런 고리가 그대로 들어갔고, 트리를 루트에서부터
  만들기 때문에 고리에 속한 메뉴가 모든 사용자의 메뉴에서 사라졌습니다. 같은 이유로
  `MenuAdminService.replace`는 메뉴를 자기 하위 메뉴 아래로 옮기는 것을 거부합니다. 필수 값이
  빠진 번들 항목(`code`가 없는 권한, 역할, 메뉴, `name`이 없는 역할, `label`이 없는 메뉴)이나 두
  번 적힌 메뉴도, 데이터베이스 제약 조건에 걸려 `500`이 되는 대신 해당 항목을 알려 주는 메시지와
  함께 `400`으로 거부됩니다.
  *마이그레이션:* 메시지가 가리키는 번들 항목을 고치세요.
- **`PermissionDeniedException`은 어느 컨트롤러에서든 `403`입니다.** kit 패키지 밖의
  컨트롤러에서 던지면 `500`으로 나갔습니다. 이 예외에 대한 애플리케이션의 핸들러가 있으면 여전히
  그쪽이 우선합니다.

### Changed
- **데이터베이스 마이그레이션 `V12`와 `V13`**(kit의 Flyway 실행이 자동 적용). `V12`는 존재하지
  않는 역할이나 권한을 가리키는 역할 배정, 그룹 역할 배정, 권한 부여를 지운 다음, 그 테이블들에서
  `platform_role`과 `platform_permission`으로 가는 외래 키를 `ON DELETE CASCADE`로
  추가합니다. 그런 고아 행이 이미 있는 데이터베이스에서도 안전합니다. `V13`은 null을 허용하는
  컬럼 `platform_user_account.credentials_changed_at`을 추가합니다.
  **kit의 Flyway 실행이 꺼져 있다면**(`spring.flyway.enabled=false`이거나 kit의 스크립트를
  여러분의 도구로 적용하는 경우), 새 버전을 기동하기 전에 `V12`와 `V13`을 직접 적용하세요. 새
  버전은 인증된 요청마다 `credentials_changed_at`을 읽습니다.
  **동작 변경:** 존재하지 않는 역할, 권한, 그룹의 id로 배정하거나 부여하면 떠도는 행이 저장되는
  대신 거부됩니다. `POST /roles/{id}/permissions/{permissionId}`,
  `POST /roles/{id}/users/{userId}`, `POST /groups/{id}/roles/{roleId}`,
  `POST /groups/{id}/members/{userId}`는 없는 역할, 권한, 그룹을 알려 주는 메시지와 함께
  `400`으로 답하고, 그 뒤의 서비스는 `IllegalArgumentException`을 던집니다. admin API까지
  올라온 그 밖의 제약 조건 위반(예: 두 요청이 같은 것을 동시에 생성)은 `500` 대신 `409`로 답하며
  데이터베이스의 메시지는 내보내지 않습니다.
  *마이그레이션:* 없는 id를 보내고 성공을 기대하던 클라이언트는 존재하는 id를 보내야 합니다.
  사용자는 외부 ID 공급자에 있을 수 있으므로 `user_id` 컬럼에는 외래 키를 추가하지 않고, 사용자
  id는 확인하지 않으며, 알 수 없는 사용자 id의 행도 지우지 않습니다.
- **동작 변경: `JwtAuthenticationFilter` 생성자.** 이제
  `(AuthTokenService, JpaPlatformPermissionRepository, TokenAccountVerifier, TenantContextHolder)`입니다.
  계정 확인 없이 필터를 만들 수 없도록 인자 두 개짜리 생성자는 제거했습니다.
  *마이그레이션:* 필터를 직접 만든다면 kit의 `TokenAccountVerifier` 빈을 주입하고
  `TenantContextHolder`(또는 `null`)를 넘기세요.
- 접근, 역할, 권한, 메뉴 관리 서비스에 `ApplicationEventPublisher`를 받는 새 생성자가
  생겼습니다. 이전 생성자는 그대로 있지만, 그것으로 만든 서비스는 변경을 알리지 않으므로 그 변경에
  대해서는 메뉴 캐시가 비워지지 않습니다. `ConfigImportService`에는 그룹 서비스를 받는 새
  생성자가 생겼고, 이전 생성자로 만들면 `mirror`는 사용자 직접 배정만 봅니다.
- `PUT /users/{id}/unlock`(`PlatformUserAccountAdminService.unlock`)은 이제 로그인 실패
  횟수와 `lockedUntil`도 지웁니다. 그래서 다음에 틀린 비밀번호는 첫 번째 실패로 집계됩니다.
  `PUT /users/{id}/lock`은 `lockedUntil`을 지우므로, 관리자가 건 잠금은 이전의 일시 잠금이
  끝났을 시각에 풀리지 않습니다.
- `IdentityAutoConfiguration.authTokenService`가 세 번째 인자로 `Environment`를 받습니다.
  직접 호출하는 코드를 위해 인자 두 개짜리 메서드는 그대로 있습니다. 이 메서드는 활성 프로파일을
  알 수 없으므로 예시 시크릿에 대한 운영 프로파일 검사를 하지 않습니다.

### Added
- `devslab.kit.config-sync.allowed-profiles`.
- `AuthTokenService.verify(String)`과 `VerifiedAuthToken`, `TokenAccountVerifier`,
  `LoginFailureReason.TENANT_NOT_ACTIVE`, `PermissionChecker.permissionCodesOf(UserId)`,
  `MenuAdminService.replace(...)`, `TenantContextFilter`, 그리고 이벤트
  `AccessGrantsChangedEvent`, `MenuChangedEvent`, `UserAccountDeletedEvent`.
- `UserRoleService.isAssigned(RoleId)`, `GroupRoleService.isAssigned(RoleId)`,
  `JpaPlatformUserAccountRepository.findForSignIn(tenantId, loginId)`(로그인이 쓰는, 행을
  잠그는 조회).

### Documentation
- README와 설정 레퍼런스가 이제 `mustChangePassword`는 번들 콘솔만 강제하며, API는 이 값 때문에
  요청을 거부하지 않는다고 밝힙니다.
- admin API 레퍼런스가 `admin.*` 권한은 플랫폼 전체에 적용된다고 경고합니다. 테넌트 수준
  사용자에게 부여하면 모든 테넌트에 접근할 수 있습니다.

## [0.5.0] — 2026-06-03

### Added
- **설정 기반 RBAC 시드.** `devslab.kit.bootstrap.seed`가 스타터 권한·역할(부여 포함)을 부팅 시
  멱등하게 프로비저닝해, consumer가 콘솔에서 일일이 만들 필요가 없습니다. 도메인 권한 코드와
  그것을 묶는 역할을 선언하세요:
  ```yaml
  devslab:
    kit:
      bootstrap:
        enabled: true
        seed:
          permissions: [tasks.read, tasks.write, tasks.update, tasks.delete]
          roles:
            viewer: [tasks.read]
            editor: [tasks.read, tasks.write, tasks.update]
            owner:  [tasks.read, tasks.write, tasks.update, tasks.delete]
  ```
  추가형(additive)입니다 — 매 부팅 시 없는 것을 만들고 나열된 grant를 추가하되, 회수·삭제는
  하지 않습니다. 역할이 참조하는 권한은 자동 생성됩니다. 권한은 전역, 역할은
  `bootstrap.tenant-id`에 생성됩니다. [부트스트랩 가이드](guides/bootstrap.md#seed) 참고.
- **JWT 테넌트 리졸버.** `devslab.kit.tenant.resolver: jwt`가 이제 부팅 시 실패하는 대신, kit이
  발급한 bearer 토큰의 `tenant` 클레임에서 활성 테넌트를 resolve합니다(토큰이 없으면
  `default-tenant-id`로 폴백). kit 자체 HS256 토큰을 읽으며, 외부 OAuth2 / OIDC 토큰 검증은 별도
  과제입니다. [멀티테넌시 가이드](guides/tenancy.md) 참고.

## [0.4.2] — 2026-06-03

### Added
- **사용자의 역할·그룹 조회.** `GET /admin/api/v1/users/{id}/roles`,
  `GET /admin/api/v1/users/{id}/groups` 가 사용자에게 부여된 역할/그룹 id 를 반환합니다.
  이로써 admin 콘솔이 **사용자 화면에서** 그 사용자의 접근권한을 관리할 수 있습니다(부여/회수는
  기존대로 역할·그룹 리소스에: `POST/DELETE /roles/{roleId}/users/{userId}`,
  `/groups/{groupId}/members/{userId}`). 안정적인 `[{ "value": "<uuid>" }]` 배열로 반환.

## [0.4.1] — 2026-06-03

### Fixed
- **감사 로그 검색이 안정적인 페이지 구조를 반환.** `GET /admin/api/v1/audit-logs` 가 raw
  `PageImpl` 대신 Spring Data `PagedModel`(`{ content, page: { size, number, totalElements,
  totalPages } }`)로 직렬화됩니다. "Serializing PageImpl instances as-is is not supported" 경고가
  사라지고 JSON 계약이 안정화됩니다. kit 자체 엔드포인트에만 적용(전역 `@EnableSpringDataWebSupport`
  없음)이라 소비자 앱의 자체 페이징엔 영향이 없습니다.

## [0.4.0] — 2026-06-03

### Added
- **환경 간 설정 동기화 (ADR 0003).** 정의성 플랫폼 설정 — 권한, 역할(+ 권한 코드), 메뉴 —
  을 대상 DB를 직접 손대지 않고, 이식 가능한 코드 기준 번들로 한 환경에서 다른 환경으로 승격.
  - `GET /admin/api/v1/config/export`, `POST /admin/api/v1/config/import`.
  - **merge**(기본, 추가형 — 생성·수정만, 삭제 없음) 와 **mirror**(대상을 번들과 일치: 역할
    권한 재조정 + 번들에 없는 정의성 엔터티 삭제 — 메뉴 leaf-first; 사용자에게 할당된 역할은
    skip; 권한은 revoke 후 삭제).
  - **기본 dry-run** — import 는 섹션별 diff(생성 / 수정 / 삭제 / 건너뜀)를 반환하고
    `dryRun=false` 가 아니면 아무것도 기록하지 않음.
  - **옵트인 사용자 동기화**(`includeUsers`, 기본 off): export 는 사용자를 login id 기준으로
    **비밀번호 없이** 내보내고, import 는 생성 전용이라 기존 사용자를 절대 덮어쓰지 않음.
  - **기본 off**(`devslab.kit.config-sync.enabled`) + **운영 프로파일**(`prod`/`production`)
    에서 **기동 거부**(ADR 0003 §5) — 설정은 배포 시 커밋된 번들로 승격하지, 운영에 즉석
    push 하지 않음.
  - [admin 콘솔](https://github.com/devslab-kr/devslab-kit-admin-ui)의 **Config Sync** 페이지가
    export / import / dry-run diff / 적용을 담당.

### Notes
- 마이그레이션 불필요: 설정 동기화는 테이블을 추가하지 않으며, 명시적으로 켜기 전까지 비활성.

## [0.3.0] — 2026-06-02

### 변경됨 (Changed)
- **킷의 Flyway 마이그레이션을 이제 전용 스키마 히스토리 테이블에서 실행합니다.** 기본
  `classpath:db/migration`(`flyway_schema_history`)에서 `classpath:db/devslab-kit`
  (`devslab_kit_schema_history`)로 옮겨, `KitFlywayAutoConfiguration`이 전용 Flyway로
  프로그램적으로 적용합니다(`Flyway` 빈이 아니라서 소비자의 자동 구성 Flyway를 죽이지 않음).
  소비자의 기본 `classpath:db/migration` + `flyway_schema_history`는 온전히 앱 몫으로 남아,
  소비자는 자기 `V1__*.sql`을 **버전 충돌 없이** 실을 수 있고, 킷은 릴리스마다 마이그레이션을
  추가해도 소비자의 순서를 건드리지 않습니다. 소비자 Flyway가 먼저(빈 스키마에서) 돌고 킷이
  두 번째로 `baselineOnMigrate`로 돕니다. **소비자 쪽 설정은 전혀 필요 없습니다.**
  - **업그레이드:** 기본 `flyway_schema_history`에 이미 킷 마이그레이션을 적용한 `0.2.x`
    데이터베이스는 재생성해야 합니다(pre-1.0, 실제로는 데모/로컬 DB뿐). 새 DB는 조치 불필요.

### 변경됨 — 호환성 깨짐 (Changed, breaking)
- **admin API가 이제 모든 오류를 RFC 7807 `ProblemDetail`**(`application/problem+json`)로
  반환합니다 — 기존 `ApiError` 본문을 대체. 필드는 `type` / `title` / `status` / `detail`이며,
  필드별 검증 메시지는 `errors` 확장에 담깁니다. 사람이 읽는 메시지는 `detail`(없으면 `title`)에서
  읽으세요 — 기존 최상위 `message` 필드는 사라졌고 `kr.devslab.kit.admin.ApiError` 레코드도
  제거됐습니다. `devslab-kit-admin-ui`는 `detail`을 읽도록 함께 수정됐습니다.

## [0.2.1] — 2026-06-02

### 변경됨 (Changed)
- **OpenAPI / Swagger UI를 이제 스타터에 포함** — `0.2.0`은 springdoc을 `compileOnly`로
  배포해, 소비자가 직접 springdoc을 추가해야만 Swagger UI가 떴습니다. 이제 스타터가
  `springdoc-openapi-starter-webmvc-ui`를 `api`로 의존하므로 스타터만으로
  `/swagger-ui`와 `/v3/api-docs`가 올라옵니다 — "스타터만 추가하면 다 됨" 약속에 부합.
  `devslab.kit.openapi.enabled=false`로 끄거나 `org.springdoc` 의존성을 `exclude`해
  jar를 제거할 수 있습니다(설정 레퍼런스에 문서화).

## [0.2.0] — 2026-06-02

### 추가됨 (Added)
- **OpenAPI / Swagger UI 자동 구성** — springdoc-openapi가 classpath에 있으면(킷은
  `compileOnly`로 선언, 소비자가 `springdoc-openapi-starter-webmvc-ui`를 추가해 opt-in)
  설정 없이 `/swagger-ui.html`과 `/v3/api-docs`가 올라오고 `/admin/api/v1/**`
  엔드포인트가 하나의 그룹으로 묶입니다. 의존성을 제거하지 않고
  `devslab.kit.openapi.enabled=false`로 끌 수 있습니다(프로덕션에서 일반적). `OpenAPI`
  문서 빈과 관리자 `GroupedOpenApi` 빈은 `@ConditionalOnMissingBean`이라 소비자가
  재정의 가능. springdoc `3.0.x`(Spring Boot 4 라인) 대상.

## [0.1.0] — 2026-06-01

첫 공개 릴리스.

### Added
- **Maven Central 배포** — 모든 라이브러리 모듈을 vanniktech maven-publish 플러그인으로
  Maven Central에 배포합니다 (Central Portal, 서명, `v*` 태그 시 자동 릴리스).
  `release.yml`이 아티팩트를 배포하고 GitHub Release를 생성합니다.
- **설정 없는 JPA 자동 등록** — 스타터가 자신의 `@Entity` 타입과 Spring Data
  리포지토리를, 임의의 패키지에서 평범한 `@SpringBootApplication`으로 실행하는
  소비자에게 자동 등록합니다. `@EntityScan`·`@EnableJpaRepositories`·`scanBasePackages`
  불필요. 스캐닝을 대체하지 않고 넓히므로 소비자 자신의 엔티티·리포지토리도 그대로
  동작합니다(`com.example.consumer`의 외부 소비자 통합 테스트로 검증).
- **설정 없는 관리자 API 웹 레이어** — 관리자 컨트롤러·예외 핸들러·보안 체인도 자동
  등록되어, 스타터만으로 `/admin/api/v1/**`가 올라옵니다(서블릿 웹 앱). 마찬가지로
  컴포넌트 스캔 설정이 필요 없습니다.
- **관리자 API 인가(authorization) 강제** — 모든 `/admin/api/v1/**` 엔드포인트가
  매핑된 `admin.*` 권한을 요구합니다(읽기 → `*.read`, 변경 → `*.write`). kit의 보안
  체인이 호출자의 실효 권한(매 요청마다 역할·그룹에서 해석)으로 강제하므로, 권한
  부여/회수가 다음 호출에 즉시 반영됩니다. 최초 관리자 부트스트랩이 모든 `admin.*`
  권한을 `PLATFORM_ADMIN`에 시드하므로 시드된 관리자는 즉시 전체 API를 사용할 수
  있습니다. `login`과 `bootstrap/status`는 공개로 유지됩니다.
- **플러그형 캐시** (ADR 0002) — `devslab.kit.cache.type` = `in-memory` / `redis` /
  `none`. Redis 백엔드가 JSON 직렬화를 직접 책임지므로 (`Serializable` 불필요, 직렬화기
  설정 불필요) 사용자별 메뉴 캐시도 자체 맵 대신 이 공유 캐시 매니저를 사용합니다.
- **최초 관리자 부트스트랩** (ADR 0001) — opt-in, 프로퍼티 기반 프로비저닝으로 빈 데이터베이스가
  영구적인 백도어 없이 사용 가능한 대시보드에 도달합니다. `devslab.kit.bootstrap.*`(기본 OFF)가
  첫 부팅 시 테넌트, 전체 `admin.*` 권한 세트를 가진 `PLATFORM_ADMIN` 역할, 관리자 사용자 1명을
  멱등하게 생성합니다. 빈 비밀번호는 강력한 랜덤 비밀번호를 생성해 한 번 로깅하며, prod 안전장치는
  `prod`/`production` 프로파일에서 약한 비밀번호를 거부합니다.
- **비밀번호 강제 변경** — 사용자 계정의 `must_change_password` 플래그(`V11`)를 `CurrentUser`,
  JWT 클레임, 로그인 응답으로 노출합니다. 셀프 서비스 `POST /admin/api/v1/auth/change-password`가
  이전 비밀번호를 검증하고 새 비밀번호를 설정한 뒤 플래그를 지우고 토큰을 재발급합니다.
- **부트스트랩 상태 프로브** — 인증 없는 `GET /admin/api/v1/bootstrap/status`가
  `{ initialized: boolean }`을 반환합니다. 향후 가이드형 최초 실행 / 설정 마법사의 분기점입니다
  (ADR 0001 §6).

### Fixed
- **JWT 검증이 주입된 `Clock`을 사용하도록 수정** — `JjwtAuthTokenService.parse()`가 토큰 만료를
  주입된 시계가 아니라 실제 시스템 시계로 검증하고 있었습니다. 이로 인해 고정 시계로는 검증을
  테스트할 수 없었고 `issue()`와 비대칭이었습니다. 운영 동작은 그대로입니다 (런타임은 양쪽 모두
  `Clock.systemUTC()` 사용).

### Changed
- `sample-app`이 `SampleSeedRunner`를 끄고 스타터의 `devslab.kit.bootstrap.*` 러너로
  전환했습니다 (로컬 개발 형태: `admin/admin`, `must-change-password=false`).

### Added (초기 스캐폴드)
- 초기 프로젝트 스캐폴드 (Spring Boot 4 + Java 21 + Gradle).
- 기본 의존성: Spring Web MVC, Spring Security, Spring Data JPA, Spring Data Redis,
  Flyway (PostgreSQL), Spring Boot Actuator, GraalVM Native, Testcontainers (PostgreSQL + Redis),
  Docker Compose 지원.
- 기본 패키지 `kr.devslab.kit`.
- Gradle 멀티모듈 분리 (계획 문서 §5):
  `devslab-kit-core`, `-{identity,access,tenant,menu,audit}-{api,core}`,
  `-autoconfigure`, `-spring-boot-starter`, `-sample-app`.
- 코어 값 객체: `UserId`, `TenantId`, `RoleId`, `PermissionId`, `MenuId`, `PublicId`,
  `DevslabKitException`.
- Tenant: `TenantContext`, `TenantContextHolder`, `TenantResolver`, `TenantMode` (api) +
  `DefaultTenantContextHolder`, `FixedTenantResolver` (core). AutoConfig override 패턴을
  증명하는 데 사용한, 완전히 배선된 첫 수직 슬라이스.
- Identity (api): `CurrentUser`, `CurrentUserProvider`, `UserStatus`, `LoginCommand`,
  `LoginResult`, `UserAccountView`, `PasswordHasher`, `LoginFailureReason`,
  `AccountLoginException`, `LoginSucceededEvent`, `LoginFailedEvent`,
  `UserAccountCreatedEvent`.
  Identity (core): `PlatformUserAccountEntity` + `JpaPlatformUserAccountRepository`,
  `BCryptPasswordHasher`, `LocalLoginService`, `PlatformUserAccountService`,
  `DefaultCurrentUserProvider`, `V1__platform_user_account.sql`.
- Access (api): `Permission`, `Role`, `PermissionChecker`, `PermissionDeniedException`.
  Access (core): `Platform{Role,Permission,UserRole,RolePermission}Entity` + Jpa 리포지토리,
  `UserRoleService`, `RolePermissionService`, `DefaultPermissionChecker`, `V2__platform_access.sql`.
- Menu (api): `MenuItem`, `MenuTree`, `MenuProvider`.
  Menu (core): `PlatformMenuEntity` + `JpaPlatformMenuRepository`, `MenuTreeBuilder`,
  `PermissionBasedMenuFilter`, `DefaultMenuProvider`, `V3__platform_menu.sql`.
- Audit (api): `AuditEvent`, `AuditActor`, `AuditAction`, `AuditTarget`, `AuditEventPublisher`.
  Audit (core): `PlatformAuditLogEntity` + `JpaPlatformAuditLogRepository`, `AuditLogService`
  (Jackson 직렬화 메타데이터), `DefaultAuditEventPublisher`, `V4__platform_audit_log.sql`.
- `DevslabKitProperties` (`devslab.kit.*` 접두사) + `@ConditionalOnMissingBean` override를 갖춘
  5개 `AutoConfiguration`: `Tenant`, `Identity`, `Access`, `Menu`, `Audit`.
- `devslab-kit-sample-app`이 8개 스타터 빈(`TenantResolver`, `TenantContextHolder`,
  `CurrentUserProvider`, `PasswordHasher`, `LocalLoginService`, `PermissionChecker`,
  `MenuProvider`, `AuditEventPublisher`)과 BCrypt 왕복을 스모크 테스트합니다.

### Notes
- SB 4.1-SNAPSHOT / Java 25 대신 Spring Boot 4.0.6(릴리스)와 Java 21을 대상으로 합니다.
  SB SNAPSHOT + Java 25 조합이 일부 환경에서 IntelliJ Gradle 통합을 깨뜨려, 릴리스 버전으로
  고정해 import 경로를 예측 가능하게 유지합니다. SB 4.1.x 릴리스가 나오면 Java 25를 재검토합니다.
