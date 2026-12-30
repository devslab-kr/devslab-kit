package kr.devslab.kit.access.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.access.core.entity.PlatformUserGroupEntity;
import kr.devslab.kit.access.core.repository.JpaPlatformUserGroupRepository;
import kr.devslab.kit.core.id.GroupId;
import kr.devslab.kit.core.id.UserId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class GroupMembershipService {

    private final JpaPlatformUserGroupRepository repository;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    /** Changes made through an instance built this way are not announced, so caches that depend on grants are not evicted. */
    public GroupMembershipService(JpaPlatformUserGroupRepository repository, Clock clock) {
        this(repository, clock, null);
    }

    public GroupMembershipService(JpaPlatformUserGroupRepository repository, Clock clock, ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
    }

    private void grantsChanged(String source) {
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new AccessGrantsChangedEvent(source));
        }
    }

    /**
     * The user id is not checked: it may belong to an identity that lives outside the kit.
     *
     * @throws IllegalArgumentException if the group does not exist
     */
    @Transactional
    public void addMember(UserId userId, GroupId groupId) {
        if (repository.findByUserIdAndGroupId(userId.value(), groupId.value()).isPresent()) {
            return;
        }
        if (!repository.groupExists(groupId.value())) {
            throw new IllegalArgumentException("Group not found: " + groupId.value());
        }
        repository.save(new PlatformUserGroupEntity(
                UUID.randomUUID(),
                userId.value(),
                groupId.value(),
                Instant.now(clock)
        ));
        grantsChanged("group-member.add");
    }

    @Transactional
    public void removeMember(UserId userId, GroupId groupId) {
        repository.deleteByUserIdAndGroupId(userId.value(), groupId.value());
        grantsChanged("group-member.remove");
    }

    @Transactional(readOnly = true)
    public List<GroupId> findGroupsForUser(UserId userId) {
        return repository.findAllByUserId(userId.value()).stream()
                .map(entity -> GroupId.of(entity.getGroupId()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<UserId> findUsersInGroup(GroupId groupId) {
        return repository.findAllByGroupId(groupId.value()).stream()
                .map(entity -> UserId.of(entity.getUserId()))
                .toList();
    }
}
