package kr.devslab.kit.admin.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import kr.devslab.kit.access.Role;
import kr.devslab.kit.access.core.entity.PlatformPermissionEntity;
import kr.devslab.kit.access.core.service.GroupRoleService;
import kr.devslab.kit.access.core.service.GroupService;
import kr.devslab.kit.access.core.service.PermissionAdminService;
import kr.devslab.kit.access.core.service.RoleAdminService;
import kr.devslab.kit.access.core.service.RolePermissionService;
import kr.devslab.kit.access.core.service.UserRoleService;
import kr.devslab.kit.admin.config.ConfigBundle.MenuDef;
import kr.devslab.kit.admin.config.ConfigBundle.PermissionDef;
import kr.devslab.kit.admin.config.ConfigBundle.RoleDef;
import kr.devslab.kit.admin.config.ConfigBundle.UserDef;
import kr.devslab.kit.core.id.MenuId;
import kr.devslab.kit.core.id.PermissionId;
import kr.devslab.kit.core.id.RoleId;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.core.id.UserId;
import kr.devslab.kit.identity.UserAccountView;
import kr.devslab.kit.identity.UserStatus;
import kr.devslab.kit.identity.core.service.PlatformUserAccountAdminService;
import kr.devslab.kit.menu.core.entity.PlatformMenuEntity;
import kr.devslab.kit.menu.core.service.MenuAdminService;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies a {@link ConfigBundle} to the live database, matching by natural code (ADR 0003).
 * {@code dryRun} computes the diff without writing anything; the whole apply runs in one
 * transaction.
 *
 * <p><strong>merge</strong> (the default) is additive: it creates and updates, never deletes,
 * and never revokes a role's existing permission grants.
 *
 * <p><strong>mirror</strong> makes the target match the bundle exactly: in addition to the
 * merge, it reconciles each role's grants (revoking permissions not in the bundle) and
 * <em>deletes</em> definitional entities absent from the bundle:
 * <ul>
 *   <li><b>menus</b> — deleted leaf-first (a child before its parent);</li>
 *   <li><b>roles</b> — a role still assigned to any user <em>or to any group</em>, of this
 *       tenant or of another one, is <em>skipped</em> (mirror never strips an assignment;
 *       groups are not part of the bundle, so a role reached only through a group is still
 *       in use); otherwise it is deleted together with its permission grants;</li>
 *   <li><b>permissions</b> — revoked from this tenant's roles, then deleted. Note permissions
 *       are global (not tenant-scoped): mirror is intended for single-tenant-per-deployment use
 *       and is dev/staging-only (it is refused under a production profile).</li>
 * </ul>
 *
 * <p>Menus are processed parent-before-child on create so a bundle whose menus are in any
 * order still imports correctly. An existing menu is brought to exactly the bundle's state:
 * its parent is changed when {@code parentCode} differs, and a {@code null} path, icon or
 * required permission in the bundle clears the stored value. Applying the same bundle a
 * second time therefore reports no changes.
 *
 * <p>A bundle is checked before anything is written, in a dry run too, and refused with an
 * {@link IllegalArgumentException} that names the entry when a permission, role or menu has
 * no code, a role has no name, a menu has no label or is listed twice, or the menus'
 * {@code parentCode}s would close a loop (counting the stored parent of menus the bundle
 * does not list). A menu in a loop has no root above it and would disappear from every
 * user's menu together with everything below it.
 *
 * <p>Users are only touched when {@code includeUsers} is set, and only ever created — an
 * existing user is left untouched ({@code skipped}) and no password is ever carried: a
 * created user has no usable password and must have one set by an admin.
 */
public class ConfigImportService {

    /** Placeholder id for a not-yet-created menu during a dry-run (never persisted). */
    private static final UUID DRY_RUN_ID = new UUID(0L, 0L);

    private final PermissionAdminService permissions;
    private final RoleAdminService roles;
    private final RolePermissionService rolePermissions;
    private final MenuAdminService menus;
    private final PlatformUserAccountAdminService userAccounts;
    private final UserRoleService userRoles;
    private final GroupRoleService groupRoles;

    /**
     * Without the group-role service, mirror mode cannot see roles that are assigned to
     * groups and will delete a role that users hold only through a group. Prefer the full
     * constructor.
     */
    public ConfigImportService(
            PermissionAdminService permissions,
            RoleAdminService roles,
            RolePermissionService rolePermissions,
            MenuAdminService menus,
            PlatformUserAccountAdminService userAccounts,
            UserRoleService userRoles
    ) {
        this(permissions, roles, rolePermissions, menus, userAccounts, userRoles, null, null);
    }

    public ConfigImportService(
            PermissionAdminService permissions,
            RoleAdminService roles,
            RolePermissionService rolePermissions,
            MenuAdminService menus,
            PlatformUserAccountAdminService userAccounts,
            UserRoleService userRoles,
            GroupService groups,
            GroupRoleService groupRoles
    ) {
        this.groupRoles = groupRoles;
        this.permissions = permissions;
        this.roles = roles;
        this.rolePermissions = rolePermissions;
        this.menus = menus;
        this.userAccounts = userAccounts;
        this.userRoles = userRoles;
    }

    /** Definitional-only apply (no user sync). */
    @Transactional
    public ImportResult apply(ConfigBundle bundle, String mode, boolean dryRun) {
        return apply(bundle, mode, dryRun, false);
    }

    @Transactional
    public ImportResult apply(ConfigBundle bundle, String mode, boolean dryRun, boolean includeUsers) {
        boolean mirror = "mirror".equalsIgnoreCase(mode);
        TenantId tenant = TenantId.of(bundle.tenantId());
        requireDefinedFields(bundle);

        Upsert perms = importPermissions(bundle.permissions(), dryRun);
        Upsert roleUpsert = importRoles(tenant, bundle.roles(), dryRun, mirror);
        Upsert menuUpsert = importMenus(tenant, bundle.menus(), dryRun);
        ImportResult.Section users = includeUsers
                ? importUsers(tenant, bundle.users(), dryRun)
                : ImportResult.Section.EMPTY;

        Deletions menuDel = Deletions.EMPTY;
        Deletions roleDel = Deletions.EMPTY;
        Deletions permDel = Deletions.EMPTY;
        if (mirror) {
            // Order matters with no FK cascades: menus, then roles, then permissions.
            menuDel = deleteMenusNotIn(tenant, codes(bundle.menus(), MenuDef::code), dryRun);
            roleDel = deleteRolesNotIn(tenant, codes(bundle.roles(), RoleDef::code), dryRun);
            permDel = deletePermissionsNotIn(tenant, codes(bundle.permissions(), PermissionDef::code), dryRun);
        }

        return new ImportResult(
                dryRun,
                mirror ? "mirror" : "merge",
                ImportResult.Section.of(perms.created, perms.updated, permDel.deleted, permDel.skipped),
                ImportResult.Section.of(roleUpsert.created, roleUpsert.updated, roleDel.deleted, roleDel.skipped),
                ImportResult.Section.of(menuUpsert.created, menuUpsert.updated, menuDel.deleted, menuDel.skipped),
                users);
    }

    // ── Checks made before anything is written ───────────────────────────────

    /**
     * Refuses a bundle that leaves out something the database requires, naming the entry.
     * Left unchecked, the write fails on a constraint when the transaction commits and the
     * caller sees a server error that does not say which entry was wrong.
     */
    private static void requireDefinedFields(ConfigBundle bundle) {
        for (PermissionDef def : bundle.permissions()) {
            if (def == null || isBlank(def.code())) {
                throw new IllegalArgumentException("A permission in the bundle has no code.");
            }
        }
        for (RoleDef def : bundle.roles()) {
            if (def == null || isBlank(def.code())) {
                throw new IllegalArgumentException("A role in the bundle has no code.");
            }
            if (def.name() == null) {
                throw new IllegalArgumentException("Role '" + def.code() + "' in the bundle has no name.");
            }
        }
        Set<String> menuCodes = new HashSet<>();
        for (MenuDef def : bundle.menus()) {
            if (def == null || isBlank(def.code())) {
                throw new IllegalArgumentException("A menu in the bundle has no code.");
            }
            if (def.label() == null) {
                throw new IllegalArgumentException("Menu '" + def.code() + "' in the bundle has no label.");
            }
            if (!menuCodes.add(def.code())) {
                throw new IllegalArgumentException(
                        "Menu '" + def.code() + "' is listed more than once in the bundle.");
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * Follows {@code parentOf} upwards from each start code and refuses the bundle when a
     * walk comes back to where it began.
     */
    private static void refuseParentCycle(
            TenantId tenant, Iterable<String> starts, Function<String, String> parentOf) {
        for (String start : starts) {
            List<String> path = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String code = start;
            while (code != null && seen.add(code)) {
                path.add(code);
                code = parentOf.apply(code);
            }
            if (start.equals(code)) {
                path.add(start);
                throw new IllegalArgumentException("Menu parent cycle in the bundle for tenant '"
                        + tenant.value() + "': " + String.join(" -> ", path) + " (each menu followed by its "
                        + "parent). A menu cannot sit below itself. Nothing was imported.");
            }
        }
    }

    // ── Upsert (create / update) ────────────────────────────────────────────

    private Upsert importPermissions(List<PermissionDef> defs, boolean dryRun) {
        Map<String, PlatformPermissionEntity> byCode = permissions.listAll().stream()
                .collect(Collectors.toMap(PlatformPermissionEntity::getCode, Function.identity()));
        Upsert out = new Upsert();
        for (PermissionDef def : defs) {
            PlatformPermissionEntity existing = byCode.get(def.code());
            if (existing == null) {
                out.created.add(def.code());
                if (!dryRun) {
                    permissions.create(def.code(), def.description());
                }
            } else if (!Objects.equals(existing.getDescription(), def.description())) {
                out.updated.add(def.code());
                if (!dryRun) {
                    permissions.updateDescription(PermissionId.of(existing.getId()), def.description());
                }
            }
        }
        return out;
    }

    private Upsert importRoles(TenantId tenant, List<RoleDef> defs, boolean dryRun, boolean mirror) {
        Map<String, Role> roleByCode = roles.listByTenant(tenant).stream()
                .collect(Collectors.toMap(Role::code, Function.identity()));
        Map<UUID, String> permCodeById = permissions.listAll().stream()
                .collect(Collectors.toMap(PlatformPermissionEntity::getId, PlatformPermissionEntity::getCode));
        Map<String, UUID> permIdByCode = permissions.listAll().stream()
                .collect(Collectors.toMap(PlatformPermissionEntity::getCode, PlatformPermissionEntity::getId));

        Upsert out = new Upsert();
        for (RoleDef def : defs) {
            Role existing = roleByCode.get(def.code());
            boolean isNew = existing == null;
            Set<String> currentCodes = isNew ? Set.of() : currentPermissionCodes(existing, permCodeById);
            Set<String> wantCodes = new HashSet<>(def.permissionCodes());
            List<String> toGrant = def.permissionCodes().stream()
                    .filter(code -> !currentCodes.contains(code))
                    .toList();
            // mirror also tightens grants: revoke anything the role has that the bundle doesn't.
            List<String> toRevoke = mirror
                    ? currentCodes.stream().filter(code -> !wantCodes.contains(code)).toList()
                    : List.of();
            boolean renamed = !isNew && !Objects.equals(existing.name(), def.name());

            if (isNew) {
                out.created.add(def.code());
            } else if (renamed || !toGrant.isEmpty() || !toRevoke.isEmpty()) {
                out.updated.add(def.code());
            }

            if (!dryRun) {
                Role role = isNew ? roles.create(tenant, def.code(), def.name()) : existing;
                if (renamed) {
                    roles.rename(role.id(), def.name());
                }
                for (String code : toGrant) {
                    UUID permId = permIdByCode.get(code);
                    if (permId != null) {
                        rolePermissions.grant(role.id(), PermissionId.of(permId));
                    }
                }
                for (String code : toRevoke) {
                    UUID permId = permIdByCode.get(code);
                    if (permId != null) {
                        rolePermissions.revoke(role.id(), PermissionId.of(permId));
                    }
                }
            }
        }
        return out;
    }

    private Set<String> currentPermissionCodes(Role role, Map<UUID, String> permCodeById) {
        return rolePermissions.findPermissionIdsForRole(role.id()).stream()
                .map(id -> permCodeById.get(id.value()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private Upsert importMenus(TenantId tenant, List<MenuDef> defs, boolean dryRun) {
        Map<String, PlatformMenuEntity> byCode = menus.listByTenant(tenant).stream()
                .collect(Collectors.toMap(PlatformMenuEntity::getCode, Function.identity()));
        Map<UUID, String> storedCodeById = new HashMap<>();
        Map<String, UUID> idByCode = new HashMap<>();
        byCode.forEach((code, entity) -> {
            storedCodeById.put(entity.getId(), code);
            idByCode.put(code, entity.getId());
        });
        Function<String, String> storedParent = code -> {
            PlatformMenuEntity entity = byCode.get(code);
            return entity == null || entity.getParentId() == null
                    ? null
                    : storedCodeById.get(entity.getParentId());
        };
        Map<String, MenuDef> defByCode = new LinkedHashMap<>();
        defs.forEach(def -> defByCode.put(def.code(), def));

        // The parents the bundle asks for must not close a loop. Menus the bundle does not
        // list keep their stored parent, and a loop can run through them.
        refuseParentCycle(tenant, defByCode.keySet(),
                code -> defByCode.containsKey(code) ? defByCode.get(code).parentCode() : storedParent.apply(code));

        // A menu can be placed when its parent is stored already or is a new menu of this
        // bundle that can itself be placed. The rest name a parent that exists nowhere and
        // are left alone, as before.
        Set<String> known = new HashSet<>(byCode.keySet());
        boolean grew = true;
        while (grew) {
            grew = false;
            for (MenuDef def : defs) {
                if (!known.contains(def.code())
                        && (def.parentCode() == null || known.contains(def.parentCode()))) {
                    known.add(def.code());
                    grew = true;
                }
            }
        }
        List<MenuDef> pending = defs.stream()
                .filter(def -> known.contains(def.code())
                        && (def.parentCode() == null || known.contains(def.parentCode())))
                .collect(Collectors.toCollection(ArrayList::new));
        Set<String> placeable = pending.stream().map(MenuDef::code).collect(Collectors.toSet());

        // Where every menu will sit once this run is done: a placeable menu under the parent
        // the bundle names, every other one where it is stored now. Checked again because a
        // menu that is left alone keeps a stored parent the first check did not look at.
        Function<String, String> finalParent = code ->
                placeable.contains(code) ? defByCode.get(code).parentCode() : storedParent.apply(code);
        refuseParentCycle(tenant, placeable, finalParent);

        Upsert out = new Upsert();
        Set<String> pendingCodes = new HashSet<>(placeable);
        boolean progress = true;
        while (!pending.isEmpty() && progress) {
            progress = false;
            Iterator<MenuDef> it = pending.iterator();
            while (it.hasNext()) {
                MenuDef def = it.next();
                // Top-down: a menu is written only once everything above its final position
                // is in place. That creates parents before children, and it keeps a reshuffle
                // (a parent and its child swapping places) from passing through a loop.
                if (hasPendingAncestor(def, pendingCodes, finalParent)) {
                    continue;
                }
                PlatformMenuEntity existing = byCode.get(def.code());
                if (existing == null) {
                    out.created.add(def.code());
                    if (dryRun) {
                        idByCode.put(def.code(), DRY_RUN_ID);
                    } else {
                        UUID parentId = def.parentCode() == null ? null : idByCode.get(def.parentCode());
                        PlatformMenuEntity createdEntity = menus.create(
                                tenant, def.code(), def.label(), def.path(),
                                parentId == null ? null : MenuId.of(parentId),
                                def.displayOrder(), def.requiredPermissionCode(), def.icon());
                        idByCode.put(def.code(), createdEntity.getId());
                    }
                } else {
                    UUID wantParentId = def.parentCode() == null ? null : idByCode.get(def.parentCode());
                    if (menuChanged(existing, def, wantParentId)) {
                        out.updated.add(def.code());
                        if (!dryRun) {
                            // replace(), not update(): update() skips nulls, so it could neither
                            // clear a field nor move the item, and the same diff came back on
                            // every run.
                            menus.replace(MenuId.of(existing.getId()), def.label(), def.path(),
                                    wantParentId == null ? null : MenuId.of(wantParentId),
                                    def.displayOrder(), def.requiredPermissionCode(), def.icon());
                        }
                    }
                }
                it.remove();
                pendingCodes.remove(def.code());
                progress = true;
            }
        }
        return out;
    }

    private static boolean hasPendingAncestor(
            MenuDef def, Set<String> pendingCodes, Function<String, String> finalParent) {
        Set<String> seen = new HashSet<>();
        for (String code = def.parentCode(); code != null && seen.add(code); code = finalParent.apply(code)) {
            if (pendingCodes.contains(code)) {
                return true;
            }
        }
        return false;
    }

    private boolean menuChanged(PlatformMenuEntity e, MenuDef def, UUID wantParentId) {
        return !Objects.equals(e.getParentId(), wantParentId)
                || !Objects.equals(e.getLabel(), def.label())
                || !Objects.equals(e.getPath(), def.path())
                || !Objects.equals(e.getIcon(), def.icon())
                || !Objects.equals(e.getRequiredPermissionCode(), def.requiredPermissionCode())
                || e.getSortOrder() != def.displayOrder();
    }

    // ── User sync (create-only) ──────────────────────────────────────────────

    private ImportResult.Section importUsers(TenantId tenant, List<UserDef> defs, boolean dryRun) {
        Map<String, UserAccountView> byLogin = userAccounts.listByTenant(tenant).stream()
                .collect(Collectors.toMap(UserAccountView::loginId, Function.identity(), (a, b) -> a));
        Map<String, UUID> roleIdByCode = roles.listByTenant(tenant).stream()
                .collect(Collectors.toMap(Role::code, role -> role.id().value()));

        List<String> created = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (UserDef def : defs) {
            if (byLogin.containsKey(def.loginId())) {
                skipped.add(def.loginId()); // never overwrite an existing user
                continue;
            }
            created.add(def.loginId());
            if (!dryRun) {
                // No secret is transported: create with no usable password + mustChangePassword.
                UserAccountView user = userAccounts.create(
                        tenant, def.loginId(), def.email(), null, "LOCAL", true);
                for (String roleCode : def.roleCodes()) {
                    UUID roleId = roleIdByCode.get(roleCode);
                    if (roleId != null) {
                        userRoles.assign(user.id(), RoleId.of(roleId), tenant);
                    }
                }
                applyStatus(user.id(), def.status());
            }
        }
        return ImportResult.Section.of(created, List.of(), List.of(), skipped);
    }

    private void applyStatus(UserId id, String status) {
        if (status == null) {
            return;
        }
        try {
            UserStatus parsed = UserStatus.valueOf(status);
            if (parsed != UserStatus.ACTIVE) { // create() already sets ACTIVE
                userAccounts.setStatus(id, parsed);
            }
        } catch (IllegalArgumentException ignored) {
            // unknown status string — leave the account ACTIVE
        }
    }

    // ── Mirror deletes ───────────────────────────────────────────────────────

    private Deletions deleteMenusNotIn(TenantId tenant, Set<String> keep, boolean dryRun) {
        List<PlatformMenuEntity> pending = menus.listByTenant(tenant).stream()
                .filter(m -> !keep.contains(m.getCode()))
                .collect(Collectors.toCollection(ArrayList::new));
        List<String> deleted = new ArrayList<>();
        boolean progress = true;
        while (!pending.isEmpty() && progress) {
            progress = false;
            Iterator<PlatformMenuEntity> it = pending.iterator();
            while (it.hasNext()) {
                PlatformMenuEntity menu = it.next();
                boolean hasPendingChild = pending.stream()
                        .anyMatch(other -> menu.getId().equals(other.getParentId()));
                if (hasPendingChild) {
                    continue; // delete children first
                }
                deleted.add(menu.getCode());
                if (!dryRun) {
                    menus.delete(MenuId.of(menu.getId()));
                }
                it.remove();
                progress = true;
            }
        }
        // any leftover (only possible on a parent cycle, which the schema disallows) — delete anyway
        for (PlatformMenuEntity menu : pending) {
            deleted.add(menu.getCode());
            if (!dryRun) {
                menus.delete(MenuId.of(menu.getId()));
            }
        }
        return new Deletions(deleted, List.of());
    }

    private Deletions deleteRolesNotIn(TenantId tenant, Set<String> keep, boolean dryRun) {
        List<String> deleted = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Role role : roles.listByTenant(tenant)) {
            if (keep.contains(role.code())) {
                continue;
            }
            if (isAssigned(role.id())) {
                skipped.add(role.code()); // still assigned to a user or a group — mirror won't strip it
                continue;
            }
            deleted.add(role.code());
            if (!dryRun) {
                roles.delete(role.id()); // removes the role's grants and assignments with it
            }
        }
        return new Deletions(deleted, skipped);
    }

    /**
     * Whether any user or group holds the role, asked by role id and not by walking this
     * tenant's users and groups: an assignment can be made from another tenant, and deleting
     * the role would cascade to it. Roles reached through a group count too. Groups are not
     * in the bundle, so deleting such a role would silently take permissions away from the
     * group's members.
     */
    private boolean isAssigned(RoleId roleId) {
        return userRoles.isAssigned(roleId) || (groupRoles != null && groupRoles.isAssigned(roleId));
    }

    private Deletions deletePermissionsNotIn(TenantId tenant, Set<String> keep, boolean dryRun) {
        List<Role> tenantRoles = roles.listByTenant(tenant);
        List<String> deleted = new ArrayList<>();
        for (PlatformPermissionEntity perm : permissions.listAll()) {
            if (keep.contains(perm.getCode())) {
                continue;
            }
            deleted.add(perm.getCode());
            if (!dryRun) {
                PermissionId pid = PermissionId.of(perm.getId());
                for (Role role : tenantRoles) {
                    rolePermissions.revoke(role.id(), pid); // idempotent if not granted
                }
                permissions.delete(pid);
            }
        }
        return new Deletions(deleted, List.of());
    }

    private static <T> Set<String> codes(List<T> defs, Function<T, String> code) {
        return defs.stream().map(code).collect(Collectors.toSet());
    }

    /** Mutable accumulator for create/update codes during a single upsert pass. */
    private static final class Upsert {
        final List<String> created = new ArrayList<>();
        final List<String> updated = new ArrayList<>();
    }

    /** Immutable result of a mirror delete pass. */
    private record Deletions(List<String> deleted, List<String> skipped) {
        static final Deletions EMPTY = new Deletions(List.of(), List.of());
    }
}
