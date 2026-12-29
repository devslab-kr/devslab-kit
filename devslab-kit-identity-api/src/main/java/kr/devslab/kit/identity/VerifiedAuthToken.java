package kr.devslab.kit.identity;

import java.time.Instant;
import java.util.Objects;

/**
 * The result of verifying a token: who it was issued to and when.
 *
 * <p>{@code issuedAt} lets a caller reject tokens minted before the account's
 * credentials last changed (password change or reset). It is {@code null} when the
 * {@link AuthTokenService} implementation cannot tell when the token was issued; callers
 * that enforce credential freshness must then treat the token as older than any
 * credential change.
 */
public record VerifiedAuthToken(CurrentUser user, Instant issuedAt) {

    public VerifiedAuthToken {
        Objects.requireNonNull(user, "user");
    }
}
