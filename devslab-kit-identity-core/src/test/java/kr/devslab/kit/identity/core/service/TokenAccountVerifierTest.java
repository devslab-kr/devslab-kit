package kr.devslab.kit.identity.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.core.id.UserId;
import kr.devslab.kit.identity.UserStatus;
import kr.devslab.kit.identity.core.repository.AccountSecurityState;
import kr.devslab.kit.identity.core.repository.JpaPlatformUserAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TokenAccountVerifierTest {

    private static final Instant NOW = Instant.parse("2026-05-31T12:00:00Z");

    private final UUID userId = UUID.randomUUID();

    @Mock
    private JpaPlatformUserAccountRepository repository;

    private boolean usable(AccountSecurityState state, Instant tokenIssuedAt) {
        when(repository.findSecurityStateById(userId)).thenReturn(Optional.ofNullable(state));
        return new TokenAccountVerifier(repository, Clock.fixed(NOW, ZoneOffset.UTC))
                .isUsable(UserId.of(userId), tokenIssuedAt);
    }

    private static AccountSecurityState active(boolean locked, Instant lockedUntil, Instant credentialsChangedAt) {
        return new AccountSecurityState(UserStatus.ACTIVE, locked, lockedUntil, credentialsChangedAt);
    }

    @Test
    void aTokenOfAnAccountThatIsGoneOrNotActiveIsNotUsable() {
        Instant issuedAt = NOW.minusSeconds(60);

        assertThat(usable(null, issuedAt)).isFalse();
        assertThat(usable(new AccountSecurityState(UserStatus.DISABLED, false, null, null), issuedAt)).isFalse();
        assertThat(usable(active(false, null, null), issuedAt)).isTrue();
    }

    /**
     * Only a lock without an end time (set by an administrator) ends open sessions. A lock
     * with an end time comes from failed sign-ins, which anyone can cause for a login id
     * they know, so it blocks new sign-ins and nothing else.
     */
    @Test
    void anAdministratorLockEndsSessionsAndALockFromFailedSignInsDoesNot() {
        Instant issuedAt = NOW.minusSeconds(60);

        assertThat(usable(active(true, null, null), issuedAt)).as("administrator lock").isFalse();
        assertThat(usable(active(true, NOW.plusSeconds(600), null), issuedAt)).as("lockout in force").isTrue();
        assertThat(usable(active(true, NOW.minusSeconds(1), null), issuedAt)).as("lockout expired").isTrue();
    }

    /**
     * Pins the documented limit: the change time and the token's issue time are whole
     * seconds, and a token issued in the same second as the change may be the one the change
     * itself returned, so it stays usable. Tokens from any earlier second are rejected.
     */
    @Test
    void aTokenIssuedInTheSameSecondAsAPasswordChangeStaysUsableAndAnEarlierOneDoesNot() {
        Instant changedAt = Instant.parse("2026-05-31T11:00:00Z");

        assertThat(usable(active(false, null, changedAt), changedAt)).as("same second").isTrue();
        assertThat(usable(active(false, null, changedAt), changedAt.plusSeconds(1))).as("later").isTrue();
        assertThat(usable(active(false, null, changedAt), changedAt.minusSeconds(1))).as("earlier").isFalse();
        assertThat(usable(active(false, null, changedAt), null)).as("issue time unknown").isFalse();
        assertThat(usable(active(false, null, null), null)).as("never changed").isTrue();
    }
}
