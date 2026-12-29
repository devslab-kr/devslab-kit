# 멀티테넌시

**테넌트**는 격리된 작업공간 — 한 고객/조직과 그 모든 데이터입니다. `devslab-kit`에는 **항상
테넌트가 컨텍스트에 존재**합니다. 싱글 테넌트 앱이라도 추상화를 건너뛰지 않고 `default` 테넌트를
resolve하므로, **코드는 고객이 한 곳이든 수천이든 동일**합니다. "테넌트 없음" 특수 처리를 할 일이
없습니다.

사전 지식 없다고 가정합니다. 처음이면 [튜토리얼](../getting-started/tutorial.md)부터 — 8단계가
실행 중인 앱에서 테넌시를 보여줍니다.

## 모드 선택

```yaml
# src/main/resources/application.yml
devslab:
  kit:
    tenant:
      mode: single            # single | multi
      resolver: fixed         # fixed | header | jwt | subdomain
      default-tenant-id: default
```

| `mode` | 언제 | 동작 |
| --- | --- | --- |
| `single` | 고객 한 곳 / 내부 도구 | 모든 요청이 `default-tenant-id` 로 resolve |
| `multi`  | 다수 고객 SaaS | **resolver**가 요청마다 테넌트 결정 |

`single` + `fixed` 로 시작하세요. 두 번째 테넌트를 실제로 온보딩할 때 `multi` 로 전환 — 코드 변경
없이 설정만 바꾸면 됩니다.

## 리졸버 (멀티 테넌트)

`multi` 모드에서 **리졸버**가 이 요청이 누구 것인지 결정합니다:

| `resolver` | 테넌트를 무엇에서 | 예 |
| --- | --- | --- |
| `fixed` | 항상 `default-tenant-id` | (싱글 테넌트 기본) |
| `header` | 요청 헤더(기본 `X-Tenant-Id`) | `X-Tenant-Id: acme` |
| `jwt` | kit이 발급한 bearer 토큰의 `tenant` 클레임 | 로그인 사용자의 테넌트 |
| `subdomain` | 요청 호스트의 서브도메인 | `acme.app.com` → `acme` |

!!! note "`jwt` 리졸버가 읽는 것"
    **kit 자체** bearer 토큰(`/auth/login`이 발급하며 `tenant` 클레임을 실음)을 파싱하고,
    토큰이 없으면 `default-tenant-id`로 폴백합니다(예: 로그인 요청 자체). *외부* OAuth2 / OIDC
    토큰 검증(JWKS, issuer 확인, 설정 가능한 클레임명)은 여기서 다루지 않는 별도 과제입니다 —
    그건 아래 [커스텀 리졸버](#custom-resolver)로 처리하세요.

```yaml
devslab:
  kit:
    tenant:
      mode: multi
      resolver: header
      header: X-Tenant-Id     # header 리졸버만 사용
```

```bash
# header 리졸버면 모든 요청이 테넌트를 실어 보냄:
curl localhost:8080/api/invoices -H 'X-Tenant-Id: acme'
```

## 코드에서 사용

### 현재 테넌트 읽기

`TenantContextHolder`는 현재 요청에 바인딩된 테넌트를 담습니다. 서블릿 웹 애플리케이션에서는 kit이
필터(`TenantContextFilter`)를 등록하고, 이 필터는 Spring Security와 여러분의 컨트롤러보다 먼저
실행됩니다. 설정된 리졸버에게 테넌트를 물어 요청이 처리되는 동안 홀더에 넣어 두고, 요청이 끝나면
홀더를 비웁니다.

- 요청에 유효한 kit bearer 토큰이 실려 있으면, 리졸버의 결과와 상관없이 kit의 JWT 필터가
  **토큰의 테넌트**를 그 요청의 테넌트로 삼습니다.
- 리졸버가 테넌트를 정하지 못하면(예: 필수 헤더가 없어 예외를 던짐) 요청은 그대로 진행되고 홀더는
  **비어 있습니다**. 테넌트 소유 데이터를 다루는 코드에서는 아래 예제처럼 빈 홀더를 오류로
  처리하세요.
- 홀더는 **요청이 어느 테넌트를 가리키는지**를 말합니다. 인가 판단이 아닙니다. `header`와
  `subdomain` 리졸버에서는 이 값이 요청에서 그대로 나오고, 유효한 kit 토큰이 없는 요청도
  마찬가지라서 호출자는 아무 테넌트나 지목할 수 있습니다. `jwt` 리졸버는 계정이 아직 존재하는지,
  활성 상태인지 확인하지 않고 토큰에서 테넌트를 읽습니다. 테넌트 소유 데이터를 돌려주거나 바꾸기
  전에, 로그인한 사용자가 그 테넌트에 속하는지 확인하세요.
- 웹 요청 밖(스케줄 작업, 메시지 리스너, 직접 시작한 스레드)에서는 아무도 홀더를 채우지 않습니다.
  `TenantResolver`를 쓰거나, `try` / `finally` 안에서 직접 `set(...)`하고 `clear()`하세요.

```java
// src/main/java/com/example/myapp/InvoiceService.java
import kr.devslab.kit.tenant.TenantContextHolder;

@Service
class InvoiceService {

    private final TenantContextHolder tenantContext;
    private final InvoiceRepository invoices;

    InvoiceService(TenantContextHolder tenantContext, InvoiceRepository invoices) {
        this.tenantContext = tenantContext;
        this.invoices = invoices;
    }

    private String currentTenant() {
        return tenantContext.current()
                .orElseThrow(() -> new IllegalStateException("no tenant in context"))
                .tenantId().value();
    }

    List<Invoice> list() {
        return invoices.findByTenantId(currentTenant());   // 테넌트 간 누수 금지
    }

    Invoice create(String amount) {
        return invoices.save(new Invoice(UUID.randomUUID(), currentTenant(), amount));
    }
}
```

(웹 요청 *밖*에서 테넌트를 resolve해야 하면 — 예: 스케줄 잡 — `TenantResolver`를 주입:
`tenantResolver.resolve().tenantId().value()`.)

### 데이터를 테넌트 단위로 격리

규칙은 단순합니다: **테넌트 소유 엔터티마다 `tenant_id`를 두고 모든 쿼리를 그걸로 필터링.**

```java
// src/main/java/com/example/myapp/Invoice.java
@Entity
class Invoice {
    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false) private String tenantId;
    private String amount;
    // 생성자 + getter …
}
```

```java
// src/main/java/com/example/myapp/InvoiceRepository.java
interface InvoiceRepository extends JpaRepository<Invoice, UUID> {
    List<Invoice> findByTenantId(String tenantId);
    Optional<Invoice> findByIdAndTenantId(UUID id, String tenantId);   // 단건 조회도
}
```

이게 패턴의 전부 — `single`/`multi` 동일합니다.

## 커스텀 리졸버 { #custom-resolver }

내장으로 안 되는 전략(DB 조회, header-or-path, API 키 → 테넌트 매핑)이 필요하면, 자신의
`TenantResolver` 빈을 선언하면 kit 기본이 물러납니다(모든 kit 빈이 `@ConditionalOnMissingBean`):

```java
// src/main/java/com/example/myapp/ApiKeyTenantResolver.java
import kr.devslab.kit.tenant.TenantResolver;
import kr.devslab.kit.tenant.TenantContext;
import kr.devslab.kit.core.id.TenantId;

@Component
class ApiKeyTenantResolver implements TenantResolver {

    private final HttpServletRequest request;   // request-scoped
    private final TenantDirectory directory;     // 당신의 조회기

    ApiKeyTenantResolver(HttpServletRequest request, TenantDirectory directory) {
        this.request = request;
        this.directory = directory;
    }

    @Override
    public TenantContext resolve() {
        String apiKey = request.getHeader("X-Api-Key");
        String tenantId = directory.tenantForApiKey(apiKey);   // 예: DB 조회
        return TenantContext.of(TenantId.of(tenantId));
    }
}
```

## 테넌트 관리

테넌트 생성 / 정지 / 보관은 admin 콘솔 **Tenants** 화면(또는 `tenants` REST 엔드포인트)에서 —
[Admin 콘솔 가이드](admin-console.md#tenants) 참고.

### 테넌트를 정지하면 일어나는 일

상태가 `ACTIVE`가 아닌(정지 또는 보관된) 테넌트의 사용자는 **로그인할 수 없습니다**.
`auth/login`은 `401`로 답하고, `LocalLoginService`는 사유가 `TENANT_NOT_ACTIVE`인
`AccountLoginException`을 던집니다. 이 시도는 비밀번호 실패 횟수에 포함되지 않습니다.

알아 둘 한계가 세 가지 있습니다:

- **이미 발급된 토큰은 만료될 때까지 계속 동작합니다**(`identity.jwt.ttl`, 기본 8시간). 테넌트
  정지는 새 로그인을 막을 뿐, 이미 열린 세션을 끝내지는 않습니다. 특정 사용자를 즉시 차단하려면
  그 계정을 잠그거나 비활성화하세요. 그 사용자의 다음 요청부터 적용됩니다.
- 이 검사는 **등록된**(테넌트 테이블에 있는) 테넌트에 적용됩니다. 한 번도 등록되지 않은 테넌트
  id, 예를 들어 테넌트 행을 만든 적 없는 싱글 테넌트 앱의 암묵적 `default` 테넌트는 차단되지
  않습니다.
- 같은 이유로 **테넌트 행을 삭제해도 그 사용자는 차단되지 않습니다**. 행이 없어지면 그 id는 한
  번도 등록되지 않은 id와 구별되지 않습니다. 테넌트의 사용자를 막으려면 행은 그대로 두고 정지하거나
  보관하세요. 아니면 사용자 계정도 함께 지우세요.

여러분이 만든 테넌트 범위 엔드포인트는 테넌트 상태로 막히지 않습니다. 정지된 테넌트가 그쪽
접근도 잃어야 한다면 거기서 `TenantService.findById(...)`로 확인하세요.

모든 키는 [설정 레퍼런스](../reference/configuration.md#tenant) 참고.
