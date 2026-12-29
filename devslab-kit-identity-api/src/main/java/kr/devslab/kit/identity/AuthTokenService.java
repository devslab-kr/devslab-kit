package kr.devslab.kit.identity;

import java.util.Optional;

public interface AuthTokenService {

    AuthToken issue(CurrentUser user);

    Optional<CurrentUser> parse(String token);

    /**
     * Verify a token and return its subject together with its issued-at time.
     *
     * <p>The default delegates to {@link #parse(String)} and reports an unknown issued-at
     * ({@code null}). Implementations should override it: the kit rejects a token whose
     * issued-at is unknown once the account has had a password change or reset, because it
     * cannot prove the token is newer than that change.
     */
    default Optional<VerifiedAuthToken> verify(String token) {
        return parse(token).map(user -> new VerifiedAuthToken(user, null));
    }
}
