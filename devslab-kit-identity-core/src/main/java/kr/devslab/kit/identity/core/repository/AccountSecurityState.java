package kr.devslab.kit.identity.core.repository;

import java.time.Instant;
import kr.devslab.kit.identity.UserStatus;

/**
 * The few account columns needed to decide whether an already-issued token may still be
 * used. Selected on its own so the per-request check never loads the password hash.
 */
public record AccountSecurityState(
        UserStatus status,
        boolean locked,
        Instant lockedUntil,
        Instant credentialsChangedAt
) {
}
