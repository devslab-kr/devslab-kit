package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Set;
import java.util.UUID;
import kr.devslab.kit.core.id.PublicId;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.core.id.UserId;
import kr.devslab.kit.identity.AuthTokenService;
import kr.devslab.kit.identity.CurrentUser;
import kr.devslab.kit.identity.UserStatus;
import kr.devslab.kit.identity.core.service.PlatformUserAccountAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Proves the admin REST API enforces {@code admin.*} permissions out of the box — the
 * documented promise ("guarded by Spring Security and the kit's permissions") actually holds
 * for a consumer that only added the starter.
 *
 * <ul>
 *   <li><b>allow</b> — the bootstrap admin (seeded with every {@code admin.*} permission on
 *       {@code PLATFORM_ADMIN}) logs in and a protected read endpoint returns 200;</li>
 *   <li><b>deny</b> — an authenticated caller holding <em>no</em> grants gets 403 on the same
 *       endpoint (so authentication alone is not enough — the permission is enforced);</li>
 *   <li><b>unknown account</b> — a correctly signed token whose account does not exist is
 *       not authenticated at all (401).</li>
 * </ul>
 *
 * The unauthenticated case (401/403 with no token) is covered by
 * {@link BootstrapStatusEndpointTests#otherAdminEndpointsStillRequireAuth()}.
 *
 * <p>Driven with the JDK {@link HttpClient} against the real HTTP stack (no MockMvc), matching
 * {@link BootstrapStatusEndpointTests}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminRbacEnforcementTests {

    private static final String USERS = "/admin/api/v1/users?tenantId=default";
    private static final String LOGIN = "/admin/api/v1/auth/login";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthTokenService tokenService;

    @Autowired
    private PlatformUserAccountAdminService userAccounts;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void seededAdminHoldsEveryPermissionAndCanReadUsers() throws Exception {
        String adminToken = login("admin", "admin");

        HttpResponse<String> response = getWithToken(USERS, adminToken);

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void authenticatedCallerWithoutThePermissionIsForbidden() throws Exception {
        // A real account that holds no role/group grants: it authenticates, the per-request
        // permission resolution finds nothing, and the hasAuthority("admin.user.read") rule
        // denies.
        String loginId = "no-grants-" + UUID.randomUUID();
        userAccounts.create(TenantId.of("default"), loginId, null, "a-long-enough-password", "LOCAL");
        String token = login(loginId, "a-long-enough-password");

        HttpResponse<String> response = getWithToken(USERS, token);

        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    void aCorrectlySignedTokenForAnAccountThatDoesNotExistIsNotAuthenticated() throws Exception {
        // Correctly signed by the app's own AuthTokenService, but there is no such account:
        // a signature alone is not enough, so this is 401 (sign in again), not 403.
        CurrentUser ghost = new CurrentUser(
                UserId.of(UUID.randomUUID()),
                PublicId.of("pub-nobody"),
                TenantId.of("default"),
                "nobody",
                UserStatus.ACTIVE,
                Set.of(),
                false);
        String token = tokenService.issue(ghost).value();

        HttpResponse<String> response = getWithToken(USERS, token);

        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void exposesAUsersRolesAndGroups() throws Exception {
        String adminToken = login("admin", "admin");

        // Resolve the seeded admin user's id from the user list.
        HttpResponse<String> users = getWithToken(USERS, adminToken);
        assertThat(users.statusCode()).isEqualTo(200);
        String adminId = null;
        for (var node : objectMapper.readTree(users.body())) {
            if ("admin".equals(node.get("loginId").asText())) {
                adminId = node.get("id").get("value").asText();
                break;
            }
        }
        assertThat(adminId).isNotNull();

        // New endpoints: a user's roles and groups, returned as a stable [{value}] array.
        HttpResponse<String> roles = getWithToken("/admin/api/v1/users/" + adminId + "/roles", adminToken);
        assertThat(roles.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(roles.body()).isArray()).isTrue();

        HttpResponse<String> groups = getWithToken("/admin/api/v1/users/" + adminId + "/groups", adminToken);
        assertThat(groups.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(groups.body()).isArray()).isTrue();
    }

    private String login(String loginId, String password) throws Exception {
        HttpResponse<String> response = post(LOGIN, loginBody(loginId, password));
        assertThat(response.statusCode()).isEqualTo(200);
        return objectMapper.readTree(response.body()).get("token").asText();
    }

    private static String loginBody(String loginId, String password) {
        return "{\"tenantId\":\"default\",\"loginId\":\"" + loginId + "\",\"rawPassword\":\"" + password + "\"}";
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getWithToken(String path, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
