package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kr.devslab.kit.access.Permission;
import kr.devslab.kit.access.PermissionDeniedException;
import kr.devslab.kit.access.Role;
import kr.devslab.kit.access.core.repository.JpaPlatformPermissionRepository;
import kr.devslab.kit.access.core.service.PermissionAdminService;
import kr.devslab.kit.access.core.service.RoleAdminService;
import kr.devslab.kit.access.core.service.RolePermissionService;
import kr.devslab.kit.access.core.service.UserRoleService;
import kr.devslab.kit.core.id.PermissionId;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.identity.UserAccountView;
import kr.devslab.kit.identity.core.service.PlatformUserAccountAdminService;
import kr.devslab.kit.menu.MenuProvider;
import kr.devslab.kit.menu.core.repository.JpaPlatformMenuRepository;
import kr.devslab.kit.menu.core.service.CachingMenuProvider;
import kr.devslab.kit.menu.core.service.DefaultMenuProvider;
import kr.devslab.kit.menu.core.service.MenuTreeBuilder;
import kr.devslab.kit.menu.core.service.PermissionBasedMenuFilter;
import kr.devslab.kit.tenant.TenantContextHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Shared set-up for the security regression tests: the real HTTP stack on a random port, real
 * Postgres, a clock the tests can move forward, and a few application-side controllers that
 * live outside the kit's package (the way a consumer's would).
 *
 * <p>Every subclass uses exactly this configuration, so they share one application context.
 * Each test creates its own users, roles and tenants under random names and never depends on
 * another test's data.
 */
@Import({TestcontainersConfiguration.class, HardeningTestSupport.Config.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
@TestPropertySource(properties = "devslab.kit.config-sync.enabled=true")
abstract class HardeningTestSupport {

    static final String BASE = "/admin/api/v1";
    static final String USERS = BASE + "/users?tenantId=default";
    static final String PASSWORD = "correct-horse-battery";

    /** Moves only forward; the kit's services and token service all read this clock. */
    static final MovableClock CLOCK = new MovableClock();

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformUserAccountAdminService userAccounts;

    @Autowired
    RoleAdminService roles;

    @Autowired
    PermissionAdminService permissions;

    @Autowired
    RolePermissionService rolePermissions;

    @Autowired
    UserRoleService userRoles;

    @Autowired
    JpaPlatformPermissionRepository permissionRepository;

    final HttpClient http = HttpClient.newHttpClient();
    final TenantId defaultTenant = TenantId.of("default");

    static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    UserAccountView createUser(TenantId tenant, String loginId) {
        return userAccounts.create(tenant, loginId, loginId + "@example.com", PASSWORD, "LOCAL");
    }

    /** A role in {@code tenant} holding the given permission codes (created when missing). */
    Role roleWith(TenantId tenant, String... permissionCodes) {
        Role role = roles.create(tenant, unique("ROLE").toUpperCase(), "test role");
        for (String code : permissionCodes) {
            UUID permissionId = permissionRepository.findByCode(code)
                    .orElseGet(() -> {
                        permissions.create(code, "test permission");
                        return permissionRepository.findByCode(code).orElseThrow();
                    })
                    .getId();
            rolePermissions.grant(role.id(), PermissionId.of(permissionId));
        }
        return role;
    }

    /** Creates a permission with this code and returns its id. */
    UUID newPermission(String code) {
        permissions.create(code, "test permission");
        return permissionRepository.findByCode(code).orElseThrow().getId();
    }

    HttpResponse<String> login(String tenantId, String loginId, String password) throws Exception {
        return send(HttpRequest.newBuilder()
                .uri(uri(BASE + "/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"tenantId\":\"" + tenantId + "\",\"loginId\":\""
                        + loginId + "\",\"rawPassword\":\"" + password + "\"}")));
    }

    String token(String tenantId, String loginId, String password) throws Exception {
        HttpResponse<String> response = login(tenantId, loginId, password);
        assertThat(response.statusCode()).as("login of %s: %s", loginId, response.body()).isEqualTo(200);
        return objectMapper.readTree(response.body()).get("token").asText();
    }

    HttpResponse<String> get(String path, String bearerToken) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(uri(path)).GET();
        if (bearerToken != null) {
            request.header("Authorization", "Bearer " + bearerToken);
        }
        return send(request);
    }

    HttpResponse<String> postJson(String path, String json, String bearerToken) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (bearerToken != null) {
            request.header("Authorization", "Bearer " + bearerToken);
        }
        return send(request);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    static final class MovableClock extends Clock {

        private final AtomicReference<Duration> offset = new AtomicReference<>(Duration.ZERO);

        void advance(Duration by) {
            offset.updateAndGet(current -> current.plus(by));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(offset.get());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import({AppController.class, SelfHandlingController.class, AdvisedController.class, AppAdvice.class})
    static class Config {

        @Bean
        Clock clock() {
            return CLOCK;
        }

        /**
         * The kit's own caching provider, built the way the auto-configuration builds it,
         * with one addition: it counts how often the whole cache is cleared.
         */
        @Bean
        MenuProvider menuProvider(
                JpaPlatformMenuRepository repository,
                MenuTreeBuilder menuTreeBuilder,
                PermissionBasedMenuFilter filter,
                CacheManager cacheManager
        ) {
            return new CountingMenuProvider(new DefaultMenuProvider(repository, menuTreeBuilder, filter), cacheManager);
        }
    }

    static final class CountingMenuProvider extends CachingMenuProvider {

        static final AtomicInteger CLEARS = new AtomicInteger();

        CountingMenuProvider(MenuProvider delegate, CacheManager cacheManager) {
            super(delegate, cacheManager);
        }

        @Override
        public void invalidateAll() {
            CLEARS.incrementAndGet();
            super.invalidateAll();
        }
    }

    /** An application controller: not in the kit's package, no exception handling of its own. */
    @RestController
    static class AppController {

        private final TenantContextHolder tenantContextHolder;

        AppController(TenantContextHolder tenantContextHolder) {
            this.tenantContextHolder = tenantContextHolder;
        }

        @GetMapping("/test-app/denied")
        String denied() {
            throw new PermissionDeniedException(Permission.of("orders.refund"));
        }

        @GetMapping("/test-app/tenant")
        String tenant() {
            return tenantContextHolder.current().map(context -> context.tenantId().value()).orElse("none");
        }
    }

    /** An application controller that maps the exception itself. */
    @RestController
    static class SelfHandlingController {

        @GetMapping("/test-app/denied-self-handled")
        String denied() {
            throw new PermissionDeniedException(Permission.of("orders.refund"));
        }

        @ExceptionHandler(PermissionDeniedException.class)
        ResponseEntity<String> handle(PermissionDeniedException ex) {
            return ResponseEntity.status(418).body("handled by the controller");
        }
    }

    /** An application controller covered by the application's own advice. */
    @RestController
    static class AdvisedController {

        @GetMapping("/test-app/denied-advised")
        String denied() {
            throw new PermissionDeniedException(Permission.of("orders.refund"));
        }
    }

    @RestControllerAdvice(assignableTypes = AdvisedController.class)
    static class AppAdvice {

        @ExceptionHandler(PermissionDeniedException.class)
        ResponseEntity<String> handle(PermissionDeniedException ex) {
            return ResponseEntity.status(409).body("handled by the application advice");
        }
    }
}
