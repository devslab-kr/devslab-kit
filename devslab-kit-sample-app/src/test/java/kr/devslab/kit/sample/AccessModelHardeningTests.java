package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import kr.devslab.kit.access.Group;
import kr.devslab.kit.access.Role;
import kr.devslab.kit.access.core.service.GroupMembershipService;
import kr.devslab.kit.access.core.service.GroupRoleService;
import kr.devslab.kit.access.core.service.GroupService;
import kr.devslab.kit.admin.config.ConfigBundle;
import kr.devslab.kit.admin.config.ConfigBundle.MenuDef;
import kr.devslab.kit.admin.config.ConfigBundle.RoleDef;
import kr.devslab.kit.admin.config.ConfigExportService;
import kr.devslab.kit.admin.config.ConfigImportService;
import kr.devslab.kit.admin.config.ImportResult;
import kr.devslab.kit.core.id.MenuId;
import kr.devslab.kit.core.id.PermissionId;
import kr.devslab.kit.core.id.PublicId;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.identity.CurrentUser;
import kr.devslab.kit.identity.UserAccountView;
import kr.devslab.kit.identity.UserStatus;
import kr.devslab.kit.menu.MenuItem;
import kr.devslab.kit.menu.MenuProvider;
import kr.devslab.kit.menu.core.entity.PlatformMenuEntity;
import kr.devslab.kit.menu.core.service.MenuAdminService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The permission model stays consistent when it changes: deleting a role or a user takes its
 * grants with it, the upgrade migration cleans a database that already has leftovers, the
 * menu a user sees follows their grants straight away, and importing the same config bundle
 * twice changes nothing the second time.
 */
class AccessModelHardeningTests extends HardeningTestSupport {

    @Autowired
    GroupService groups;

    @Autowired
    GroupMembershipService groupMembers;

    @Autowired
    GroupRoleService groupRoles;

    @Autowired
    MenuAdminService menus;

    @Autowired
    MenuProvider menuProvider;

    @Autowired
    ConfigImportService importService;

    @Autowired
    ConfigExportService exportService;

    @Autowired
    DataSource dataSource;

    @Autowired
    PlatformTransactionManager transactionManager;

    // ── deleting a role or a user ────────────────────────────────────────────

    @Test
    void deletingARoleTakesItsAssignmentsAndGrantsWithIt() {
        String permission = unique("reports.read");
        Role role = roleWith(defaultTenant, permission);
        UserAccountView direct = createUser(defaultTenant, unique("direct"));
        userRoles.assign(direct.id(), role.id(), defaultTenant);
        UserAccountView viaGroup = createUser(defaultTenant, unique("via-group"));
        Group group = groups.create(defaultTenant, unique("grp"), "group", null);
        groupMembers.addMember(viaGroup.id(), group.id());
        groupRoles.assign(group.id(), role.id());
        assertThat(permissionRepository.findCodesForUserId(direct.id().value())).contains(permission);
        assertThat(permissionRepository.findCodesForUserId(viaGroup.id().value())).contains(permission);

        roles.delete(role.id());

        assertThat(permissionRepository.findCodesForUserId(direct.id().value())).doesNotContain(permission);
        assertThat(permissionRepository.findCodesForUserId(viaGroup.id().value())).doesNotContain(permission);
        UUID roleId = role.id().value();
        assertThat(count("select count(*) from platform_user_role where role_id = ?", roleId)).isZero();
        assertThat(count("select count(*) from platform_group_role where role_id = ?", roleId)).isZero();
        assertThat(count("select count(*) from platform_role_permission where role_id = ?", roleId)).isZero();
    }

    @Test
    void deletingAPermissionTakesItsGrantsWithIt() {
        String code = unique("exports.run");
        roleWith(defaultTenant, code);
        UUID permissionId = permissionRepository.findByCode(code).orElseThrow().getId();
        assertThat(count("select count(*) from platform_role_permission where permission_id = ?", permissionId))
                .isEqualTo(1);

        permissions.delete(PermissionId.of(permissionId));

        assertThat(count("select count(*) from platform_role_permission where permission_id = ?", permissionId))
                .isZero();
    }

    @Test
    void deletingAUserTakesTheirRoleAssignmentsAndGroupMembershipsWithThem() {
        UserAccountView user = createUser(defaultTenant, unique("leaver"));
        userRoles.assign(user.id(), roleWith(defaultTenant, unique("leaver.perm")).id(), defaultTenant);
        Group group = groups.create(defaultTenant, unique("grp"), "group", null);
        groupMembers.addMember(user.id(), group.id());
        UUID userId = user.id().value();

        userAccounts.delete(user.id());

        assertThat(count("select count(*) from platform_user_role where user_id = ?", userId)).isZero();
        assertThat(count("select count(*) from platform_user_group where user_id = ?", userId)).isZero();
    }

    /**
     * The upgrade path: a database at the last released schema version that already holds
     * grant rows pointing at deleted roles and permissions. The new migration must remove
     * exactly those rows, keep the valid ones, and leave the foreign keys in place.
     */
    @Test
    void theUpgradeMigrationRemovesExistingOrphansAndThenEnforcesTheForeignKeys() {
        String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        try {
            kitFlyway(schema, "11").migrate();

            UUID role = UUID.randomUUID();
            UUID permission = UUID.randomUUID();
            UUID user = UUID.randomUUID();
            UUID group = UUID.randomUUID();
            UUID goneRole = UUID.randomUUID();
            UUID gonePermission = UUID.randomUUID();
            jdbc.update("insert into " + schema + ".platform_role (id, tenant_id, code, name) values (?, 't', 'R', 'r')", role);
            jdbc.update("insert into " + schema + ".platform_permission (id, code) values (?, 'p.keep')", permission);
            jdbc.update("insert into " + schema + ".platform_group (id, tenant_id, code, name) values (?, 't', 'G', 'g')", group);
            // valid rows
            jdbc.update("insert into " + schema + ".platform_user_role (id, user_id, role_id, tenant_id) values (?, ?, ?, 't')",
                    UUID.randomUUID(), user, role);
            jdbc.update("insert into " + schema + ".platform_role_permission (id, role_id, permission_id) values (?, ?, ?)",
                    UUID.randomUUID(), role, permission);
            jdbc.update("insert into " + schema + ".platform_group_role (id, group_id, role_id) values (?, ?, ?)",
                    UUID.randomUUID(), group, role);
            // leftovers of a deleted role and a deleted permission
            jdbc.update("insert into " + schema + ".platform_user_role (id, user_id, role_id, tenant_id) values (?, ?, ?, 't')",
                    UUID.randomUUID(), user, goneRole);
            jdbc.update("insert into " + schema + ".platform_role_permission (id, role_id, permission_id) values (?, ?, ?)",
                    UUID.randomUUID(), goneRole, permission);
            jdbc.update("insert into " + schema + ".platform_role_permission (id, role_id, permission_id) values (?, ?, ?)",
                    UUID.randomUUID(), role, gonePermission);
            jdbc.update("insert into " + schema + ".platform_group_role (id, group_id, role_id) values (?, ?, ?)",
                    UUID.randomUUID(), group, goneRole);

            kitFlyway(schema, null).migrate();

            assertThat(count("select count(*) from " + schema + ".platform_user_role where role_id = ?", goneRole)).isZero();
            assertThat(count("select count(*) from " + schema + ".platform_role_permission where role_id = ?", goneRole)).isZero();
            assertThat(count("select count(*) from " + schema + ".platform_role_permission where permission_id = ?", gonePermission)).isZero();
            assertThat(count("select count(*) from " + schema + ".platform_group_role where role_id = ?", goneRole)).isZero();
            assertThat(count("select count(*) from " + schema + ".platform_user_role where role_id = ?", role)).isEqualTo(1);
            assertThat(count("select count(*) from " + schema + ".platform_role_permission where role_id = ?", role)).isEqualTo(1);
            assertThat(count("select count(*) from " + schema + ".platform_group_role where role_id = ?", role)).isEqualTo(1);

            // From here on the database refuses a grant for a role that does not exist ...
            assertThatThrownBy(() -> jdbc.update(
                    "insert into " + schema + ".platform_role_permission (id, role_id, permission_id) values (?, ?, ?)",
                    UUID.randomUUID(), UUID.randomUUID(), permission))
                    .isInstanceOf(DataIntegrityViolationException.class);
            // ... and removes a role's rows with the role, even for a delete that bypasses the services.
            jdbc.update("delete from " + schema + ".platform_role where id = ?", role);
            assertThat(count("select count(*) from " + schema + ".platform_user_role where role_id = ?", role)).isZero();
            assertThat(count("select count(*) from " + schema + ".platform_role_permission where role_id = ?", role)).isZero();
            assertThat(count("select count(*) from " + schema + ".platform_group_role where role_id = ?", role)).isZero();
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }

    private Flyway kitFlyway(String schema, String target) {
        var configuration = Flyway.configure()
                .dataSource(dataSource)
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/devslab-kit")
                .table("devslab_kit_schema_history");
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    // ── menus follow grants ──────────────────────────────────────────────────

    @Test
    void theMenuIsBuiltForTheUserPassedInNotForTheCaller() {
        // Nobody is signed in on this thread, so anything that asks "may the caller see
        // this?" answers no. The user the menu is built for does hold the permission.
        TenantId tenant = TenantId.of(unique("menus"));
        String permission = unique("billing.read");
        UserAccountView user = createUser(tenant, unique("holder"));
        userRoles.assign(user.id(), roleWith(tenant, permission).id(), tenant);
        menus.create(tenant, "billing", "Billing", "/billing", null, 1, permission, null);
        menus.create(tenant, "home", "Home", "/", null, 0, null, null);

        assertThat(menuCodes(user)).containsExactly("home", "billing");
    }

    @Test
    void theCachedMenuFollowsGrantRoleAndMenuChanges() {
        TenantId tenant = TenantId.of(unique("menus"));
        String permission = unique("audit.read");
        UserAccountView user = createUser(tenant, unique("viewer"));
        Role role = roles.create(tenant, "VIEWER", "viewer");
        permissions.create(permission, "p");
        UUID permissionId = permissionRepository.findByCode(permission).orElseThrow().getId();
        PlatformMenuEntity gated = menus.create(tenant, "audit", "Audit", "/audit", null, 1, permission, null);
        menus.create(tenant, "home", "Home", "/", null, 0, null, null);

        assertThat(menuCodes(user)).containsExactly("home");            // primes the cache

        userRoles.assign(user.id(), role.id(), tenant);                 // role without the grant yet
        rolePermissions.grant(role.id(), PermissionId.of(permissionId));
        assertThat(menuCodes(user)).containsExactly("home", "audit");

        menus.update(MenuId.of(gated.getId()), "Audit trail", null, null, null, null);
        assertThat(menuProvider.menusFor(currentUser(user)).roots())
                .extracting(MenuItem::label).containsExactly("Home", "Audit trail");

        rolePermissions.revoke(role.id(), PermissionId.of(permissionId));
        assertThat(menuCodes(user)).containsExactly("home");

        rolePermissions.grant(role.id(), PermissionId.of(permissionId));
        assertThat(menuCodes(user)).containsExactly("home", "audit");
        userRoles.revoke(user.id(), role.id());
        assertThat(menuCodes(user)).containsExactly("home");

        userRoles.assign(user.id(), role.id(), tenant);
        assertThat(menuCodes(user)).containsExactly("home", "audit");
        roles.delete(role.id());
        assertThat(menuCodes(user)).containsExactly("home");

        menus.delete(MenuId.of(gated.getId()));
        menus.create(tenant, "help", "Help", "/help", null, 2, null, null);
        assertThat(menuCodes(user)).containsExactly("home", "help");
    }

    /**
     * A config import or a bootstrap makes many grants in one transaction. The cache is
     * cleared once when that transaction commits, not once per grant, not before the commit,
     * and not at all when the transaction rolls back.
     */
    @Test
    void severalChangesInOneTransactionClearTheMenuCacheOnceAfterCommit() {
        TenantId tenant = TenantId.of(unique("menus"));
        UserAccountView user = createUser(tenant, unique("viewer"));
        Role role = roles.create(tenant, "VIEWER", "viewer");
        PermissionId first = PermissionId.of(newPermission(unique("one.read")));
        PermissionId second = PermissionId.of(newPermission(unique("two.read")));
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        int start = CountingMenuProvider.CLEARS.get();
        transaction.executeWithoutResult(status -> {
            rolePermissions.grant(role.id(), first);
            rolePermissions.grant(role.id(), second);
            userRoles.assign(user.id(), role.id(), tenant);
            assertThat(CountingMenuProvider.CLEARS.get() - start).as("before the commit").isZero();
        });
        assertThat(CountingMenuProvider.CLEARS.get() - start).as("after the commit").isEqualTo(1);

        int beforeRollback = CountingMenuProvider.CLEARS.get();
        transaction.executeWithoutResult(status -> {
            rolePermissions.revoke(role.id(), first);
            status.setRollbackOnly();
        });
        assertThat(CountingMenuProvider.CLEARS.get() - beforeRollback).as("after a rollback").isZero();

        // A change committed by an inner transaction of its own is evicted when that inner
        // transaction commits, whatever happens to the transaction around it.
        TransactionTemplate inner = new TransactionTemplate(transactionManager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        int beforeNested = CountingMenuProvider.CLEARS.get();
        transaction.executeWithoutResult(outer -> {
            userRoles.revoke(user.id(), role.id());
            inner.executeWithoutResult(status -> rolePermissions.revoke(role.id(), second));
            assertThat(CountingMenuProvider.CLEARS.get() - beforeNested).as("inner commit").isEqualTo(1);
            outer.setRollbackOnly();
        });
        assertThat(CountingMenuProvider.CLEARS.get() - beforeNested).as("outer rollback").isEqualTo(1);
    }

    private List<String> menuCodes(UserAccountView user) {
        return menuProvider.menusFor(currentUser(user)).roots().stream().map(MenuItem::code).toList();
    }

    private static CurrentUser currentUser(UserAccountView user) {
        return new CurrentUser(user.id(), PublicId.of(user.publicId().value()), user.tenantId(), user.loginId(),
                UserStatus.ACTIVE, Set.of(), false);
    }

    // ── config import ────────────────────────────────────────────────────────

    @Test
    void importMovesAMenuToItsNewParentAndASecondRunChangesNothing() {
        TenantId tenant = TenantId.of(unique("import"));
        importService.apply(bundle(tenant, List.of(
                menu("a", null, "/a", "pi-a", null),
                menu("b", null, "/b", "pi-b", null),
                menu("c", "a", "/c", "pi-c", null))), "merge", false);
        assertThat(menuEntity(tenant, "c").getParentId()).isEqualTo(menuEntity(tenant, "a").getId());

        ConfigBundle moved = bundle(tenant, List.of(
                menu("a", null, "/a", "pi-a", null),
                menu("b", null, "/b", "pi-b", null),
                menu("c", "b", "/c", "pi-c", null)));
        assertThat(importService.apply(moved, "merge", true).menus().updated()).containsExactly("c");   // dry run sees it
        assertThat(importService.apply(moved, "merge", false).menus().updated()).containsExactly("c");

        assertThat(menuEntity(tenant, "c").getParentId()).isEqualTo(menuEntity(tenant, "b").getId());
        ImportResult again = importService.apply(moved, "merge", false);
        assertThat(again.menus().created()).isEmpty();
        assertThat(again.menus().updated()).isEmpty();

        // Moving it back to the root is a change to null, which must be written too.
        ConfigBundle rooted = bundle(tenant, List.of(
                menu("a", null, "/a", "pi-a", null),
                menu("b", null, "/b", "pi-b", null),
                menu("c", null, "/c", "pi-c", null)));
        assertThat(importService.apply(rooted, "merge", false).menus().updated()).containsExactly("c");
        assertThat(menuEntity(tenant, "c").getParentId()).isNull();
        assertThat(importService.apply(rooted, "merge", false).menus().updated()).isEmpty();
    }

    @Test
    void importClearsMenuFieldsTheBundleLeavesEmptyAndASecondRunChangesNothing() {
        TenantId tenant = TenantId.of(unique("import"));
        String permission = unique("docs.read");
        permissions.create(permission, "p");
        importService.apply(bundle(tenant, List.of(menu("docs", null, "/docs", "pi-book", permission))), "merge", false);

        ConfigBundle cleared = bundle(tenant, List.of(menu("docs", null, null, null, null)));
        assertThat(importService.apply(cleared, "merge", false).menus().updated()).containsExactly("docs");

        PlatformMenuEntity stored = menuEntity(tenant, "docs");
        assertThat(stored.getPath()).isNull();
        assertThat(stored.getIcon()).isNull();
        assertThat(stored.getRequiredPermissionCode()).isNull();
        assertThat(importService.apply(cleared, "merge", false).menus().updated()).isEmpty();
    }

    @Test
    void mirrorKeepsARoleThatIsHeldOnlyThroughAGroup() {
        TenantId tenant = TenantId.of(unique("mirror"));
        String permission = unique("stock.read");
        Role viaGroupOnly = roleWith(tenant, permission);
        Role unused = roles.create(tenant, "UNUSED", "nobody holds this");
        UserAccountView member = createUser(tenant, unique("member"));
        Group group = groups.create(tenant, "warehouse", "Warehouse", null);
        groupMembers.addMember(member.id(), group.id());
        groupRoles.assign(group.id(), viaGroupOnly.id());

        // The target's own bundle minus both roles. Permissions are global and are all kept,
        // so mirror has nothing else to delete outside this tenant.
        ConfigBundle exported = exportService.export(tenant);
        List<RoleDef> withoutRoles = new ArrayList<>(exported.roles());
        withoutRoles.removeIf(def -> def.code().equals(viaGroupOnly.code()) || def.code().equals("UNUSED"));
        ConfigBundle bundle = new ConfigBundle(exported.version(), exported.tenantId(), exported.permissions(),
                withoutRoles, exported.menus());

        ImportResult result = importService.apply(bundle, "mirror", false);

        assertThat(result.roles().skipped()).containsExactly(viaGroupOnly.code());
        assertThat(result.roles().deleted()).containsExactly("UNUSED");
        assertThat(roles.findById(viaGroupOnly.id())).isPresent();
        assertThat(roles.findById(unused.id())).isEmpty();
        assertThat(permissionRepository.findCodesForUserId(member.id().value())).contains(permission);

        ImportResult again = importService.apply(bundle, "mirror", false);
        assertThat(again.roles().deleted()).isEmpty();
        assertThat(again.roles().created()).isEmpty();
        assertThat(again.roles().updated()).isEmpty();
        assertThat(again.permissions().deleted()).isEmpty();
    }

    /**
     * Import applies {@code parentCode} to existing menus, so a bundle can describe a loop.
     * A menu inside a loop has no root above it and would vanish from every user's menu
     * together with everything below it. Such a bundle is refused as a whole, in a dry run
     * too, and nothing is written.
     */
    @Test
    void importRefusesABundleWhoseMenusFormAParentCycle() {
        TenantId tenant = TenantId.of(unique("import"));
        UserAccountView user = createUser(tenant, unique("viewer"));
        importService.apply(bundle(tenant, List.of(
                menu("a", null, "/a", null, null),
                menu("b", "a", "/b", null, null),
                menu("c", "b", "/c", null, null))), "merge", false);

        ConfigBundle threeNodes = bundle(tenant, List.of(
                menu("a", "c", "/a", null, null),
                menu("b", "a", "/b", null, null),
                menu("c", "b", "/c", null, null)));
        // Only "a" is listed; the loop closes through the stored parent of "b".
        ConfigBundle twoNodes = bundle(tenant, List.of(menu("a", "b", "/a", null, null)));
        ConfigBundle itself = bundle(tenant, List.of(menu("a", "a", "/a", null, null)));

        for (ConfigBundle cyclic : List.of(threeNodes, twoNodes, itself)) {
            for (boolean dryRun : new boolean[] {true, false}) {
                assertThatThrownBy(() -> importService.apply(cyclic, "merge", dryRun))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("cycle")
                        .hasMessageContaining("a");
            }
        }

        assertThat(menuEntity(tenant, "a").getParentId()).isNull();
        assertThat(menuEntity(tenant, "b").getParentId()).isEqualTo(menuEntity(tenant, "a").getId());
        assertThat(menuEntity(tenant, "c").getParentId()).isEqualTo(menuEntity(tenant, "b").getId());
        List<MenuItem> roots = menuProvider.menusFor(currentUser(user)).roots();
        assertThat(roots).extracting(MenuItem::code).containsExactly("a");
        assertThat(roots.get(0).children()).extracting(MenuItem::code).containsExactly("b");
        assertThat(roots.get(0).children().get(0).children()).extracting(MenuItem::code).containsExactly("c");
    }

    /**
     * Refusing loops must not refuse a legitimate reshuffle: a bundle that turns a parent and
     * its child around is valid although applying it one row at a time passes through a loop.
     */
    @Test
    void importCanTurnAParentAndItsDescendantAround() {
        TenantId tenant = TenantId.of(unique("import"));
        importService.apply(bundle(tenant, List.of(
                menu("x", null, "/x", null, null),
                menu("y", "x", "/y", null, null),
                menu("z", "y", "/z", null, null))), "merge", false);

        // "z" is not listed and keeps its stored parent "y"; "x" moves under "z".
        ConfigBundle turned = bundle(tenant, List.of(
                menu("x", "z", "/x", null, null),
                menu("y", null, "/y", null, null)));
        assertThat(importService.apply(turned, "merge", false).menus().updated())
                .containsExactlyInAnyOrder("x", "y");

        assertThat(menuEntity(tenant, "y").getParentId()).isNull();
        assertThat(menuEntity(tenant, "z").getParentId()).isEqualTo(menuEntity(tenant, "y").getId());
        assertThat(menuEntity(tenant, "x").getParentId()).isEqualTo(menuEntity(tenant, "z").getId());
        assertThat(importService.apply(turned, "merge", false).menus().updated()).isEmpty();
    }

    @Test
    void aMenuCannotBeMovedUnderOneOfItsOwnDescendants() {
        TenantId tenant = TenantId.of(unique("menus"));
        PlatformMenuEntity a = menus.create(tenant, "a", "A", "/a", null, 0, null, null);
        PlatformMenuEntity b = menus.create(tenant, "b", "B", "/b", MenuId.of(a.getId()), 0, null, null);
        PlatformMenuEntity c = menus.create(tenant, "c", "C", "/c", MenuId.of(b.getId()), 0, null, null);

        assertThatThrownBy(() -> menus.replace(MenuId.of(a.getId()), "A", "/a", MenuId.of(c.getId()), 0, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("descendant");
        assertThatThrownBy(() -> menus.replace(MenuId.of(a.getId()), "A", "/a", MenuId.of(b.getId()), 0, null, null))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(menuEntity(tenant, "a").getParentId()).isNull();
        // Moving sideways or up is still allowed.
        menus.replace(MenuId.of(c.getId()), "C", "/c", MenuId.of(a.getId()), 0, null, null);
        assertThat(menuEntity(tenant, "c").getParentId()).isEqualTo(a.getId());
    }

    @Test
    void importNamesTheMenuWhoseRequiredFieldIsMissing() {
        TenantId tenant = TenantId.of(unique("import"));
        importService.apply(bundle(tenant, List.of(menu("docs", null, "/docs", null, null))), "merge", false);

        ConfigBundle noLabel = bundle(tenant, List.of(
                menu("home", null, "/", null, null),
                new MenuDef("docs", null, null, "/docs", null, null, 0)));
        assertThatThrownBy(() -> importService.apply(noLabel, "merge", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("docs")
                .hasMessageContaining("label");
        ConfigBundle noCode = bundle(tenant, List.of(new MenuDef(" ", null, "Blank", "/blank", null, null, 0)));
        assertThatThrownBy(() -> importService.apply(noCode, "merge", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("code");

        // The bundle was refused before anything was written.
        assertThat(menus.listByTenant(tenant)).extracting(PlatformMenuEntity::getCode).containsExactly("docs");
        assertThat(menuEntity(tenant, "docs").getLabel()).isEqualTo("DOCS");
    }

    /**
     * Role assignments are not limited to the role's own tenant. A role that a user or a
     * group of another tenant holds is still in use and must be skipped, not deleted: the
     * delete would cascade to those assignments without a word.
     */
    @Test
    void mirrorKeepsARoleThatIsHeldFromAnotherTenant() {
        TenantId tenant = TenantId.of(unique("mirror"));
        TenantId other = TenantId.of(unique("other"));
        Role heldByUser = roles.create(tenant, "HELD_BY_USER", "held by a user of another tenant");
        Role heldByGroup = roles.create(tenant, "HELD_BY_GROUP", "held by a group of another tenant");
        UserAccountView outsider = createUser(other, unique("outsider"));
        userRoles.assign(outsider.id(), heldByUser.id(), other);
        Group outsideGroup = groups.create(other, "outside", "Outside", null);
        groupRoles.assign(outsideGroup.id(), heldByGroup.id());

        ConfigBundle exported = exportService.export(tenant);
        ConfigBundle bundle = new ConfigBundle(exported.version(), exported.tenantId(), exported.permissions(),
                List.of(), exported.menus());

        ImportResult result = importService.apply(bundle, "mirror", false);

        assertThat(result.roles().skipped()).containsExactlyInAnyOrder("HELD_BY_USER", "HELD_BY_GROUP");
        assertThat(result.roles().deleted()).isEmpty();
        assertThat(count("select count(*) from platform_user_role where role_id = ?", heldByUser.id().value()))
                .isEqualTo(1);
        assertThat(count("select count(*) from platform_group_role where role_id = ?", heldByGroup.id().value()))
                .isEqualTo(1);
    }

    private static ConfigBundle bundle(TenantId tenant, List<MenuDef> menuDefs) {
        return new ConfigBundle(ConfigBundle.CURRENT_VERSION, tenant.value(), List.of(), List.of(), menuDefs);
    }

    private static MenuDef menu(String code, String parentCode, String path, String icon, String permission) {
        return new MenuDef(code, parentCode, code.toUpperCase(), path, icon, permission, 0);
    }

    private PlatformMenuEntity menuEntity(TenantId tenant, String code) {
        return menus.listByTenant(tenant).stream().filter(m -> m.getCode().equals(code)).findFirst().orElseThrow();
    }
}
