# 관리자 REST API

kit은 `/admin/api/v1` 아래에 관리 API를 노출합니다. 동반
[**devslab-kit-admin-ui**](https://github.com/devslab-kr/devslab-kit-admin-ui)가
이 위에 바로 올라가 있고, 직접 만든 도구에서 호출할 수도 있습니다.

| 리소스 | 역할 |
| --- | --- |
| `auth` | 로그인(JWT 반환) 및 비밀번호 변경. |
| `users` | 사용자 CRUD, 비밀번호 초기화, 잠금/해제, 상태 변경. |
| `roles` | 역할 CRUD 및 권한 할당. |
| `permissions` | 권한 정의 CRUD. |
| `groups` | 주체 그룹 CRUD 및 멤버십 관리. |
| `menus` | 메뉴 트리 관리(항목별 필요 권한, 순서). |
| `tenants` | 테넌트 CRUD 및 상태 변경. |
| `policies` | 등록된 ABAC 정책 목록 + `(subject, action, resource)` 튜플을 영속화 없이 **드라이런**. |
| `audit-logs` | 감사 추적 검색/필터. |
| `diagnostics` | 읽기 전용 프로브 — 로그인 테스트, 권한 확인, 메뉴 가시성 — 부작용 없음. |
| `settings` | 적용된 `devslab.kit.*` 설정의 실시간 읽기 전용 뷰(시크릿 마스킹). |
| `bootstrap/status` | 비인증 `GET`, `{ initialized: boolean }` 반환 — 최초 실행/설정 마법사의 분기점. |

## 인증 { #authentication }

`bootstrap/status`를 제외한 모든 엔드포인트는 bearer 토큰이 필요합니다. `auth/login`에서
발급받으세요:

```bash
curl -s localhost:8080/admin/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"tenantId":"default","loginId":"admin","rawPassword":"…"}'
# → { "token": "<jwt>", "mustChangePassword": false, ... }
```

이후 호출에는 `Authorization: Bearer <jwt>`로 보냅니다. 토큰은 테넌트, 역할,
`mustChangePassword` 플래그를 담습니다([접근 제어](../guides/access.md) 참고).

서명이 유효한 것만으로는 충분하지 않습니다. kit은 요청마다 토큰의 계정을 조회하고(기본 키 조회
한 번) 다음 경우 `401`로 답합니다:

- 계정이 더 이상 존재하지 않을 때,
- 상태가 `ACTIVE`가 아닐 때,
- 관리자가 잠갔을 때(`PUT /users/{id}/lock`),
- 토큰이 계정의 마지막 비밀번호 변경이나 초기화보다 먼저 발급됐을 때.

따라서 사용자를 삭제, 비활성화, 잠금 처리하거나 비밀번호를 초기화하면, 또는 사용자가 자기
비밀번호를 바꾸면 기존 세션은 다음 요청에서 끝납니다. `auth/change-password`는 변경을 수행한
세션이 계속 쓸 새 토큰을 돌려줍니다. 토큰의 시각은 초 단위라서, 변경과 같은 초 안에서 변경
직전에 발급된 토큰은 여전히 받아들여집니다.

잠금은 두 가지이고, 세션을 끝내는 것은 그중 하나뿐입니다:

| 잠금 | 거는 주체 | 로그인 | 열린 세션 | 끝나는 때 |
| --- | --- | --- | --- | --- |
| 일시 잠금 | 비밀번호를 연속으로 `max-failed-attempts`번 틀림 | 거부(`401`) | **계속 동작** | `lockout-duration`이 지났을 때, 또는 `PUT /users/{id}/unlock` |
| 관리자 잠금 | `PUT /users/{id}/lock` | 거부(`401`) | 다음 요청에서 종료 | `PUT /users/{id}/unlock`뿐 |

일시 잠금이 세션을 건드리지 않는 것은 의도한 동작입니다. 로그인 id만 알면 비밀번호를 몰라도
누구나 이 잠금을 걸 수 있으므로, 세션까지 끝낸다면 모르는 사람이 아무 사용자나 마음대로
로그아웃시킬 수 있습니다. 관리자 잠금은 일시 잠금을 대체하고, 잠금을 풀면 로그인 실패 횟수도
지워집니다.

`mustChangePassword`는 여기서 강제하지 **않습니다**. 번들 콘솔이 이 값을 보고 동작할 뿐, API는
이 값 때문에 요청을 거부하지 않습니다([설정](configuration.md#bootstrap) 참고).

`ACTIVE`가 아닌 테넌트의 사용자는 로그인할 수 없습니다(`401`). 테넌트가 정지되기 전에 발급된
토큰은 만료될 때까지 계속 동작합니다.

## 인가 (Authorization)

인증만으로는 충분하지 않습니다. 모든 엔드포인트는 매핑된 `admin.*` 권한도
요구합니다. 읽기 엔드포인트는 해당 `*.read`, 변경 엔드포인트는 `*.write`를
요구합니다 — 예를 들어 `GET /users`는 `admin.user.read`, `POST /users`는
`admin.user.write`가 필요합니다. `auth/login`과 `bootstrap/status`는 공개이며,
`auth/change-password`는 유효한 토큰만 있으면 됩니다. 설정 동기화 엔드포인트(`config/export`,
`config/import`)는 `admin.config.sync`를 요구합니다.

!!! danger "admin 권한은 테넌트 단위가 아니라 플랫폼 전체에 적용됩니다"
    admin API는 **플랫폼 운영자**용 표면입니다. `admin.*` 권한은 호출자의 테넌트로 한정되지
    않습니다. 엔드포인트는 테넌트를 요청 파라미터로 받으며, 호출자 토큰의 테넌트와 비교하지
    않습니다. `admin.user.read`를 가진 사람은 **모든** 테넌트의 사용자를 조회할 수 있고,
    `admin.user.write`는 모든 테넌트에서 사용자를 만들고 비밀번호를 초기화할 수 있으며,
    `admin.role.write`는 모든 테넌트의 역할을 바꿀 수 있습니다. 나머지 권한도 같습니다. 특정
    테넌트의 관리자에게 `admin.*` 권한을 주면서 그 테넌트 안에 갇혀 있으리라 기대하지 마세요.
    테넌트 관리자에게 셀프서비스 화면이 필요하면 그 엔드포인트는 애플리케이션에서 직접 만들고
    `TenantContextHolder`로 범위를 제한하세요.

강제는 kit의 보안 체인에서 호출자의 **실효 권한**을 기준으로 이뤄집니다 — 토큰에서
읽는 게 아니라, 호출자가 가진 역할·그룹에서 매 요청마다 해석합니다([`PermissionChecker`](../guides/access.md)가
쓰는 것과 동일한 권한 해석). 따라서 권한 부여/회수가 호출자의 다음 요청에 즉시
반영되고 JWT는 작게 유지됩니다. 최초 관리자 부트스트랩이 모든 `admin.*` 권한을
`PLATFORM_ADMIN`에 시드하므로 시드된 관리자는 즉시 전체 API를 사용할 수 있습니다.

!!! tip "보안 커스터마이징"
    보안 체인과 JWT 필터는 모두 `@ConditionalOnMissingBean`이므로, 직접
    `SecurityFilterChain`이나 `JwtAuthenticationFilter`를 제공해 보호 방식을 바꿀 수
    있습니다. kit의 필터는
    `new JwtAuthenticationFilter(authTokenService, permissionRepository, tokenAccountVerifier, tenantContextHolder)`로
    만들어집니다. `TokenAccountVerifier`를 건너뛰는 대체 필터는 위에서 설명한 요청별 계정 확인도
    건너뜁니다. 직접 작성한 코드 안에서의 인가 검사는 kit의 `PermissionChecker`를
    주입해 사용하세요([접근 제어](../guides/access.md) 참고).

## 오류 (Errors)

모든 오류 응답은 RFC 7807 [`ProblemDetail`](https://www.rfc-editor.org/rfc/rfc7807)
(`application/problem+json`) 형식입니다:

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Validation failed",
  "errors": ["loginId: must not be blank"]
}
```

사람이 읽는 메시지는 `detail`(없으면 `title`)에서 읽으세요. 검증 실패에는 필드별 메시지 배열
`errors`가 추가됩니다. 흔한 상태 코드: `401`(자격 증명 오류, 또는 쓸 수 있는 토큰이 없는 요청.
토큰이 없거나, 유효하지 않거나, 만료됐거나, 삭제, 비활성화됐거나 관리자가 잠갔거나 그 뒤로
비밀번호가 바뀐 계정의 토큰인 경우), `403`(인증은 됐지만 필요한 `admin.*` 권한 없음),
`400`(잘못된 입력. 부여, 배정, 멤버 추가에서 존재하지 않는 역할, 권한, 그룹의 id를 보낸 경우와
거부된 설정 번들 포함), `409`(충돌. 데이터베이스 제약 조건을 어기는 변경 포함).

`PermissionChecker.check(...)`가 던지는 `PermissionDeniedException`은 kit의 컨트롤러뿐 아니라
애플리케이션의 **모든** 컨트롤러에서 `403` `ProblemDetail`이 됩니다. 그 예외를 처리하는 여러분의
`@ExceptionHandler`나 `@ControllerAdvice`가 있으면 그쪽이 우선합니다.
