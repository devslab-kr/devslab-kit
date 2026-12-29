package kr.devslab.kit.autoconfigure;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.env.Environment;

/**
 * Refuses to start with a JWT signing secret that is missing, too short, or the placeholder
 * that earlier releases shipped as the default. Anyone who knows the signing secret can mint
 * a token for any user, and a default that is published in the source is known to everyone.
 *
 * <p>The example values that the kit's own tutorial and sample application have shown are
 * just as public. They are tolerated for local development, and refused when a profile named
 * {@code prod} or {@code production} (in any letter case) is active.
 */
final class JwtSecretValidator {

    static final String PROPERTY = "devslab.kit.identity.jwt.secret";

    /** HS256 needs a key of at least 256 bits. */
    static final int MIN_BYTES = 32;

    /** The default value of releases up to 0.5.0. It is public, so it is never acceptable. */
    static final String FORMER_DEFAULT = "change-me-please-this-is-not-a-real-secret-32b!";

    /**
     * Values printed in the kit's documentation and sample application. Fine on a
     * developer's machine, never in production.
     */
    static final Set<String> DOCUMENTED_EXAMPLES = Set.of(
            "dev-only-32byte-jwt-key-please-override!",
            "dev-only-change-me-32-bytes-minimum!");

    private static final Set<String> PRODUCTION_PROFILES = Set.of("prod", "production");

    private JwtSecretValidator() {
    }

    /**
     * {@link #requireUsable(String)}, and in addition refuses the documented example values
     * when a production profile is active.
     *
     * @param environment the application's environment; {@code null} skips the profile check
     */
    static String requireUsable(String secret, Environment environment) {
        String usable = requireUsable(secret);
        if (environment != null && DOCUMENTED_EXAMPLES.contains(usable.trim())) {
            String productionProfile = Arrays.stream(environment.getActiveProfiles())
                    .filter(profile -> PRODUCTION_PROFILES.contains(profile.toLowerCase(Locale.ROOT)))
                    .findFirst()
                    .orElse(null);
            if (productionProfile != null) {
                throw new IllegalStateException(PROPERTY + " is set to an example value from the devslab-kit "
                        + "documentation while the '" + productionProfile + "' profile is active. That value "
                        + "is public, so tokens signed with it can be forged by anyone. Replace it with a "
                        + "random value of at least " + MIN_BYTES + " bytes.");
            }
        }
        return usable;
    }

    static String requireUsable(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(PROPERTY + " is not set. devslab-kit has no default signing "
                    + "secret: set it to a random value of at least " + MIN_BYTES + " bytes (for example the "
                    + "output of `openssl rand -base64 48`), from an environment variable or a secret store.");
        }
        if (FORMER_DEFAULT.equals(secret.trim())) {
            throw new IllegalStateException(PROPERTY + " is set to the placeholder that older devslab-kit "
                    + "releases used as the default. That value is public, so tokens signed with it can be "
                    + "forged by anyone. Replace it with a random value of at least " + MIN_BYTES + " bytes.");
        }
        int length = secret.getBytes(StandardCharsets.UTF_8).length;
        if (length < MIN_BYTES) {
            throw new IllegalStateException(PROPERTY + " is " + length + " bytes long; HS256 needs at least "
                    + MIN_BYTES + " bytes (256 bits). Use a longer random value.");
        }
        return secret;
    }
}
