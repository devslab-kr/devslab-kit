package kr.devslab.kit.autoconfigure;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

/**
 * Fail-fast guard for config sync (ADR 0003 section 5). Config sync is a dev/staging
 * convenience and must never be reachable in production: production config is promoted via
 * the git-committed bundle applied on deploy, not an ad-hoc push.
 *
 * <p>The guard is an <strong>allowlist</strong>, as the ADR specifies: with
 * {@code devslab.kit.config-sync.enabled=true} the application starts only when at least one
 * active Spring profile is listed in {@code devslab.kit.config-sync.allowed-profiles}
 * (default {@code local}, {@code dev}). It does not try to recognise production by name; an
 * environment that runs none of the allowed profiles (no profile at all included) cannot
 * turn the feature on.
 *
 * <p>Two further rules keep a mixed profile set from slipping through: a profile named
 * {@code prod} or {@code production}, in any letter case ({@code Prod}, {@code PRODUCTION}),
 * blocks the feature even next to an allowed profile, unless that very name, spelled the
 * same way, has been put on the allowlist.
 *
 * <p>To enable config sync deliberately somewhere else (a staging environment, say), add
 * that environment's profile to the allowlist in its own configuration:
 * {@code devslab.kit.config-sync.allowed-profiles=local,dev,staging}.
 *
 * <p>When the check fails the application <strong>refuses to start</strong> with a message
 * that names the profiles, rather than silently disabling the feature, which would hide the
 * misconfiguration.
 *
 * <p>This guard is only instantiated when config sync is enabled (it is a bean of
 * {@link ConfigSyncAutoConfiguration}, which is itself gated on the enabled property), so
 * its presence already means enabled=true; it only has to inspect the active profiles.
 */
public class ConfigSyncProductionGuard implements InitializingBean {

    static final String ALLOWED_PROFILES_PROPERTY = "devslab.kit.config-sync.allowed-profiles";
    static final List<String> DEFAULT_ALLOWED_PROFILES = List.of("local", "dev");
    private static final Set<String> PRODUCTION_PROFILES = Set.of("prod", "production");

    private final Environment environment;

    public ConfigSyncProductionGuard(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        Set<String> allowed = new LinkedHashSet<>(Binder.get(environment)
                .bind(ALLOWED_PROFILES_PROPERTY, Bindable.listOf(String.class))
                .orElse(DEFAULT_ALLOWED_PROFILES));
        allowed.removeIf(profile -> profile == null || profile.isBlank());
        List<String> active = Arrays.asList(environment.getActiveProfiles());

        String productionProfile = active.stream()
                .filter(profile -> PRODUCTION_PROFILES.contains(profile.toLowerCase(Locale.ROOT)))
                .filter(profile -> !allowed.contains(profile))
                .findFirst()
                .orElse(null);
        if (productionProfile != null) {
            throw new IllegalStateException(
                    "devslab.kit.config-sync.enabled=true while the '" + productionProfile
                            + "' profile is active. Config sync is a dev/staging-only tool and must not run in "
                            + "production. Remove the property from the production configuration (promote config to "
                            + "production via the git-committed bundle on deploy instead).");
        }
        if (active.stream().noneMatch(allowed::contains)) {
            throw new IllegalStateException(
                    "devslab.kit.config-sync.enabled=true, but none of the active profiles " + active
                            + " is allowed to use config sync. Allowed profiles (" + ALLOWED_PROFILES_PROPERTY + "): "
                            + allowed + ". Config sync starts only under an explicitly allowed profile: run with one "
                            + "of them, add this environment's profile to " + ALLOWED_PROFILES_PROPERTY
                            + " if enabling it here is intended, or remove devslab.kit.config-sync.enabled.");
        }
    }
}
