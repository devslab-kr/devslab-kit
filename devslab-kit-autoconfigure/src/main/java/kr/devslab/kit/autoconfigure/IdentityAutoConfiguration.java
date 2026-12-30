package kr.devslab.kit.autoconfigure;

import java.time.Clock;
import kr.devslab.kit.identity.AuthTokenService;
import kr.devslab.kit.identity.CurrentUserProvider;
import kr.devslab.kit.identity.PasswordHasher;
import kr.devslab.kit.identity.core.repository.JpaPlatformUserAccountRepository;
import kr.devslab.kit.identity.core.service.BCryptPasswordHasher;
import kr.devslab.kit.identity.core.service.DefaultCurrentUserProvider;
import kr.devslab.kit.identity.core.service.JjwtAuthTokenService;
import kr.devslab.kit.identity.core.service.LocalLoginService;
import kr.devslab.kit.identity.core.service.PlatformUserAccountService;
import kr.devslab.kit.identity.core.service.SelfServicePasswordService;
import kr.devslab.kit.identity.core.service.TokenAccountVerifier;
import kr.devslab.kit.tenant.TenantService;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@AutoConfiguration(afterName = {
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration"
})
@ConditionalOnClass(EntityManager.class)
@ConditionalOnProperty(
        prefix = "devslab.kit.identity",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class IdentityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public PasswordHasher passwordHasher() {
        return new BCryptPasswordHasher();
    }

    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    public LocalLoginService localLoginService(
            JpaPlatformUserAccountRepository repository,
            PasswordHasher passwordHasher,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            DevslabKitProperties properties,
            ObjectProvider<TenantService> tenantService
    ) {
        DevslabKitProperties.Identity identity = properties.getIdentity();
        return new LocalLoginService(
                repository,
                passwordHasher,
                eventPublisher,
                clock,
                identity.getMaxFailedAttempts(),
                identity.getLockoutDuration(),
                // Refuses sign-in for a suspended or archived tenant. Absent only when the
                // tenant module is switched off.
                tenantService.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean
    public PlatformUserAccountService platformUserAccountService(JpaPlatformUserAccountRepository repository) {
        return new PlatformUserAccountService(repository);
    }

    @Bean
    @ConditionalOnMissingBean
    public SelfServicePasswordService selfServicePasswordService(
            JpaPlatformUserAccountRepository repository,
            PasswordHasher passwordHasher,
            Clock clock
    ) {
        return new SelfServicePasswordService(repository, passwordHasher, clock);
    }

    /** Per-request check that the account behind a verified token is still allowed to use it. */
    @Bean
    @ConditionalOnMissingBean
    public TokenAccountVerifier tokenAccountVerifier(JpaPlatformUserAccountRepository repository, Clock clock) {
        return new TokenAccountVerifier(repository, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public CurrentUserProvider currentUserProvider() {
        return new DefaultCurrentUserProvider();
    }

    @Bean
    @ConditionalOnMissingBean
    public AuthTokenService authTokenService(Clock clock, DevslabKitProperties properties, Environment environment) {
        DevslabKitProperties.Identity.Jwt jwt = properties.getIdentity().getJwt();
        String secret = JwtSecretValidator.requireUsable(jwt.getSecret(), environment);
        return new JjwtAuthTokenService(secret, jwt.getTtl(), jwt.getIssuer(), clock);
    }

    /**
     * Kept for code that builds the token service by hand. Without an {@link Environment}
     * the active profiles are unknown, so the documented example secrets are not refused
     * under a production profile; every other check still applies.
     */
    public AuthTokenService authTokenService(Clock clock, DevslabKitProperties properties) {
        return authTokenService(clock, properties, null);
    }
}
