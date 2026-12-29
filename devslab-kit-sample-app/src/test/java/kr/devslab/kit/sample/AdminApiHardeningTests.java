package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;
import kr.devslab.kit.access.Group;
import kr.devslab.kit.access.Role;
import kr.devslab.kit.access.core.service.GroupService;
import kr.devslab.kit.admin.AdminApiExceptionHandler;
import kr.devslab.kit.identity.UserAccountView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ProblemDetail;

/**
 * HTTP-level authorization rules: config sync needs its own permission, and a denied
 * permission check in application code is a 403, not a 500.
 */
class AdminApiHardeningTests extends HardeningTestSupport {

    private static final String EXPORT = BASE + "/config/export?tenantId=default";
    private static final String IMPORT = BASE + "/config/import";
    private static final String EMPTY_BUNDLE =
            "{\"version\":1,\"tenantId\":\"default\",\"permissions\":[],\"roles\":[],\"menus\":[]}";

    @Test
    void configSyncRejectsCallersWithoutCredentials() throws Exception {
        assertThat(get(EXPORT, null).statusCode()).isEqualTo(401);
        assertThat(postJson(IMPORT, EMPTY_BUNDLE, null).statusCode()).isEqualTo(401);
        assertThat(get(EXPORT, "not-a-token").statusCode()).isEqualTo(401);
    }

    @Test
    void configSyncRejectsAnAuthenticatedCallerWithoutTheConfigSyncPermission() throws Exception {
        // Holds every other admin permission a curious operator might have, but not this one.
        UserAccountView user = createUser(defaultTenant, unique("operator"));
        Role role = roleWith(defaultTenant, "admin.user.read", "admin.role.write", "admin.menu.write");
        userRoles.assign(user.id(), role.id(), defaultTenant);
        String token = token("default", user.loginId(), PASSWORD);

        assertThat(get(EXPORT, token).statusCode()).isEqualTo(403);
        assertThat(postJson(IMPORT, EMPTY_BUNDLE, token).statusCode()).isEqualTo(403);
    }

    @Test
    void configSyncServesACallerHoldingTheConfigSyncPermission() throws Exception {
        // The bootstrap admin is seeded with it ...
        String admin = token("default", "admin", "admin");
        HttpResponse<String> exported = get(EXPORT, admin);
        assertThat(exported.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(exported.body()).get("tenantId").asText()).isEqualTo("default");
        assertThat(postJson(IMPORT, EMPTY_BUNDLE, admin).statusCode()).isEqualTo(200);

        // ... and so is anyone granted exactly that permission, with nothing else.
        UserAccountView user = createUser(defaultTenant, unique("promoter"));
        userRoles.assign(user.id(), roleWith(defaultTenant, "admin.config.sync").id(), defaultTenant);
        assertThat(get(EXPORT, token("default", user.loginId(), PASSWORD)).statusCode()).isEqualTo(200);
    }

    @Autowired
    GroupService groups;

    /**
     * The grant and assign endpoints take ids straight from the path. An id that names
     * nothing is the caller's mistake: 400 with a message saying what is missing, not a 500
     * from the foreign key underneath.
     */
    @Test
    void grantingOrAssigningWithAnUnknownIdIsABadRequestNotAServerError() throws Exception {
        String admin = token("default", "admin", "admin");
        Role role = roles.create(defaultTenant, unique("ROLE").toUpperCase(), "test role");
        UUID permissionId = newPermission(unique("ghost.check"));
        UserAccountView user = createUser(defaultTenant, unique("assignee"));
        Group group = groups.create(defaultTenant, unique("grp"), "group", null);
        UUID ghost = UUID.randomUUID();
        String roleUrl = BASE + "/roles/" + role.id().value();
        String groupUrl = BASE + "/groups/" + group.id().value();

        HttpResponse<String> unknownPermission = postJson(roleUrl + "/permissions/" + ghost, "", admin);
        assertThat(unknownPermission.statusCode()).isEqualTo(400);
        assertThat(unknownPermission.body()).contains("Permission not found");

        HttpResponse<String> unknownRole = postJson(BASE + "/roles/" + ghost + "/permissions/" + permissionId, "", admin);
        assertThat(unknownRole.statusCode()).isEqualTo(400);
        assertThat(unknownRole.body()).contains("Role not found");

        assertThat(postJson(BASE + "/roles/" + ghost + "/users/" + user.id().value() + "?tenantId=default", "", admin)
                .statusCode()).isEqualTo(400);
        assertThat(postJson(groupUrl + "/roles/" + ghost, "", admin).statusCode()).isEqualTo(400);
        assertThat(postJson(BASE + "/groups/" + ghost + "/roles/" + role.id().value(), "", admin).statusCode())
                .isEqualTo(400);
        assertThat(postJson(BASE + "/groups/" + ghost + "/members/" + user.id().value(), "", admin).statusCode())
                .isEqualTo(400);

        assertThat(count("select count(*) from platform_role_permission where role_id = ? or permission_id = ?",
                ghost, ghost)).isZero();
        assertThat(count("select count(*) from platform_user_role where role_id = ?", ghost)).isZero();
        assertThat(count("select count(*) from platform_group_role where role_id = ? or group_id = ?", ghost, ghost))
                .isZero();

        // The same calls with ids that exist still succeed.
        assertThat(postJson(roleUrl + "/permissions/" + permissionId, "", admin).statusCode()).isEqualTo(204);
        assertThat(postJson(roleUrl + "/users/" + user.id().value() + "?tenantId=default", "", admin).statusCode())
                .isEqualTo(204);
        assertThat(postJson(groupUrl + "/roles/" + role.id().value(), "", admin).statusCode()).isEqualTo(204);
        assertThat(postJson(groupUrl + "/members/" + user.id().value(), "", admin).statusCode()).isEqualTo(204);
    }

    /**
     * A constraint violation that gets past the services (two requests racing, a row removed
     * between the check and the write) is a conflict, and the answer does not repeat the
     * database's message.
     */
    @Test
    void aConstraintViolationIsAConflictAndDoesNotLeakTheDatabaseMessage() {
        ProblemDetail problem = new AdminApiExceptionHandler().handleDataIntegrity(new DataIntegrityViolationException(
                "could not execute statement [ERROR: insert or update on table \"platform_user_role\" violates "
                        + "foreign key constraint \"fk_platform_user_role_role\"]"));

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getDetail()).doesNotContain("platform_user_role").doesNotContain("constraint \"");
    }

    @Test
    void aDeniedPermissionCheckInAnApplicationControllerIsForbiddenNotAServerError() throws Exception {
        HttpResponse<String> response = get("/test-app/denied", null);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("orders.refund");
    }

    @Test
    void theApplicationsOwnHandlersForTheExceptionStillWin() throws Exception {
        HttpResponse<String> selfHandled = get("/test-app/denied-self-handled", null);
        assertThat(selfHandled.statusCode()).isEqualTo(418);
        assertThat(selfHandled.body()).isEqualTo("handled by the controller");

        HttpResponse<String> advised = get("/test-app/denied-advised", null);
        assertThat(advised.statusCode()).isEqualTo(409);
        assertThat(advised.body()).isEqualTo("handled by the application advice");
    }
}
