package kr.devslab.kit.access.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.access.core.entity.PlatformUserRoleEntity;
import kr.devslab.kit.access.core.repository.JpaPlatformUserRoleRepository;
import kr.devslab.kit.core.id.RoleId;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.core.id.UserId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class UserRoleService {

    private final JpaPlatformUserRoleRepository repository;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    /** Changes made through an instance built this way are not announced, so caches that depend on grants are not evicted. */
    public UserRoleService(JpaPlatformUserRoleRepository repository, Clock clock) {
        this(repository, clock, null);
    }

    public UserRoleService(JpaPlatformUserRoleRepository repository, Clock clock, ApplicationEventPublisher eventPublisher) {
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
     * @throws IllegalArgumentException if the role does not exist
     */
    @Transactional
    public void assign(UserId userId, RoleId roleId, TenantId tenantId) {
        if (repository.findByUserIdAndRoleId(userId.value(), roleId.value()).isPresent()) {
            return;
        }
        if (!repository.roleExists(roleId.value())) {
            throw new IllegalArgumentException("Role not found: " + roleId.value());
        }
        repository.save(new PlatformUserRoleEntity(
                UUID.randomUUID(),
                userId.value(),
                roleId.value(),
                tenantId.value(),
                Instant.now(clock)
        ));
        grantsChanged("user-role.assign");
    }

    @Transactional
    public void revoke(UserId userId, RoleId roleId) {
        repository.deleteByUserIdAndRoleId(userId.value(), roleId.value());
        grantsChanged("user-role.revoke");
    }

    /** Whether any user holds the role, including users of a tenant other than the role's. */
    @Transactional(readOnly = true)
    public boolean isAssigned(RoleId roleId) {
        return repository.existsByRoleId(roleId.value());
    }

    @Transactional(readOnly = true)
    public List<RoleId> findRoleIdsForUser(UserId userId) {
        return repository.findAllByUserId(userId.value()).stream()
                .map(entity -> RoleId.of(entity.getRoleId()))
                .toList();
    }
}
