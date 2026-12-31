# Admin REST API

The kit exposes a management API under `/admin/api/v1`. The companion
[**devslab-kit-admin-ui**](https://github.com/devslab-kr/devslab-kit-admin-ui) is
built directly on it; you can also call it from your own tooling.

| Resource | What it does |
| --- | --- |
| `auth` | Log in (returns a JWT) and change password. |
| `users` | CRUD users, reset password, lock/unlock, change status. |
| `roles` | CRUD roles and assign permissions. |
| `permissions` | CRUD permission definitions. |
| `groups` | CRUD subject groups and manage membership. |
| `menus` | Manage the menu tree (per-item required permission, ordering). |
| `tenants` | CRUD tenants and change tenant status. |
| `policies` | List the registered ABAC policies and **dry-run** a `(subject, action, resource)` tuple without persisting anything. |
| `audit-logs` | Search and filter the audit trail. |
| `diagnostics` | Read-only probes — login test, permission check, menu visibility — with no side effects. |
| `settings` | Live read-only view of the effective `devslab.kit.*` configuration (secrets masked). |
| `bootstrap/status` | Unauthenticated `GET` returning `{ initialized: boolean }` — the branch point for a first-run / setup wizard. |

## Authentication { #authentication }

All endpoints except `bootstrap/status` require a bearer token. Obtain one from
`auth/login`:

```bash
curl -s localhost:8080/admin/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"tenantId":"default","loginId":"admin","rawPassword":"…"}'
# → { "token": "<jwt>", "mustChangePassword": false, ... }
```

Send it as `Authorization: Bearer <jwt>` on subsequent calls. The token carries the
tenant, roles, and the `mustChangePassword` flag (see [Access](../guides/access.md)).

A valid signature is not enough. On every request the kit looks the token's account up
(one primary-key query) and answers `401` when:

- the account no longer exists,
- its status is not `ACTIVE`,
- an administrator has locked it (`PUT /users/{id}/lock`), or
- the token was issued before the account's last password change or reset.

So deleting, disabling or locking a user, resetting their password, or the user changing
their own password ends their existing sessions at the next request. `auth/change-password`
returns a fresh token for the session that made the change. Token timestamps have
one-second precision, so a token issued in the same second as the change, just before it,
is still accepted.

There are two kinds of lock, and only one of them ends sessions:

| Lock | Set by | Sign-in | Open sessions | Ends |
| --- | --- | --- | --- | --- |
| Temporary | `max-failed-attempts` wrong passwords in a row | refused (`401`) | **keep working** | when `lockout-duration` has passed, or on `PUT /users/{id}/unlock` |
| Administrator | `PUT /users/{id}/lock` | refused (`401`) | end at the next request | only on `PUT /users/{id}/unlock` |

The temporary lock leaves sessions alone on purpose. Anyone who knows a login id can cause
it without knowing the password; if it ended sessions too, a stranger could sign any user
out at will. An administrator's lock replaces a temporary one, and unlocking clears the
failed sign-in counter.

`mustChangePassword` is **not** enforced here: the bundled console acts on it, the API does
not refuse requests because of it (see
[Configuration](configuration.md#bootstrap)).

Users of a tenant that is not `ACTIVE` cannot sign in (`401`). Tokens issued before the
tenant was suspended keep working until they expire.

## Authorization

Authentication is not enough: every endpoint also requires the `admin.*` permission
it maps to. Read endpoints require the matching `*.read`, mutating endpoints `*.write`
— for example `GET /users` needs `admin.user.read` and `POST /users` needs
`admin.user.write`. `auth/login` and `bootstrap/status` are public; `auth/change-password`
only needs a valid token. The config sync endpoints (`config/export`, `config/import`)
require `admin.config.sync`.

!!! danger "Admin permissions are platform-wide, not per tenant"
    The admin API is a **platform operator** surface. `admin.*` permissions are not scoped
    to the caller's tenant: endpoints take the tenant as a request parameter and do not
    compare it with the tenant in the caller's token. Anyone holding `admin.user.read` can
    list the users of **every** tenant, `admin.user.write` can create users and reset
    passwords in every tenant, `admin.role.write` can change every tenant's roles, and so
    on. Do not grant `admin.*` permissions to a tenant's own administrators and expect
    them to be confined to that tenant. If tenant-level administrators need
    self-service screens, build those endpoints in your application and scope them with
    `TenantContextHolder`.

Enforcement happens in the kit's security chain, checked against the caller's
**effective permissions** — resolved per request from the roles and groups they hold
(the same grant resolution the [`PermissionChecker`](../guides/access.md) uses), not
read from the token. So granting or revoking a permission takes effect on the caller's
next request, and the JWT stays small. The first-admin bootstrap seeds every `admin.*`
permission onto `PLATFORM_ADMIN`, so the seeded admin can use the whole API at once.

!!! tip "Customising security"
    The security chain and the JWT filter are both `@ConditionalOnMissingBean`, so you
    can supply your own `SecurityFilterChain` or `JwtAuthenticationFilter` to change how
    the surface is protected. The kit's filter is built with
    `new JwtAuthenticationFilter(authTokenService, permissionRepository, tokenAccountVerifier, tenantContextHolder)`;
    a replacement that skips `TokenAccountVerifier` also skips the per-request account
    check described above. For authorization checks inside your own code, inject the
    kit's `PermissionChecker` (see [Access](../guides/access.md)).

## Errors

Every error response is an RFC 7807 [`ProblemDetail`](https://www.rfc-editor.org/rfc/rfc7807)
(`application/problem+json`):

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Validation failed",
  "errors": ["loginId: must not be blank"]
}
```

Read the human-readable message from `detail` (falling back to `title`). Validation
failures add an `errors` array of per-field messages. Common statuses: `401` (bad
credentials, or a request with no usable token: missing, invalid, expired, or belonging to
an account that was deleted, disabled, locked by an administrator or has changed its
password since), `403` (authenticated, but missing the required `admin.*` permission),
`400` (bad input, including the id of a role, permission or group that does not exist
when granting, assigning or adding a member, and a config bundle that is refused), `409`
(conflict, including a change that violates a database constraint).

A `PermissionDeniedException` thrown by `PermissionChecker.check(...)` becomes a `403`
`ProblemDetail` for **any** controller in the application, not only the kit's. Your own
`@ExceptionHandler` or `@ControllerAdvice` for that exception takes precedence.
