# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

The library major aligns with the Spring Boot major: `4.x.y` targets Spring Boot 4.x.

한국어: [CHANGELOG.ko.md](CHANGELOG.ko.md)

## [Unreleased]

## [0.6.0] — 2026-12-30

Security hardening. **Several entries below change behaviour and need action when you
upgrade**; each one is labelled and gives the migration step.

### Security
- **BEHAVIOUR CHANGE: the JWT signing secret has no default.** Releases up to 0.5.0 fell
  back to a published placeholder when `devslab.kit.identity.jwt.secret` was not set, so
  an application that forgot the property signed tokens with a key anyone could read.
  The application now fails at startup, naming the property, when the secret is missing,
  shorter than 32 bytes, or equal to that placeholder. The example values that the
  tutorial and the sample application have shown (`dev-only-change-me-32-bytes-minimum!`,
  `dev-only-32byte-jwt-key-please-override!`) are just as public: they still work for
  local development, and the application refuses to start with one of them while a
  profile named `prod` or `production` (in any letter case) is active. The tutorial now
  reads the secret from `DEVSLAB_JWT_SECRET`.
  *Migration:* set `devslab.kit.identity.jwt.secret` to a random value of at least 32
  bytes in every environment, tests included (for example `openssl rand -base64 48`). If
  you were running on the placeholder, treat every token issued so far as forgeable;
  changing the secret invalidates them.
- **BEHAVIOUR CHANGE: config sync requires a permission and an allowed profile.**
  `GET /config/export` and `POST /config/import` were reachable by any authenticated
  caller. They now require `admin.config.sync` (`401` without a token, `403` without the
  permission). The first-admin bootstrap grants it to `PLATFORM_ADMIN`, on existing
  installations too. The environment guard is now an allowlist
  (`devslab.kit.config-sync.allowed-profiles`, default `[local, dev]`) instead of a
  blocklist of `prod` / `production`: with `enabled=true` the application fails at startup
  unless an active profile is on the list, and an environment with **no** active profile
  no longer starts. A profile named `prod` or `production` blocks the feature in any
  letter case (`Prod`, `PRODUCTION`), also next to an allowed profile, unless that name
  is on the list spelled the same way.
  *Migration:* grant `admin.config.sync` to the roles that should use config sync (nothing
  to do for `PLATFORM_ADMIN` when the bootstrap is enabled). If you enable config sync
  outside `local` / `dev`, list that profile in `allowed-profiles`, or run with one of the
  default profiles.
- **BEHAVIOUR CHANGE: failed sign-ins are now counted, and accounts lock.** The failure
  counter and the lock were written inside the transaction that the rejected sign-in then
  rolled back, so `max-failed-attempts` and `lockout-duration` never took effect. The
  bookkeeping now commits even though the sign-in throws: the configured number of
  failures locks the account, `lockedUntil` is honoured, and a successful sign-in resets
  the counter. The account row is locked in the database for the length of an attempt, so
  wrong passwords sent in parallel are counted one by one: the account locks after exactly
  `max-failed-attempts` of them and no further password is compared while the lock lasts.
  Sign-in attempts for the same account therefore run one after another.
  *Migration:* lockouts will now happen, with the defaults after 5 wrong passwords, for 15
  minutes. Review `devslab.kit.identity.max-failed-attempts` and `lockout-duration`
  before you upgrade, tell your support team to expect locked accounts, and unlock one
  early with `PUT /admin/api/v1/users/{id}/unlock` (or the console), which also clears the
  counter.
  *Open sessions:* this temporary lock refuses new sign-ins (`401`) until `lockedUntil`
  passes. It does **not** end sessions that are already open. Anyone who knows a login id
  can cause it with a few wrong passwords, and a lock that also signed the user out would
  let a stranger end any user's session at will. A lock set by an administrator
  (`PUT /users/{id}/lock`) is different: it has no end time, ends open sessions at their
  next request, replaces a temporary lock, and stays until someone unlocks the account.
  *Note:* if you call `LocalLoginService.login` inside your own transaction and roll that
  transaction back, the bookkeeping is rolled back with it.
- **BEHAVIOUR CHANGE: a token stops working when its account does.** A token used to stay
  valid until it expired, even after the account was deleted, disabled or locked, or its
  password was changed or reset. Each admin API request now checks the account (one
  primary-key query, not cached) and answers `401` when the account is gone, not `ACTIVE`,
  locked, or has changed its password since the token was issued. `auth/change-password`
  returns a fresh token for the session that made the change.
  *Migration:* clients must handle `401` by signing in again. A token signed for a user id
  that is not in `platform_user_account` is no longer accepted by the admin API. A custom
  `AuthTokenService` should implement the new `verify(String)` so the issue time is known;
  with the default implementation, tokens of an account are rejected once that account has
  ever changed its password. Token timestamps have one-second precision, so a token issued
  in the same second as a password change, just before it, remains valid. The comparison
  uses the application's clock, so nodes whose clocks disagree widen that window by the
  difference.
  *Which lock ends sessions:* only an administrator's lock (`PUT /users/{id}/lock`). The
  temporary lock that failed sign-ins set refuses new sign-ins and leaves open sessions
  alone; see the next entry.
- **BEHAVIOUR CHANGE: unauthenticated admin API requests get `401`, not `403`.** A request
  with no token, or with one that is invalid, expired or no longer usable, is answered
  `401`; `403` now always means "authenticated but not permitted".
  *Migration:* clients that treated `403` as "sign in again" should do so on `401`.
- **Deleting a role, permission or user no longer leaves grants behind.** Deleting a role
  left its user assignments, group assignments and permission grants in place, and
  holders kept the role's permissions. The services now delete dependent rows in the same
  transaction, the permission query ignores grants whose role no longer exists, and
  deleting a user removes that user's role assignments and group memberships.
- **BEHAVIOUR CHANGE: users of a suspended tenant cannot sign in.** Sign-in is refused
  (`401`, reason `TENANT_NOT_ACTIVE`) when the tenant is registered and its status is not
  `ACTIVE`. Tokens issued before the suspension keep working until they expire. A tenant
  whose row is *deleted* is not blocked: the registry is optional, so an id with no row is
  let through. Suspend or archive a tenant to keep its users out.
  *Migration:* code that switches over `LoginFailureReason` needs a branch for the new
  constant.
- **The login failure metric cannot be used to create unbounded series.**
  `devslab.identity.login.failure` was tagged with the tenant id taken from the
  unauthenticated request. The tag is now the tenant id only for the default tenant or a
  registered one, and `unknown` otherwise.
- **BEHAVIOUR CHANGE for custom `PermissionChecker` implementations: implement
  `permissionCodesOf(UserId)`.** The menu tree is now filtered for the user passed to
  `menusFor(user)` instead of the caller on the current thread (computing a menu for
  someone else used to return the caller's view), and the kit's menu filter asks the
  checker for that user's permissions through this new method. Its default implementation
  throws `UnsupportedOperationException`, so a checker that does not override it breaks
  every `menusFor(...)` call. The application logs a warning at startup that names the
  class; it still starts, because an application that never asks the kit for a menu is not
  affected.
  *Migration:* implement `permissionCodesOf(UserId)` in your `PermissionChecker`, or set
  `devslab.kit.menu.enabled=false` if you do not use the kit's menus.

### Fixed
- **`TenantContextHolder` is populated.** Nothing ever set it, so `current()` was always
  empty. A servlet filter now binds the resolved tenant for each request and clears it
  afterwards; with a valid kit token the token's tenant is used. The filter runs before
  Spring Security (order -101) and clears the holder when the request ends, so it
  overrides a filter of your own that ran earlier. If you populated the holder yourself,
  remove that code and supply a `TenantResolver` bean, or define your own
  `TenantContextFilter` bean, which replaces the kit's. The holder says which tenant the
  request names, not that the caller may act for it: with the `header` and `subdomain`
  resolvers, and for any request without a valid kit token, the value comes from the
  request itself. Authorize separately.
- **The menu cache is evicted when menus or grants change.** Previously a user kept a
  stale menu until the cache entry expired. The whole menu cache is cleared after the
  changing transaction commits, once per transaction however many changes it made, and
  not at all when it rolls back. With the in-memory cache eviction is per node; use Redis
  when you run more than one. A menu read that started before the commit can still store
  the tree it built from the old state; that entry lasts until the next change or until it
  expires.
- **Config import is idempotent.** A menu whose parent changed is now moved, fields the
  bundle leaves empty (`path`, `icon`, `requiredPermissionCode`) are cleared instead of
  being reported as updated on every run without being written, and `mirror` no longer
  deletes a role that is still held: through a group, or by a user or group of another
  tenant. Applying the same bundle twice reports no changes the second time.
  **BEHAVIOUR CHANGE:** `merge` now clears a menu's `path`, `icon` and
  `requiredPermissionCode` when the bundle leaves them empty, and moves a menu with no
  `parentCode` to the root. A bundle is the full definition of each menu it lists.
  **BEHAVIOUR CHANGE:** an import whose menus would form a parent loop (`a` under `b`,
  `b` under `a`, any length, also through the stored parent of a menu the bundle does not
  list) is refused as a whole with `400`, in a dry run too, and nothing is written. Such a
  loop used to be imported, and its menus then vanished from every user's menu because
  the tree is built from the roots. `MenuAdminService.replace` refuses to move a menu
  under one of its own descendants for the same reason. A bundle entry without a required
  field (a permission, role or menu without `code`, a role without `name`, a menu without
  `label`) or a menu listed twice is also refused with `400` and a message that names the
  entry, instead of failing on a database constraint with `500`.
  *Migration:* fix the bundle the message names.
- **`PermissionDeniedException` is a `403` from any controller.** Thrown from a
  controller outside the kit's package it surfaced as a `500`. An application's own
  handler for the exception still takes precedence.

### Changed
- **Database migrations `V12` and `V13`** (applied automatically by the kit's Flyway run).
  `V12` deletes role assignments, group-role assignments and permission grants that point
  at a role or permission that no longer exists, then adds foreign keys with
  `ON DELETE CASCADE` from those tables to `platform_role` and `platform_permission`. It
  is safe on a database that already contains such orphans. `V13` adds the nullable column
  `platform_user_account.credentials_changed_at`.
  **If the kit's Flyway run is not active** (`spring.flyway.enabled=false`, or you
  apply the kit's scripts with your own tooling), apply `V12` and `V13` by hand before you
  start the new version: it reads `credentials_changed_at` on every authenticated request.
  **BEHAVIOUR CHANGE:** assigning or granting with the id of a role, permission or group
  that does not exist is refused instead of storing a dangling row.
  `POST /roles/{id}/permissions/{permissionId}`, `POST /roles/{id}/users/{userId}`,
  `POST /groups/{id}/roles/{roleId}` and `POST /groups/{id}/members/{userId}` answer
  `400` with a message that names the missing role, permission or group, and the services
  behind them throw `IllegalArgumentException`. Any other constraint violation that
  reaches the admin API (two requests creating the same thing at once, for example) is
  answered `409` instead of `500`, without the database's message.
  *Migration:* clients that sent unknown ids and expected success must send existing ones.
  No foreign key is added on `user_id` columns, the user id is not checked, and rows for
  unknown user ids are not deleted, because users may live in an external identity
  provider.
- **BEHAVIOUR CHANGE: `JwtAuthenticationFilter` constructor.** It is now
  `(AuthTokenService, JpaPlatformPermissionRepository, TokenAccountVerifier, TenantContextHolder)`;
  the two-argument constructor was removed so that a filter cannot be built without the
  account check.
  *Migration:* if you construct the filter yourself, inject the kit's
  `TokenAccountVerifier` bean and pass the `TenantContextHolder` (or `null`).
- The access, role, permission and menu admin services have new constructors taking an
  `ApplicationEventPublisher`. The previous constructors remain, but services built with
  them do not announce changes, so the menu cache is not evicted for those changes.
  `ConfigImportService` has a new constructor taking the group services; with the previous
  one `mirror` only sees direct user assignments.
- `PUT /users/{id}/unlock` (`PlatformUserAccountAdminService.unlock`) now also clears the
  failed sign-in counter and `lockedUntil`, so the next wrong password counts as the first.
  `PUT /users/{id}/lock` clears `lockedUntil`, so an administrator's lock does not lapse
  when an earlier temporary lock would have.
- `IdentityAutoConfiguration.authTokenService` takes the `Environment` as a third
  argument. The two-argument method remains for code that calls it directly; it cannot
  see the active profiles, so it does not apply the production check on example secrets.

### Added
- `devslab.kit.config-sync.allowed-profiles`.
- `AuthTokenService.verify(String)` and `VerifiedAuthToken`, `TokenAccountVerifier`,
  `LoginFailureReason.TENANT_NOT_ACTIVE`, `PermissionChecker.permissionCodesOf(UserId)`,
  `MenuAdminService.replace(...)`, `TenantContextFilter`, and the events
  `AccessGrantsChangedEvent`, `MenuChangedEvent` and `UserAccountDeletedEvent`.
- `UserRoleService.isAssigned(RoleId)`, `GroupRoleService.isAssigned(RoleId)` and
  `JpaPlatformUserAccountRepository.findForSignIn(tenantId, loginId)` (the row-locking
  lookup that sign-in uses).

### Documentation
- The README and the configuration reference now state that `mustChangePassword` is
  enforced by the bundled console only; the API does not refuse requests because of it.
- The admin API reference warns that `admin.*` permissions are platform-wide: granting
  them to a tenant-level user gives access to every tenant.

## [0.5.0] — 2026-06-03

### Added
- **Config-driven RBAC seed.** `devslab.kit.bootstrap.seed` provisions starter
  permissions and roles (with grants) idempotently on boot, so consumers don't have
  to hand-create them in the console. Declare your domain's permission codes and the
  roles that group them:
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
  Additive only — every boot creates what's missing and adds the listed grants, but
  never revokes or deletes; a permission referenced by a role is auto-created.
  Permissions are global; roles are created in `bootstrap.tenant-id`. See the
  [bootstrap guide](guides/bootstrap.md#seed).
- **JWT tenant resolver.** `devslab.kit.tenant.resolver: jwt` now resolves the active
  tenant from the kit-issued bearer token's `tenant` claim (falling back to
  `default-tenant-id` when there's no token) instead of failing at startup. It reads
  the kit's own HS256 token; validating external OAuth2 / OIDC tokens remains a
  separate concern. See the [tenancy guide](guides/tenancy.md).

## [0.4.2] — 2026-06-03

### Added
- **List a user's roles and groups.** `GET /admin/api/v1/users/{id}/roles` and
  `GET /admin/api/v1/users/{id}/groups` return the role / group ids assigned to a user, so the
  admin console can manage a user's access from the user side (assign/revoke continue to live
  on the role and group resources: `POST/DELETE /roles/{roleId}/users/{userId}` and
  `/groups/{groupId}/members/{userId}`). Returned as a stable `[{ "value": "<uuid>" }]` array.

## [0.4.1] — 2026-06-03

### Fixed
- **Audit log search returns a stable paged structure.** `GET /admin/api/v1/audit-logs` now
  serializes via Spring Data's `PagedModel` (`{ content, page: { size, number, totalElements,
  totalPages } }`) instead of a raw `PageImpl`, removing the "Serializing PageImpl instances
  as-is is not supported" warning and giving a stable JSON contract. Contained to the kit's own
  endpoint — no global `@EnableSpringDataWebSupport`, so a consumer's own pagination is unaffected.

## [0.4.0] — 2026-06-03

### Added
- **Config sync across environments (ADR 0003).** Promote definitional platform config —
  permissions, roles (+ their permission codes) and menus — from one environment to another as
  a portable, code-keyed bundle, instead of hand-editing each target database.
  - `GET /admin/api/v1/config/export` and `POST /admin/api/v1/config/import`.
  - **merge** (default, additive — creates and updates, never deletes) and **mirror** (makes the
    target match the bundle: reconciles each role's grants and deletes definitional entities
    absent from the bundle — menus leaf-first; a role still assigned to a user is skipped;
    permissions revoked then deleted).
  - **dry-run by default** — the import returns a per-section diff (created / updated / deleted /
    skipped) and writes nothing unless `dryRun=false`.
  - **Opt-in user sync** (`includeUsers`, default off): export carries users by login id with
    **no password**; import is create-only and never overwrites an existing user.
  - **Off by default** (`devslab.kit.config-sync.enabled`) and **refused under a production
    profile** (`prod`/`production`, ADR 0003 §5) — promote config via the committed bundle on
    deploy, not an ad-hoc push to prod.
  - A **Config Sync** page in the [admin console](https://github.com/devslab-kr/devslab-kit-admin-ui)
    drives export / import / dry-run diff / apply.

### Notes
- No migration required: config sync adds no tables and is inert unless explicitly enabled.

## [0.3.0] — 2026-06-02

### Changed
- **The kit's Flyway migrations now run on their own schema-history table.** They
  moved from the default `classpath:db/migration` (`flyway_schema_history`) to
  `classpath:db/devslab-kit` (`devslab_kit_schema_history`), run by a dedicated
  programmatic Flyway in `KitFlywayAutoConfiguration` (not a `Flyway` bean, so the
  consumer's auto-configured Flyway is left intact). The consumer's default
  `classpath:db/migration` + `flyway_schema_history` is left entirely to the app, so
  a consumer can ship its own `V1__*.sql` with **no version collision**, and the kit
  can add migrations across releases without disturbing the consumer's ordering. The
  consumer's Flyway runs first (on an empty schema); the kit runs second with
  `baselineOnMigrate`. **No consumer configuration is required.**
  - **Upgrade:** a `0.2.x` database that already applied the kit migrations on the
    default `flyway_schema_history` must be recreated (pre-1.0; only demo/local DBs
    exist). New databases need no action.

### Changed (breaking)
- **The admin API now returns RFC 7807 `ProblemDetail`** (`application/problem+json`)
  for every error, replacing the bespoke `ApiError` body. The members are
  `type` / `title` / `status` / `detail`, plus an `errors` extension carrying
  per-field validation messages. Read the human-readable message from `detail`
  (falling back to `title`) — the previous top-level `message` field is gone, and the
  `kr.devslab.kit.admin.ApiError` record was removed. `devslab-kit-admin-ui` is
  updated in lockstep to read `detail`.

## [0.2.1] — 2026-06-02

### Changed
- **OpenAPI / Swagger UI is now bundled in the starter** — `0.2.0` shipped springdoc
  as `compileOnly`, so Swagger UI only appeared if the consumer added springdoc
  themselves. The starter now depends on `springdoc-openapi-starter-webmvc-ui`
  (`api`), so `/swagger-ui` and `/v3/api-docs` come up from the starter alone —
  matching the kit's "add the starter, nothing else" promise. Turn it off with
  `devslab.kit.openapi.enabled=false`, or `exclude` the `org.springdoc` dependency to
  drop the jar (both documented in the configuration reference).

## [0.2.0] — 2026-06-02

### Added
- **OpenAPI / Swagger UI auto-configuration** — when springdoc-openapi is on the
  classpath (declared `compileOnly` by the kit; a consumer opts in by adding
  `springdoc-openapi-starter-webmvc-ui`), `/swagger-ui.html` and `/v3/api-docs`
  come up with no wiring and the `/admin/api/v1/**` endpoints are collected into one
  group. Disable without removing the dependency via `devslab.kit.openapi.enabled=false`
  (typical in production). The `OpenAPI` document and admin `GroupedOpenApi` beans are
  `@ConditionalOnMissingBean`, so a consumer can override either. Targets springdoc
  `3.0.x` (the Spring Boot 4 line).

## [0.1.0] — 2026-06-01

First public release.

### Added
- **Maven Central publishing** — every library module ships to Maven Central via
  the vanniktech maven-publish plugin (Central Portal, signed, auto-release on a
  `v*` tag). `release.yml` publishes the artifacts and opens a GitHub Release.
- **Zero-config JPA self-registration** — the starter contributes its own
  `@Entity` types and Spring Data repositories to a consumer running a plain
  `@SpringBootApplication` in any package, with no `@EntityScan`,
  `@EnableJpaRepositories`, or `scanBasePackages`. It broadens scanning rather
  than replacing it, so the consumer's own entities and repositories keep working
  (proven by an external-consumer integration test under `com.example.consumer`).
- **Zero-config admin API web layer** — the admin controllers, error handler, and
  security chain auto-register too, so `/admin/api/v1/**` comes up from the starter
  alone (servlet web apps), again with no component-scan configuration.
- **Authorization enforced on the admin API** — every `/admin/api/v1/**` endpoint
  requires the `admin.*` permission it maps to (read → `*.read`, mutating →
  `*.write`), enforced by the kit's security chain against the caller's effective
  permissions (resolved per request from their roles and groups, so a grant or
  revocation takes effect on the next call). The first-admin bootstrap seeds every
  `admin.*` permission onto `PLATFORM_ADMIN`, so the seeded admin can use the whole
  API immediately. `login` and `bootstrap/status` stay public.
- **Pluggable cache** (ADR 0002) — `devslab.kit.cache.type` = `in-memory` /
  `redis` / `none`. The Redis backend owns JSON serialization (no `Serializable`,
  no serializer wiring), and the per-user menu cache now rides this shared cache
  manager instead of its own map.
- **First-admin bootstrap** (ADR 0001) — opt-in, property-driven provisioning so
  a fresh database can reach a usable dashboard without a permanent backdoor.
  `devslab.kit.bootstrap.*` (OFF by default) idempotently creates a tenant, a
  `PLATFORM_ADMIN` role with the full `admin.*` permission set, and one admin
  user on first boot. A blank password generates a strong random one logged
  once; a prod safety pin refuses a weak password under a `prod`/`production`
  profile.
- **Forced password change** — `must_change_password` flag (`V11`) on the user
  account, surfaced through `CurrentUser`, the JWT claim, and the login
  response. Self-service `POST /admin/api/v1/auth/change-password` verifies the
  old password, sets the new one, clears the flag, and re-issues a token.
- **Bootstrap status probe** — unauthenticated `GET /admin/api/v1/bootstrap/status`
  returning `{ initialized: boolean }`, the branch point for a future guided
  first-run / setup wizard (ADR 0001 §6).

### Fixed
- **JWT validation now honours the injected `Clock`** — `JjwtAuthTokenService.parse()`
  validated token expiry against the real system clock instead of the injected one,
  making validation untestable with a fixed clock and asymmetric with `issue()`.
  Production behaviour is unchanged (the runtime uses `Clock.systemUTC()` on both
  paths).

### Changed
- `sample-app` switched off its `SampleSeedRunner` onto the starter's
  `devslab.kit.bootstrap.*` runner (local-dev shape: `admin/admin`,
  `must-change-password=false`).

### Added (initial scaffold)
- Initial project scaffold (Spring Boot 4 + Java 21 + Gradle).
- Base dependencies: Spring Web MVC, Spring Security, Spring Data JPA, Spring Data Redis,
  Flyway (PostgreSQL), Spring Boot Actuator, GraalVM Native, Testcontainers (PostgreSQL + Redis),
  Docker Compose support.
- Base package `kr.devslab.kit`.
- Gradle multi-module split into 14 modules (planning doc §5):
  `devslab-kit-core`, `-{identity,access,tenant,menu,audit}-{api,core}`,
  `-autoconfigure`, `-spring-boot-starter`, `-sample-app`.
- Core value objects: `UserId`, `TenantId`, `RoleId`, `PermissionId`, `MenuId`, `PublicId`,
  `DevslabKitException`.
- Tenant: `TenantContext`, `TenantContextHolder`, `TenantResolver`, `TenantMode` (api) +
  `DefaultTenantContextHolder`, `FixedTenantResolver` (core). The one fully wired vertical
  used to prove the AutoConfig override pattern.
- Identity (api): `CurrentUser`, `CurrentUserProvider`, `UserStatus`, `LoginCommand`,
  `LoginResult`, `UserAccountView`, `PasswordHasher`, `LoginFailureReason`,
  `AccountLoginException`, `LoginSucceededEvent`, `LoginFailedEvent`,
  `UserAccountCreatedEvent`.
  Identity (core, first-pass): `PlatformUserAccountEntity` + `JpaPlatformUserAccountRepository`,
  `BCryptPasswordHasher`, `LocalLoginService`, `PlatformUserAccountService`,
  `DefaultCurrentUserProvider`, `V1__platform_user_account.sql`.
- Access (api): `Permission`, `Role`, `PermissionChecker`, `PermissionDeniedException`.
  Access (core, first-pass): `Platform{Role,Permission,UserRole,RolePermission}Entity`
  + Jpa repos, `UserRoleService`, `RolePermissionService`, `DefaultPermissionChecker`,
  `V2__platform_access.sql`.
- Menu (api): `MenuItem`, `MenuTree`, `MenuProvider`.
  Menu (core, first-pass): `PlatformMenuEntity` + `JpaPlatformMenuRepository`,
  `MenuTreeBuilder`, `PermissionBasedMenuFilter`, `DefaultMenuProvider`,
  `V3__platform_menu.sql`.
- Audit (api): `AuditEvent`, `AuditActor`, `AuditAction`, `AuditTarget`,
  `AuditEventPublisher`.
  Audit (core, first-pass): `PlatformAuditLogEntity` + `JpaPlatformAuditLogRepository`,
  `AuditLogService` (Jackson-serialized metadata), `DefaultAuditEventPublisher`,
  `V4__platform_audit_log.sql`.
- `DevslabKitProperties` (`devslab.kit.*` prefix) + 5 `AutoConfiguration`s with
  `@ConditionalOnMissingBean` overrides: `Tenant`, `Identity`, `Access`, `Menu`, `Audit`.
- `devslab-kit-sample-app` smoke-tests all 8 starter beans (`TenantResolver`,
  `TenantContextHolder`, `CurrentUserProvider`, `PasswordHasher`, `LocalLoginService`,
  `PermissionChecker`, `MenuProvider`, `AuditEventPublisher`) plus a BCrypt round-trip.

### Notes
- Targeting Spring Boot 4.0.6 (release) and Java 21 instead of SB 4.1-SNAPSHOT / Java 25.
  The combination of SB SNAPSHOT + Java 25 was tripping up IntelliJ Gradle integration on
  some setups; pinning to released versions keeps the import path predictable. Will revisit
  Java 25 once SB 4.1.x ships a release.
