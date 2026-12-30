package kr.devslab.kit.access.core.service;

import kr.devslab.kit.access.core.repository.JpaPlatformUserGroupRepository;
import kr.devslab.kit.access.core.repository.JpaPlatformUserRoleRepository;
import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.identity.event.UserAccountDeletedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes a deleted user's role assignments and group memberships. Identity does not depend
 * on access, so the account service announces the deletion and this listener, running
 * synchronously inside the same transaction, does the cleanup.
 */
public class UserAccessCleanupListener {

    private final JpaPlatformUserRoleRepository userRoles;
    private final JpaPlatformUserGroupRepository userGroups;
    private final ApplicationEventPublisher eventPublisher;

    public UserAccessCleanupListener(
            JpaPlatformUserRoleRepository userRoles,
            JpaPlatformUserGroupRepository userGroups,
            ApplicationEventPublisher eventPublisher
    ) {
        this.userRoles = userRoles;
        this.userGroups = userGroups;
        this.eventPublisher = eventPublisher;
    }

    @EventListener
    @Transactional
    public void onUserAccountDeleted(UserAccountDeletedEvent event) {
        userRoles.deleteAllForUser(event.userId().value());
        userGroups.deleteAllForUser(event.userId().value());
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new AccessGrantsChangedEvent("user.delete"));
        }
    }
}
