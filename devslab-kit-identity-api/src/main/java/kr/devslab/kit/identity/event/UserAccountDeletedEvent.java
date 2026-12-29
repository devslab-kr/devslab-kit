package kr.devslab.kit.identity.event;

import java.time.Instant;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.core.id.UserId;

/**
 * Published, inside the deleting transaction and before the account row is removed, when a
 * user account is deleted. Listeners use it to remove rows that belong to the user (role
 * assignments, group memberships) and to drop per-user caches.
 */
public record UserAccountDeletedEvent(
        UserId userId,
        TenantId tenantId,
        String loginId,
        Instant occurredAt
) {
}
