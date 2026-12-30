package kr.devslab.kit.access.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.access.core.entity.PlatformGroupRoleEntity;
import kr.devslab.kit.access.core.repository.JpaPlatformGroupRoleRepository;
import kr.devslab.kit.core.id.GroupId;
import kr.devslab.kit.core.id.RoleId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class GroupRoleService {

    private final JpaPlatformGroupRoleRepository repository;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    /** Changes made through an instance built this way are not announced, so caches that depend on grants are not evicted. */
    public GroupRoleService(JpaPlatformGroupRoleRepository repository, Clock clock) {
        this(repository, clock, null);
    }

    public GroupRoleService(JpaPlatformGroupRoleRepository repository, Clock clock, ApplicationEventPublisher eventPublisher) {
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
     * @throws IllegalArgumentException if the group or the role does not exist
     */
    @Transactional
    public void assign(GroupId groupId, RoleId roleId) {
        if (repository.findByGroupIdAndRoleId(groupId.value(), roleId.value()).isPresent()) {
            return;
        }
        if (!repository.groupExists(groupId.value())) {
            throw new IllegalArgumentException("Group not found: " + groupId.value());
        }
        if (!repository.roleExists(roleId.value())) {
            throw new IllegalArgumentException("Role not found: " + roleId.value());
        }
        repository.save(new PlatformGroupRoleEntity(
                UUID.randomUUID(),
                groupId.value(),
                roleId.value(),
                Instant.now(clock)
        ));
        grantsChanged("group-role.assign");
    }

    @Transactional
    public void revoke(GroupId groupId, RoleId roleId) {
        repository.deleteByGroupIdAndRoleId(groupId.value(), roleId.value());
        grantsChanged("group-role.revoke");
    }

    /** Whether any group holds the role, including groups of a tenant other than the role's. */
    @Transactional(readOnly = true)
    public boolean isAssigned(RoleId roleId) {
        return repository.existsByRoleId(roleId.value());
    }

    @Transactional(readOnly = true)
    public List<RoleId> findRoleIdsForGroup(GroupId groupId) {
        return repository.findAllByGroupId(groupId.value()).stream()
                .map(entity -> RoleId.of(entity.getRoleId()))
                .toList();
    }
}
