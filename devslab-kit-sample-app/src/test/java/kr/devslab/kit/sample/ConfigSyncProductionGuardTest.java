package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import kr.devslab.kit.autoconfigure.ConfigSyncProductionGuard;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * ADR 0003 section 5: config sync starts only under an explicitly allowed profile, and fails
 * fast (rather than silently disabling itself) everywhere else. Pure unit test of the guard;
 * no Spring context needed.
 */
class ConfigSyncProductionGuardTest {

    private static final String ALLOWED = "devslab.kit.config-sync.allowed-profiles";

    @Test
    void failsFastWhenEnabledUnderProductionProfile() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        assertThatThrownBy(new ConfigSyncProductionGuard(env)::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("config-sync")
                .hasMessageContaining("prod");
    }

    @Test
    void allowsTheDefaultDevelopmentProfiles() {
        for (String profile : new String[] {"local", "dev"}) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles(profile);

            assertThatNoException()
                    .as("profile %s", profile)
                    .isThrownBy(new ConfigSyncProductionGuard(env)::afterPropertiesSet);
        }
    }

    /**
     * Used to be {@code allowsWhenNoActiveProfile}: with the old blocklist, an environment
     * that set no profile at all (many production deployments) could switch config sync on.
     */
    @Test
    void failsFastWhenNoProfileIsActive() {
        assertThatThrownBy(new ConfigSyncProductionGuard(new MockEnvironment())::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(ALLOWED);
    }

    @Test
    void failsFastUnderAProfileThatIsNotOnTheAllowlist() {
        for (String profile : new String[] {"staging", "live", "prd", "default"}) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles(profile);

            assertThatThrownBy(new ConfigSyncProductionGuard(env)::afterPropertiesSet)
                    .as("profile %s", profile)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(profile);
        }
    }

    @Test
    void aProductionProfileBlocksEvenNextToAnAllowedOne() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev", "production");

        assertThatThrownBy(new ConfigSyncProductionGuard(env)::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("production");
    }

    /** Spring profile names are case-sensitive, but nobody means something else by "Prod". */
    @Test
    void aProductionProfileBlocksWhateverItsCase() {
        for (String profile : new String[] {"Prod", "PROD", "Production", "PRODUCTION"}) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("dev", profile);

            assertThatThrownBy(new ConfigSyncProductionGuard(env)::afterPropertiesSet)
                    .as("profile %s", profile)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(profile);
        }
    }

    @Test
    void anotherEnvironmentCanBeAllowedDeliberately() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("staging");
        env.setProperty(ALLOWED, "local,dev,staging");

        assertThatNoException()
                .isThrownBy(new ConfigSyncProductionGuard(env)::afterPropertiesSet);
    }

    @Test
    void replacingTheAllowlistRemovesTheDefaults() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        env.setProperty(ALLOWED + "[0]", "staging");

        assertThatThrownBy(new ConfigSyncProductionGuard(env)::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dev");
    }
}
