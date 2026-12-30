package kr.devslab.kit.identity.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import kr.devslab.kit.core.id.UserId;
import kr.devslab.kit.identity.UserStatus;
import kr.devslab.kit.identity.core.repository.AccountSecurityState;
import kr.devslab.kit.identity.core.repository.JpaPlatformUserAccountRepository;

/**
 * Decides whether a token that verified cryptographically may still be used, by looking at
 * the account as it is <em>now</em>. A signed token only proves what was true when it was
 * issued; without this check it would keep working after the account was deleted, locked,
 * disabled or had its password changed, until it expired.
 *
 * <p>A token is rejected when
 * <ul>
 *   <li>the account no longer exists;</li>
 *   <li>the account is not {@link UserStatus#ACTIVE};</li>
 *   <li>an administrator has locked the account (a lock with no {@code lockedUntil});</li>
 *   <li>the password was changed or reset after the token was issued, or the issue time is
 *       unknown and the password has ever been changed.</li>
 * </ul>
 *
 * <p>A lock that failed sign-ins set (a lock <em>with</em> a {@code lockedUntil}) does not
 * reject tokens. Anyone who knows a login id can cause that lock with a handful of wrong
 * passwords; if it also ended sessions, an unauthenticated caller could sign any user out
 * at will and keep them out by repeating it. It refuses new sign-ins for its duration and
 * nothing more. The holder of an open session has already proved knowledge of the password.
 *
 * <p>Cost: one primary-key query selecting four columns per call. The result is deliberately
 * not cached, because a cache would bring back the delay this check exists to remove.
 */
public class TokenAccountVerifier {

    private final JpaPlatformUserAccountRepository repository;
    private final Clock clock;

    public TokenAccountVerifier(JpaPlatformUserAccountRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * @param userId        the token's subject
     * @param tokenIssuedAt the token's issued-at, or {@code null} when unknown
     * @return {@code true} only when the account still exists, is active, is not locked by
     *         an administrator and has not had its credentials changed since the token was
     *         issued
     */
    public boolean isUsable(UserId userId, Instant tokenIssuedAt) {
        if (userId == null) {
            return false;
        }
        Optional<AccountSecurityState> maybeState = repository.findSecurityStateById(userId.value());
        if (maybeState.isEmpty()) {
            return false;
        }
        AccountSecurityState state = maybeState.get();
        if (state.status() != UserStatus.ACTIVE) {
            return false;
        }
        // Only a lock without an end time ends sessions; see the class comment.
        if (state.locked() && state.lockedUntil() == null) {
            return false;
        }
        Instant changedAt = state.credentialsChangedAt();
        if (changedAt != null) {
            return tokenIssuedAt != null && !tokenIssuedAt.isBefore(changedAt);
        }
        return true;
    }
}
