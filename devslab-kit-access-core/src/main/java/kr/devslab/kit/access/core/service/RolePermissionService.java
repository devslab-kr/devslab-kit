package kr.devslab.kit.access.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.access.core.entity.PlatformRolePermissionEntity;
import kr.devslab.kit.access.core.repository.JpaPlatformRolePermissionRepository;
import kr.devslab.kit.core.id.PermissionId;
import kr.devslab.kit.core.id.RoleId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class RolePermissionService {

    private final JpaPlatformRolePermissionRepository repository;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    /** Changes made through an instance built this way are not announced, so caches that depend on grants are not evicted. */
    public RolePermissionService(JpaPlatformRolePermissionRepository repository, Clock clock) {
        this(repository, clock, null);
    }

    public RolePermissionService(JpaPlatformRolePermissionRepository repository, Clock clock, ApplicationEventPublisher eventPublisher) {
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
     * @throws IllegalArgumentException if the role or the permission does not exist
     */
    @Transactional
    public void grant(RoleId roleId, PermissionId permissionId) {
        if (repository.findByRoleIdAndPermissionId(roleId.value(), permissionId.value()).isPresent()) {
            return;
        }
        // Without these the insert fails on the foreign key when the transaction commits,
        // which reaches an HTTP caller as a 500 for what is a wrong id in the request.
        if (!repository.roleExists(roleId.value())) {
            throw new IllegalArgumentException("Role not found: " + roleId.value());
        }
        if (!repository.permissionExists(permissionId.value())) {
            throw new IllegalArgumentException("Permission not found: " + permissionId.value());
        }
        repository.save(new PlatformRolePermissionEntity(
                UUID.randomUUID(),
                roleId.value(),
                permissionId.value(),
                Instant.now(clock)
        ));
        grantsChanged("role-permission.grant");
    }

    @Transactional
    public void revoke(RoleId roleId, PermissionId permissionId) {
        repository.deleteByRoleIdAndPermissionId(roleId.value(), permissionId.value());
        grantsChanged("role-permission.revoke");
    }

    @Transactional(readOnly = true)
    public List<PermissionId> findPermissionIdsForRole(RoleId roleId) {
        return repository.findAllByRoleId(roleId.value()).stream()
                .map(entity -> PermissionId.of(entity.getPermissionId()))
                .toList();
    }
}
