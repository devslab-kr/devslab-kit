package kr.devslab.kit.access.event;

/**
 * Published whenever something that decides a user's effective permissions changes: a role
 * or permission is deleted, a permission is granted to or revoked from a role, a role is
 * assigned to or removed from a user or a group, or group membership changes.
 *
 * <p>Anything derived from effective permissions (the per-user menu cache, for one) listens
 * for it and drops what it holds.
 *
 * @param source a short label naming what changed, for logs
 */
public record AccessGrantsChangedEvent(String source) {
}
