package kr.devslab.kit.autoconfigure;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.devslab.kit.tenant.TenantMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "devslab.kit")
public class DevslabKitProperties {

    private final Identity identity = new Identity();
    private final Access access = new Access();
    private final Tenant tenant = new Tenant();
    private final Menu menu = new Menu();
    private final Audit audit = new Audit();
    private final Bootstrap bootstrap = new Bootstrap();
    private final OpenApi openApi = new OpenApi();
    private final ConfigSync configSync = new ConfigSync();

    public Identity getIdentity() {
        return identity;
    }

    public Bootstrap getBootstrap() {
        return bootstrap;
    }

    public Access getAccess() {
        return access;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public Menu getMenu() {
        return menu;
    }

    public Audit getAudit() {
        return audit;
    }

    public OpenApi getOpenApi() {
        return openApi;
    }

    public ConfigSync getConfigSync() {
        return configSync;
    }

    /**
     * Config sync (ADR 0003): export / import of the permission, role and menu model as a
     * bundle. Off by default.
     */
    public static class ConfigSync {

        /** Turns the {@code /admin/api/v1/config} endpoints on. */
        private boolean enabled = false;

        /**
         * Spring profiles under which config sync may be enabled. With {@code enabled=true}
         * the application starts only when one of these profiles is active; add a profile
         * here to enable config sync deliberately in that environment.
         */
        private List<String> allowedProfiles = new ArrayList<>(List.of("local", "dev"));

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public List<String> getAllowedProfiles() {
            return allowedProfiles;
        }

        public void setAllowedProfiles(List<String> allowedProfiles) {
            this.allowedProfiles = allowedProfiles;
        }
    }

    public static class Identity {

        private boolean enabled = true;
        private Mode mode = Mode.LOCAL;
        private int maxFailedAttempts = 5;
        private java.time.Duration lockoutDuration = java.time.Duration.ofMinutes(15);
        private final Jwt jwt = new Jwt();

        public Jwt getJwt() {
            return jwt;
        }

        public static class Jwt {
            /**
             * HS256 signing secret, at least 32 bytes of UTF-8. Required: there is no
             * default, and the application refuses to start without one.
             */
            private String secret;
            private java.time.Duration ttl = java.time.Duration.ofHours(8);
            private String issuer = "devslab-kit";

            public String getSecret() { return secret; }
            public void setSecret(String secret) { this.secret = secret; }
            public java.time.Duration getTtl() { return ttl; }
            public void setTtl(java.time.Duration ttl) { this.ttl = ttl; }
            public String getIssuer() { return issuer; }
            public void setIssuer(String issuer) { this.issuer = issuer; }
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Mode getMode() {
            return mode;
        }

        public void setMode(Mode mode) {
            this.mode = mode;
        }

        public int getMaxFailedAttempts() {
            return maxFailedAttempts;
        }

        public void setMaxFailedAttempts(int maxFailedAttempts) {
            this.maxFailedAttempts = maxFailedAttempts;
        }

        public java.time.Duration getLockoutDuration() {
            return lockoutDuration;
        }

        public void setLockoutDuration(java.time.Duration lockoutDuration) {
            this.lockoutDuration = lockoutDuration;
        }

        public enum Mode {
            LOCAL,
            EXTERNAL_JWT,
            HYBRID,
            CUSTOM
        }
    }

    public static class Access {

        private boolean enabled = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class Tenant {

        private boolean enabled = true;
        private TenantMode mode = TenantMode.SINGLE;
        private String defaultTenantId = "default";
        private Resolver resolver = Resolver.FIXED;
        private String headerName = "X-Tenant-Id";
        private int subdomainIndex = 0;

        public String getHeaderName() {
            return headerName;
        }

        public void setHeaderName(String headerName) {
            this.headerName = headerName;
        }

        public int getSubdomainIndex() {
            return subdomainIndex;
        }

        public void setSubdomainIndex(int subdomainIndex) {
            this.subdomainIndex = subdomainIndex;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public TenantMode getMode() {
            return mode;
        }

        public void setMode(TenantMode mode) {
            this.mode = mode;
        }

        public String getDefaultTenantId() {
            return defaultTenantId;
        }

        public void setDefaultTenantId(String defaultTenantId) {
            this.defaultTenantId = defaultTenantId;
        }

        public Resolver getResolver() {
            return resolver;
        }

        public void setResolver(Resolver resolver) {
            this.resolver = resolver;
        }

        public enum Resolver {
            FIXED,
            HEADER,
            JWT,
            SUBDOMAIN,
            CUSTOM
        }
    }

    public static class Menu {

        private boolean enabled = true;

        // The menu cache no longer has its own TTL knob: the per-user menu tree
        // now rides the shared CacheManager (ADR 0002 §5), so its lifetime is
        // governed by devslab.kit.cache.ttl (Redis) / the cache backend. The
        // former devslab.kit.menu.cache-ttl property was removed in that change.

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class Audit {

        private boolean enabled = true;

        /**
         * Bounded capacity of the per-publisher work queue that
         * {@link kr.devslab.kit.audit.core.service.DefaultAuditEventPublisher}
         * uses to write events without blocking the request thread. When the
         * queue is saturated the publisher falls back to running the write
         * inline on the caller (CallerRunsPolicy) so events are never lost,
         * trading a slow request for a dropped audit row.
         */
        private int asyncQueueCapacity = 1024;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getAsyncQueueCapacity() {
            return asyncQueueCapacity;
        }

        public void setAsyncQueueCapacity(int asyncQueueCapacity) {
            this.asyncQueueCapacity = asyncQueueCapacity;
        }
    }

    /**
     * First-admin bootstrap (ADR 0001). Disabled by default so a no-config
     * production deploy provisions nothing. When enabled, an idempotent runner
     * creates a tenant, an admin role with the full {@code admin.*} permission
     * set, and a single admin user on first boot — just enough to log in to the
     * dashboard and take over.
     *
     * <p>Drive it per environment from profile-specific config (e.g.
     * {@code application-local.yml} sets {@code admin-password: admin} with
     * {@code must-change-password: false}; staging/prod inject a secret and
     * leave the forced rotation on). Never commit a fixed password to the
     * shared {@code application.yml}.
     */
    public static class Bootstrap {

        /** Master switch. Default OFF — bootstrap runs only when explicitly enabled. */
        private boolean enabled = false;

        /** Tenant the first admin belongs to; created if absent. */
        private String tenantId = "default";

        private String adminLoginId = "admin";

        /**
         * Admin password. Leave blank to generate a strong random one and log
         * it exactly once on first boot (GitLab / Jenkins style). A fixed value
         * only ever exists because an operator wrote it here.
         */
        private String adminPassword;

        private String adminEmail = "admin@example.com";

        /** Code of the role granted to the bootstrap admin; created if absent. */
        private String roleCode = "PLATFORM_ADMIN";

        /** Display name used when the role has to be created. */
        private String roleName = "Platform Admin";

        /**
         * When true (default), the bootstrap admin must rotate its password on
         * first login. Local-dev typically sets this to {@code false} to skip
         * the extra round-trip.
         */
        private boolean mustChangePassword = true;

        /**
         * Backstop, not the primary control: if the active profiles include
         * {@code prod}/{@code production} and an explicitly-configured password
         * is a well-known weak value ({@code admin}, {@code password}, …), fail
         * startup. The primary control is that no fixed default exists at all.
         */
        private boolean failOnDefaultPasswordInProd = true;

        /** Optional starter RBAC (permissions + roles) seeded on boot — see {@link Seed}. */
        private final Seed seed = new Seed();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getAdminLoginId() {
            return adminLoginId;
        }

        public void setAdminLoginId(String adminLoginId) {
            this.adminLoginId = adminLoginId;
        }

        public String getAdminPassword() {
            return adminPassword;
        }

        public void setAdminPassword(String adminPassword) {
            this.adminPassword = adminPassword;
        }

        public String getAdminEmail() {
            return adminEmail;
        }

        public void setAdminEmail(String adminEmail) {
            this.adminEmail = adminEmail;
        }

        public String getRoleCode() {
            return roleCode;
        }

        public void setRoleCode(String roleCode) {
            this.roleCode = roleCode;
        }

        public String getRoleName() {
            return roleName;
        }

        public void setRoleName(String roleName) {
            this.roleName = roleName;
        }

        public boolean isMustChangePassword() {
            return mustChangePassword;
        }

        public void setMustChangePassword(boolean mustChangePassword) {
            this.mustChangePassword = mustChangePassword;
        }

        public boolean isFailOnDefaultPasswordInProd() {
            return failOnDefaultPasswordInProd;
        }

        public void setFailOnDefaultPasswordInProd(boolean failOnDefaultPasswordInProd) {
            this.failOnDefaultPasswordInProd = failOnDefaultPasswordInProd;
        }

        public Seed getSeed() {
            return seed;
        }

        /**
         * Optional starter RBAC, seeded idempotently on boot alongside the admin:
         * declare your domain permissions and the roles that group them, and the kit
         * creates whatever is missing and grants it. Re-applied every boot and
         * <strong>additive only</strong> — it never revokes or deletes, so adding a
         * permission/role here and redeploying picks it up, while destructive
         * reconciliation stays the job of dev-only config-sync mirror.
         *
         * <pre>
         * devslab:
         *   kit:
         *     bootstrap:
         *       enabled: true
         *       seed:
         *         permissions: [tasks.read, tasks.write, tasks.update, tasks.delete]
         *         roles:
         *           viewer: [tasks.read]
         *           editor: [tasks.read, tasks.write, tasks.update]
         *           owner:  [tasks.read, tasks.write, tasks.update, tasks.delete]
         * </pre>
         *
         * <p>Permissions are global; roles are created in {@link #getTenantId()}. A
         * permission code referenced by a role but absent from {@code permissions} is
         * created automatically, so the explicit {@code permissions} list is only
         * needed for codes you want to exist without granting them anywhere yet.
         */
        public static class Seed {

            /** Permission codes to ensure exist (created if absent). */
            private List<String> permissions = new ArrayList<>();

            /** Role code &rarr; the permission codes that role should grant. */
            private Map<String, List<String>> roles = new LinkedHashMap<>();

            public List<String> getPermissions() {
                return permissions;
            }

            public void setPermissions(List<String> permissions) {
                this.permissions = permissions;
            }

            public Map<String, List<String>> getRoles() {
                return roles;
            }

            public void setRoles(Map<String, List<String>> roles) {
                this.roles = roles;
            }
        }
    }

    /**
     * Swagger UI / OpenAPI exposure. Only takes effect when springdoc-openapi is on
     * the consumer's classpath (the kit declares it {@code compileOnly}); a consumer
     * opts in by adding {@code springdoc-openapi-starter-webmvc-ui}. When present and
     * {@code enabled} (the default), the kit publishes a grouped OpenAPI spec and the
     * Swagger UI. Set {@code devslab.kit.openapi.enabled=false} to turn it off without
     * removing the dependency — e.g. in production, where the API docs are usually not
     * exposed.
     */
    public static class OpenApi {

        /** Master switch for the kit's OpenAPI/Swagger UI wiring. Default ON. */
        private boolean enabled = true;

        /** {@code GroupedOpenApi} group name for the admin API. */
        private String adminGroup = "admin";

        /** Title shown in the generated OpenAPI document / Swagger UI header. */
        private String title = "devslab-kit Admin API";

        /** Version string shown in the OpenAPI document. */
        private String version = "v1";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getAdminGroup() {
            return adminGroup;
        }

        public void setAdminGroup(String adminGroup) {
            this.adminGroup = adminGroup;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }
    }
}
