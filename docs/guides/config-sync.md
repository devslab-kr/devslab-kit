# Config Sync

Promote **definitional platform config** — permissions, roles (and the permission codes
they grant) and menus — from one environment to another as a portable, code-keyed bundle,
instead of hand-editing each target database.

The admin console can manage the whole RBAC graph at runtime, but that config lives in the
**database**, not in code. A team designs it locally, then needs the *same* structure in
dev / staging / production — each with its own database. Config sync is the first-class way
to move it. See [ADR 0003](../adr/0003-config-sync.md) for the rationale and design.

!!! warning "Off by default, and only where you allow it"
    Config sync is a **dev/staging convenience**, disabled unless you opt in. Even when
    enabled it **starts only under an allowed Spring profile** (`local` and `dev` unless you
    list others) and the application fails at startup anywhere else, including an
    environment that sets no profile at all. Production config is promoted by applying the
    git-committed bundle on deploy — not by an ad-hoc push to a live system.

## Enable it

```yaml
# src/main/resources/application.yml
devslab:
  kit:
    config-sync:
      enabled: true   # default false — the whole surface (endpoints + UI) is inert otherwise
```

With `enabled=true` the application fails fast at startup, with a message naming the
property to change, unless **at least one active profile is on the allowlist**:

| Active profiles | Result |
| --- | --- |
| `local` or `dev` | starts |
| none | fails |
| `staging`, `default`, or any other name not on the list | fails |
| `dev,prod` (a production profile next to an allowed one) | fails |
| `dev,Prod` or `dev,PRODUCTION` (the production name in another letter case) | fails |

The allowlist is `devslab.kit.config-sync.allowed-profiles` and defaults to `[local, dev]`.
To use config sync on another environment, add that environment's profile on purpose
(setting the property replaces the default list, so repeat the ones you still want):

```yaml
# application-staging.yml
devslab:
  kit:
    config-sync:
      enabled: true
      allowed-profiles: [local, dev, staging]
```

`prod` / `production` start only if you put that very name on the list. That is the
documented way to enable it deliberately; think twice before you do. The production names
are recognised in any letter case, and the name on the list must be spelled exactly like
the active profile.

## Who may call it

Both endpoints require a signed-in caller holding the **`admin.config.sync`** permission:
no token is `401`, a token without the permission is `403`. No other `admin.*` permission
implies it. The first-admin bootstrap grants it to `PLATFORM_ADMIN`, on existing
installations as well (the seed is additive and runs on every boot while
`bootstrap.enabled=true`). If you do not use the bootstrap, create the permission and
grant it to a role yourself.

An export contains the whole role and permission model, and an import can rewrite it, so
treat this permission as equivalent to full administrative access.

## What's in the bundle

| Included (definitional) | Excluded |
| --- | --- |
| Permissions (`code`, description) | Audit logs (history) |
| Roles (`code`, name, **permission codes**) | ABAC policies (these are *code*, not data) |
| Menus (`code`, parent code, label, path, icon, required permission code, order) | Passwords / secrets |
| Users — **opt-in only**, by login id, with role codes and **no password** | |

Everything is keyed by **natural codes**, never database UUIDs, so a bundle exported from one
environment applies cleanly to another whose ids differ.

## Endpoints

| | |
| --- | --- |
| `GET /admin/api/v1/config/export?tenantId={t}&includeUsers=false` | Returns the bundle as JSON. |
| `POST /admin/api/v1/config/import?mode=merge&dryRun=true&includeUsers=false` | Applies a bundle; returns a per-section diff. |

## A full round trip

Move config from your local box to staging — copy-paste:

```bash
# 1. on LOCAL — export the definitional bundle to a file
curl -G localhost:8080/admin/api/v1/config/export \
  -H 'Authorization: Bearer <local-token>' \
  --data-urlencode 'tenantId=default' \
  --data-urlencode 'includeUsers=false' \
  -o config-bundle.json

# 2. commit it so the promotion is reviewable + versioned
git add config-bundle.json && git commit -m "chore: rbac bundle"

# 3. on STAGING — DRY-RUN first (writes nothing, returns the diff)
curl -X POST 'https://staging.example.com/admin/api/v1/config/import?mode=merge&dryRun=true' \
  -H 'Authorization: Bearer <staging-token>' \
  -H 'Content-Type: application/json' \
  --data-binary @config-bundle.json

# 4. review the diff, then apply for real
curl -X POST 'https://staging.example.com/admin/api/v1/config/import?mode=merge&dryRun=false' \
  -H 'Authorization: Bearer <staging-token>' \
  -H 'Content-Type: application/json' \
  --data-binary @config-bundle.json
```

## Modes

- **`merge`** (default) — additive. Creates and updates; **never deletes**, and never revokes
  a role's existing grants. Idempotent: re-applying the same bundle reports no changes. A
  menu follows the bundle exactly, including its parent (a menu whose `parentCode` changed
  is moved, one with no `parentCode` becomes a root) and fields the bundle leaves empty
  (`path`, `icon`, `requiredPermissionCode` are cleared).
- **`mirror`** — makes the target *match the bundle exactly*. On top of the merge it reconciles
  each role's grants (revoking permissions the bundle omits) and **deletes** definitional
  entities absent from the bundle:
    - **menus** are deleted leaf-first (a child before its parent);
    - a **role still held by someone is skipped**: one assigned to a user directly or to a
      group, whether that user or group belongs to this tenant or to another one. Mirror
      never strips a role people hold;
    - **permissions** are revoked from the tenant's roles, then deleted.

!!! danger "Mirror deletes"
    `mirror` removes things. Always review the **dry-run** diff before applying, and prefer it
    only for single-tenant-per-deployment setups (permissions are global).

## Dry-run first

`dryRun=true` is the **default**. The import computes the full diff and writes nothing. The
result reports, per section (`permissions` / `roles` / `menus` / `users`), what would be:

- **created**, **updated**, **deleted** (mirror only), and **skipped** (a role in use, or an
  existing user).

The dry run and the real run report the same diff, and applying the same bundle a second
time reports nothing created, updated or deleted.

## Bundles that are refused

A bundle is checked before anything is written, in a dry run too. The import answers `400`
with a message that names the entry, and changes nothing, when:

- a permission, role or menu has no `code`, a role has no `name`, or a menu has no `label`;
- a menu is listed twice;
- the menus' `parentCode`s form a loop (`a` under `b` and `b` under `a`, or a longer
  chain), also when the loop runs through the stored parent of a menu the bundle does not
  list. A menu in a loop has no root above it and would disappear from every user's menu.

A menu whose `parentCode` names a menu that exists neither in the bundle nor in the target
is left untouched and is not reported.

Apply for real with `dryRun=false` once the preview matches your intent.

## User sync (opt-in)

With `includeUsers=true`:

- **export** carries users by login id — email, status and role codes — but **never a
  password**.
- **import** is **create-only**: a missing user is created with no usable password and
  `mustChangePassword`, then assigned its roles by code. An **existing user is never
  overwritten** (it is reported as `skipped`). Set the password via the admin console afterwards.

Users are operational data; leave `includeUsers` off unless you specifically want to seed
accounts into a fresh environment.

## Recommended workflow

1. Design config locally against your local database (admin console or API).
2. **Export** the bundle (`includeUsers=false` for definitional-only).
3. Commit the bundle JSON to git — it is now reviewable, versioned config.
4. On the target, **dry-run** the import and review the diff.
5. Apply (`dryRun=false`). Use `merge` to add/update; `mirror` only when you intend the target
   to match the bundle exactly.

## Admin console

The [admin console](admin-console.md#config-sync) has a **Config Sync** page that drives the
whole flow: export (view / download / copy), import (paste or upload → dry-run diff → apply),
the `merge`/`mirror` switch, and the user-sync toggle.
