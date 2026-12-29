package kr.devslab.kit.autoconfigure;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.identity.event.LoginFailedEvent;
import kr.devslab.kit.identity.event.LoginSucceededEvent;
import kr.devslab.kit.tenant.TenantService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

/**
 * Custom Micrometer metrics for devslab-kit (planning §13).
 *
 * <p>Listens to identity events and increments per-vertical counters so
 * that any consumer that exposes Spring Boot Actuator can read them via
 * {@code /actuator/metrics/{name}}.
 *
 * <p>Counters are registered lazily on first event. The {@code tenant} tag of the failure
 * counter never carries a value taken as-is from the request: a failed sign-in is
 * unauthenticated, so the tenant id in it is whatever the caller typed, and one counter per
 * distinct value would let anyone grow the meter registry without bound. Only a tenant that
 * exists (a registered tenant, or the configured default tenant) is used as a tag value;
 * anything else is counted under {@value #UNKNOWN_TENANT}.
 */
@AutoConfiguration
@ConditionalOnClass(MeterRegistry.class)
public class MetricsAutoConfiguration {

    static final String METRIC_LOGIN_SUCCESS = "devslab.identity.login.success";
    static final String METRIC_LOGIN_FAILURE = "devslab.identity.login.failure";
    static final String UNKNOWN_TENANT = "unknown";

    private final MeterRegistry meterRegistry;
    private final ObjectProvider<TenantService> tenantService;
    private final String defaultTenantId;

    public MetricsAutoConfiguration(
            MeterRegistry meterRegistry,
            ObjectProvider<TenantService> tenantService,
            Environment environment
    ) {
        this.meterRegistry = meterRegistry;
        this.tenantService = tenantService;
        this.defaultTenantId = environment.getProperty("devslab.kit.tenant.default-tenant-id", "default");
    }

    @EventListener
    public void onLoginSucceeded(LoginSucceededEvent event) {
        // A successful sign-in belongs to a real account, so its tenant id is bounded by the
        // tenants that have users.
        Counter.builder(METRIC_LOGIN_SUCCESS)
                .tag("tenant", event.tenantId().value())
                .register(meterRegistry)
                .increment();
    }

    @EventListener
    public void onLoginFailed(LoginFailedEvent event) {
        Counter.builder(METRIC_LOGIN_FAILURE)
                .tag("tenant", boundedTenantTag(event.tenantId()))
                .tag("reason", event.reason().name())
                .register(meterRegistry)
                .increment();
    }

    private String boundedTenantTag(TenantId tenantId) {
        if (tenantId == null) {
            return UNKNOWN_TENANT;
        }
        String value = tenantId.value();
        if (value.equals(defaultTenantId)) {
            return value;
        }
        try {
            TenantService tenants = tenantService.getIfAvailable();
            if (tenants != null && tenants.findById(tenantId).isPresent()) {
                return value;
            }
        } catch (RuntimeException ex) {
            // A metric must never break a sign-in; fall through to the fixed value.
        }
        return UNKNOWN_TENANT;
    }
}
