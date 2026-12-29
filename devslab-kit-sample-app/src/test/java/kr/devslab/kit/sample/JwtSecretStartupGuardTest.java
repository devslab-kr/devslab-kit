package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import kr.devslab.kit.autoconfigure.DevslabKitProperties;
import kr.devslab.kit.autoconfigure.IdentityAutoConfiguration;
import kr.devslab.kit.identity.AuthTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * The token signing secret has no default. Building the token service (which happens while
 * the application starts) must fail with a message naming the property when the secret is
 * missing, too short, or the placeholder that older releases shipped as the default.
 */
class JwtSecretStartupGuardTest {

    private static final String PROPERTY = "devslab.kit.identity.jwt.secret";
    private static final String FORMER_DEFAULT = "change-me-please-this-is-not-a-real-secret-32b!";

    @Test
    void thereIsNoBuiltInSecret() {
        assertThat(new DevslabKitProperties().getIdentity().getJwt().getSecret()).isNull();
    }

    @Test
    void startupFailsWhenTheSecretIsNotSet() {
        assertThatThrownBy(() -> tokenService(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PROPERTY)
                .hasMessageContaining("not set");
        assertThatThrownBy(() -> tokenService("   "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PROPERTY);
    }

    @Test
    void startupFailsWhenTheSecretIsShorterThan32Bytes() {
        assertThatThrownBy(() -> tokenService("only-31-bytes-long-not-enough!!"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PROPERTY)
                .hasMessageContaining("31 bytes");
    }

    @Test
    void startupFailsWhenTheSecretIsThePublishedPlaceholder() {
        assertThatThrownBy(() -> tokenService(FORMER_DEFAULT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PROPERTY)
                .hasMessageContaining("placeholder");
    }

    @Test
    void aRandomSecretOf32BytesOrMoreIsAccepted() {
        assertThat(tokenService("0123456789abcdef0123456789abcdef")).isNotNull();
    }

    /**
     * The secrets shown in the tutorial and shipped as the sample application's fallback are
     * as public as the old default. They are tolerated on a developer's machine and refused
     * as soon as a production profile is active.
     */
    @Test
    void startupFailsWhenADocumentedExampleSecretIsUsedUnderAProductionProfile() {
        for (String example : new String[] {
                "dev-only-32byte-jwt-key-please-override!", "dev-only-change-me-32-bytes-minimum!"}) {
            for (String profile : new String[] {"prod", "production", "Prod"}) {
                assertThatThrownBy(() -> tokenService(example, "dev", profile))
                        .as("%s under %s", example, profile)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(PROPERTY)
                        .hasMessageContaining(profile);
            }
            assertThat(tokenService(example, "local")).isNotNull();
            assertThat(tokenService(example)).isNotNull();
        }
        assertThat(tokenService("0123456789abcdef0123456789abcdef", "prod")).isNotNull();
    }

    private static AuthTokenService tokenService(String secret, String... activeProfiles) {
        DevslabKitProperties properties = new DevslabKitProperties();
        if (secret != null) {
            properties.getIdentity().getJwt().setSecret(secret);
        }
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(activeProfiles);
        return new IdentityAutoConfiguration().authTokenService(Clock.systemUTC(), properties, environment);
    }
}
