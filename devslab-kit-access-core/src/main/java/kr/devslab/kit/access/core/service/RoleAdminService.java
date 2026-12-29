package kr.devslab.kit.access.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.access.Role;
import kr.devslab.kit.access.core.entity.PlatformRoleEntity;
import kr.devslab.kit.access.core.repository.JpaPlatformGroupRoleRepository;
import kr.devslab.kit.access.core.repository.JpaPlatformRolePermissionRepository;
import kr.devslab.kit.access.core.repository.JpaPlatformRoleRepository;
import kr.devslab.kit.access.core.repository.JpaPlatformUserRoleRepository;
import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.core.id.RoleId;
import kr.devslab.kit.core.id.TenantId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class RoleAdminService {

    private final JpaPlatformRoleRepository repository;
    private final Clock clock;
    private final JpaPlatformUserRoleRepository userRoles;
    private final JpaPlatformRolePermissionRepository rolePermissions;
    private final JpaPlatformGroupRoleRepository groupRoles;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * An instance built this way cannot remove a deleted role's assignment and grant rows
     * itself; it relies on the foreign keys added in migration V12 to do it, and it does not
     * announce the change. Prefer the full constructor.
     */
    public RoleAdminService(JpaPlatformRoleRepository repository, Clock clock) {
        this(repository, null, null, null, clock, null);
    }

    public RoleAdminService(
            JpaPlatformRoleRepository repository,
            JpaPlatformUserRoleRepository userRoles,
            JpaPlatformRolePermissionRepository rolePermissions,
            JpaPlatformGroupRoleRepository groupRoles,
            Clock clock,
            ApplicationEventPublisher eventPublisher
    ) {
        this.repository = repository;
        this.userRoles = userRoles;
        this.rolePermissions = rolePermissions;
        this.groupRoles = groupRoles;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public Role create(TenantId tenantId, String code, String name) {
        if (repository.findByTenantIdAndCode(tenantId.value(), code).isPresent()) {
            throw new IllegalStateException("Role already exists: tenant=" + tenantId + " code=" + code);
        }
        PlatformRoleEntity entity = new PlatformRoleEntity(UUID.randomUUID(), tenantId.value(), code, name, Instant.now(clock));
        repository.save(entity);
        return toModel(entity);
    }

    @Transactional
    public void rename(RoleId id, String newName) {
        PlatformRoleEntity e = repository.findById(id.value())
                .orElseThrow(() -> new IllegalArgumentException("Role not found: " + id));
        e.setName(newName);
    }

    /**
     * Delete the role together with everything that hangs off it: user assignments, group
     * assignments and permission grants. Leaving those rows behind kept the role's
     * permissions alive for everyone who had held it.
     */
    @Transactional
    public void delete(RoleId id) {
        if (userRoles != null) {
            userRoles.deleteAllForRole(id.value());
        }
        if (groupRoles != null) {
            groupRoles.deleteAllForRole(id.value());
        }
        if (rolePermissions != null) {
            rolePermissions.deleteAllForRole(id.value());
        }
        repository.deleteById(id.value());
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new AccessGrantsChangedEvent("role.delete"));
        }
    }

    @Transactional(readOnly = true)
    public Optional<Role> findById(RoleId id) {
        return repository.findById(id.value()).map(this::toModel);
    }

    @Transactional(readOnly = true)
    public List<Role> listByTenant(TenantId tenantId) {
        return repository.findAllByTenantId(tenantId.value()).stream().map(this::toModel).toList();
    }

    private Role toModel(PlatformRoleEntity entity) {
        return new Role(RoleId.of(entity.getId()), entity.getCode(), entity.getName());
    }
}
