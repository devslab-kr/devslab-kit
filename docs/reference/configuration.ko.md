# 설정

모든 설정은 **`devslab.kit.*`** 접두사 아래에 있습니다. 런타임의 실제 적용값은
`GET /admin/api/v1/settings`에서 볼 수 있습니다(시크릿 마스킹).

!!! info "값 형식"
    - **Duration**은 ISO-8601: `PT8H` = 8시간, `PT15M` = 15분, `PT10M` = 10분,
      `PT30S` = 30초, `P1D` = 1일.
    - **Boolean**은 `true` / `false`.
    - enum 형태의 문자열 옵션은 아래에 허용 값을 나열합니다. 그 외 값은 시작 시 거부됩니다.

## Tenant — `devslab.kit.tenant.*` { #tenant }

| 속성 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `enabled` | boolean | `true` | 테넌트 계층 on/off. |
| `mode` | enum | `single` | 아래 **mode** 참고. |
| `default-tenant-id` | string | `default` | `single` 모드에서 쓰는 테넌트 id, 그리고 리졸버가 못 찾았을 때의 폴백. |
| `resolver` | enum | `fixed` | 활성 테넌트 결정 방식 — 아래 **resolver** 참고. |
| `header` | string | `X-Tenant-Id` | `header` 리졸버가 읽는 요청 헤더. |

**`mode`**

- `single` — 앱 전체가 테넌트 하나(항상 `default-tenant-id`). 추상화는 그대로 있어서
  코드는 멀티테넌트와 동일합니다.
- `multi` — 요청마다 `resolver`가 테넌트를 결정.

**`resolver`**

- `fixed` — 항상 `default-tenant-id` 반환. `single` 모드의 자연스러운 선택.
- `header` — 요청 헤더(`header` 속성, 기본 `X-Tenant-Id`)에서 테넌트 id를 읽음.
- `subdomain` — 요청 호스트의 서브도메인에서 유도(`acme.example.com` → `acme`).
- `jwt` — kit이 발급한 bearer 토큰의 `tenant` 클레임을 읽음(토큰이 없으면 `default-tenant-id`로
  폴백). 외부 OAuth2/OIDC 토큰 검증은 범위 밖 — 그건 커스텀 리졸버로.

[멀티테넌시 가이드](../guides/tenancy.md) 참고.

## Identity — `devslab.kit.identity.*` { #identity }

| 속성 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `jwt.secret` | string | — | HMAC-SHA256 서명 키. **필수, 32바이트 이상.** 기본값이 없습니다. 값이 없거나, 32바이트보다 짧거나, 0.5.0까지 기본값으로 배포되던 플레이스홀더(`change-me-please-this-is-not-a-real-secret-32b!`)이면 이 프로퍼티 이름을 알려 주며 기동에 실패합니다. |
| `jwt.issuer` | string | `devslab-kit` | JWT `iss` 클레임 값; 파싱 시 일치하지 않으면 토큰 거부. |
| `jwt.ttl` | duration | `PT8H` | 발급된 액세스 토큰의 유효 시간. |
| `max-failed-attempts` | int | `5` | 계정이 잠기기까지 허용하는 연속 로그인 실패 횟수. |
| `lockout-duration` | duration | `PT15M` | 임계치 도달 후 계정이 잠긴 채 유지되는 시간. |

`max-failed-attempts`와 `lockout-duration`은 로그인 서비스가 강제합니다. 로그인 자체는 거부되더라도
실패 횟수는 기록되고, 임계치에 이르면 계정이 잠기며, 로그인에 성공하면 횟수가 0으로 돌아갑니다.
같은 계정에 대한 시도는 한 번에 하나씩 처리되므로, 틀린 비밀번호를 동시에 보내도 임계치보다 많이
시도할 수 없습니다. 잠겨 있는 동안에는 올바른 비밀번호로도 로그인이 `401`입니다. 이 잠금은 이미
열린 세션을 끝내지 **않습니다**. 세션을 끝내는 것은 관리자가 건 잠금뿐입니다.
`PUT /admin/api/v1/users/{id}/unlock`은 두 잠금을 모두 풀고 실패 횟수를 지웁니다.

!!! note "토큰은 요청마다 계정 상태와 대조합니다"
    admin API는 토큰의 계정이 아직 존재하고, `ACTIVE`이고, 관리자가 잠그지 않았으며, 토큰이 그
    계정의 마지막 비밀번호 변경이나 초기화보다 나중에 발급된 경우에만 토큰을 받아들입니다. 따라서
    admin API로 계정을 삭제, 비활성화, 잠금 처리하거나 비밀번호를 바꾸면 토큰 만료를 기다리지
    않고 다음 요청부터 세션이 끝납니다. 로그인 실패로 걸린 일시 잠금은 세션을 끝내지 않습니다.
    [Admin REST API](admin-api.md#authentication) 참고.

[접근 제어 가이드](../guides/access.md) 참고.

## Audit — `devslab.kit.audit.*` { #audit }

| 속성 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `enabled` | boolean | `true` | 감사 로깅 on/off. |
| `async-queue-capacity` | int | `1024` | 비동기 라이터에 공급하는 bounded 큐 용량. 가득 차면 새 감사 이벤트를 요청을 막거나 메모리를 소진하는 대신 버립니다 — 피크 쓰기율에 맞게 크기 지정. |

[감사 가이드](../guides/audit.md) 참고.

## Menu — `devslab.kit.menu.*`

| 속성 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `enabled` | boolean | `true` | 동적 메뉴 모듈 on/off. |

[메뉴 가이드](../guides/menus.md) 참고.

## Cache — `devslab.kit.cache.*` { #cache }

| 속성 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `type` | enum | `in-memory` | 캐시 백엔드 — 아래 **type** 참고. |
| `ttl` | duration | `PT10M` | 기본 엔트리 TTL. **`redis`만 적용**; `in-memory`는 무시(evict되거나 재시작 전까지 유지). |
| `key-prefix` | string | `devslab:` | Redis 키 앞에 붙는 네임스페이스 — 여러 앱이 한 Redis를 충돌 없이 공유. `in-memory`는 무시. |
| `cache-null-values` | boolean | `false` | `false`면 `null`을 반환하는 메서드는 캐시 안 됨(다음 호출이 다시 실행). 반복 miss 방어가 필요하면 `true`. |
| `allowed-package` | string | `kr.devslab` | Redis JSON 직렬화기가 다형 타이핑에 신뢰하는 패키지(`java.*`에 더해). 방어를 위해 자신의 베이스 패키지로 좁히세요. |

**`type`**

- `in-memory` — `ConcurrentMapCacheManager`. 단일 노드, TTL 없음. 기본값이며 로컬
  개발과 단일 인스턴스 앱에 적합.
- `redis` — Spring Data Redis + kit JSON 직렬화기. 엔트리가 replica 간 공유·일관되며
  `ttl`/`key-prefix`를 적용. `spring.data.redis.*` 필요.
- `none` — `NoOpCacheManager`; 캐시 비활성, 모든 조회가 재계산.

[캐시 가이드](../guides/cache.md), [ADR 0002](../adr/0002-distributed-cache.md) 참고.

## 최초 관리자 부트스트랩 — `devslab.kit.bootstrap.*` { #bootstrap }

빈 데이터베이스에 최초 관리자를 프로비저닝(ADR 0001). **기본 OFF**이며 명시적으로 켭니다.

| 속성 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `enabled` | boolean | `false` | 시작 시 부트스트랩 실행. |
| `tenant-id` | string | `default` | 관리자(및 역할/권한)를 생성할 테넌트. |
| `admin-login-id` | string | `admin` | 시드되는 관리자의 로그인 id. |
| `admin-password` | string | — | 관리자 비밀번호. **비우면** 강력한 랜덤 비밀번호를 생성해 시작 시 **한 번** 로깅. |
| `admin-email` | string | — | 시드 관리자의 선택적 이메일. |
| `must-change-password` | boolean | `true` | 시드된 관리자가 새 비밀번호를 설정해야 한다고 표시합니다. 무엇이 이를 강제하는지는 아래 안내를 보세요. |
| `seed.permissions` | list | `[]` | 부팅 시 생성할 권한 코드(멱등). |
| `seed.roles` | map | `{}` | 역할 코드 → 권한 코드; 역할을 생성하고 나열된 권한을 부여. |

시드는 **멱등·추가형**입니다 — 매 부팅 시 없는 권한/역할을 생성하고 나열된 grant를 추가하되,
회수·삭제는 하지 않습니다(역할이 참조하는 권한은 자동 생성). 스타터 역할을 함께 배포해 consumer가
직접 만들지 않게 하세요:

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

!!! warning "운영 환경"
    `identity.jwt.secret`은 항상 강력하게 설정하세요. 부트스트랩은 강력한
    `admin-password` + `must-change-password: true`로 두거나, 비워서(랜덤, 한 번 로깅)
    두거나, 끄고 최초 관리자를 out-of-band로 프로비저닝하세요. `prod` / `production`
    프로파일에서는 kit이 **약한 부트스트랩 비밀번호를 거부**합니다.

!!! warning "`mustChangePassword`는 API가 아니라 클라이언트가 강제합니다"
    이 플래그는 계정에 저장되고, `auth/login` 응답과 토큰에 실려 나갑니다. 번들 admin 콘솔은 이
    값을 읽어 다른 화면보다 먼저 비밀번호 변경 화면으로 보냅니다. **서버는 플래그가 켜져 있는
    동안에도 다른 요청을 거부하지 않습니다.** 비밀번호를 아직 바꾸지 않은 사용자의 토큰도 그
    사용자의 권한이 허용하는 모든 엔드포인트에서 받아들여집니다. 직접 클라이언트를 만들거나 API를
    바로 호출한다면 변경을 강제하는 일은 여러분 몫입니다. 사용자가 `auth/change-password`로
    자기 비밀번호를 바꾸면 플래그가 꺼집니다.

[최초 관리자 부트스트랩 가이드](../guides/bootstrap.md),
[ADR 0001](../adr/0001-bootstrap-admin.md) 참고.

## 설정 동기화 — `devslab.kit.config-sync.*` { #config-sync }

| 속성 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `enabled` | boolean | `false` | export/import 엔드포인트를 켭니다. `false`인 동안에는 아무것도 등록되지 않습니다. |
| `allowed-profiles` | list | `[local, dev]` | 설정 동기화가 기동할 수 있는 Spring 프로파일. `enabled=true`일 때 활성 프로파일 중 하나라도 이 목록에 없으면 **기동에 실패**합니다. 활성 프로파일이 아예 없어도 실패합니다. 이 속성을 지정하면 기본 목록을 대체합니다. |

`prod`와 `production`은 허용된 프로파일과 함께 켜져 있어도 거부됩니다(`dev,prod`는 실패).
그 이름을 목록에 직접 넣은 경우만 예외입니다. 다른 환경에서 설정 동기화를 쓰려면 그 환경의
프로파일을 의도적으로 목록에 넣으세요:

```yaml
# application-staging.yml
devslab:
  kit:
    config-sync:
      enabled: true
      allowed-profiles: [local, dev, staging]
```

두 엔드포인트 모두 `admin.config.sync` 권한도 요구합니다.
[설정 동기화 가이드](../guides/config-sync.md) 참고.

## OpenAPI / Swagger UI — `devslab.kit.openapi.*` { #openapi }

스타터가 **springdoc을 포함**하므로, 추가 의존성·설정 없이 스타터만으로
`/swagger-ui.html`과 `/v3/api-docs`가 올라오고, 킷의 `/admin/api/v1/**` 엔드포인트가
하나의 그룹(`/v3/api-docs/admin`)으로 묶입니다. springdoc `3.0.x`가 Spring Boot 4
라인입니다(`2.8.x`는 Spring Boot 3 대상).

끄는 방법 두 가지:

1. **jar는 두고 표면만 끔** — `devslab.kit.openapi.enabled=false`. 자동 구성이
   비활성 상태로 남아 아무것도 노출되지 않습니다. 프로덕션의 일반적 선택.
2. **jar 자체를 제거** — 스타터 의존성에서 springdoc을 exclude:

    === "Gradle (Kotlin DSL)"

        ```kotlin
        implementation("kr.devslab:devslab-kit-spring-boot-starter:0.5.0") {
            exclude(group = "org.springdoc")
        }
        ```

    === "Maven"

        ```xml
        <dependency>
          <groupId>kr.devslab</groupId>
          <artifactId>devslab-kit-spring-boot-starter</artifactId>
          <version>0.5.0</version>
          <exclusions>
            <exclusion>
              <groupId>org.springdoc</groupId>
              <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
            </exclusion>
          </exclusions>
        </dependency>
        ```

| 프로퍼티 | 타입 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `enabled` | boolean | `true` | 마스터 스위치. `false`로 두면 (포함된) 의존성을 그대로 둔 채 킷의 OpenAPI 구성만 끕니다. |
| `admin-group` | string | `admin` | 관리자 API의 Swagger UI 그룹 이름. |
| `title` | string | `devslab-kit Admin API` | OpenAPI 문서 / Swagger UI에 표시될 제목. |
| `version` | string | `v1` | OpenAPI 문서의 버전 문자열. |

`OpenAPI` 문서 빈과 관리자 `GroupedOpenApi` 모두 `@ConditionalOnMissingBean`이므로,
직접 선언하면(예: security scheme이나 server 추가) 킷이 물러납니다.

!!! tip "프로덕션"
    API 문서는 보통 프로덕션에 노출하지 않습니다.
    `devslab.kit.openapi.enabled=false`로 표면을 끄거나(위 1번), springdoc을
    `exclude`해 jar를 제거하세요(2번).
