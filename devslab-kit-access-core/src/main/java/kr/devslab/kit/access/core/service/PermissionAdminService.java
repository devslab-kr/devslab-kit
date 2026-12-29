package kr.devslab.kit.access.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.access.Permission;
import kr.devslab.kit.access.core.entity.PlatformPermissionEntity;
import kr.devslab.kit.access.core.repository.JpaPlatformPermissionRepository;
import kr.devslab.kit.access.core.repository.JpaPlatformRolePermissionRepository;
import kr.devslab.kit.access.event.AccessGrantsChangedEvent;
import kr.devslab.kit.core.id.PermissionId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class PermissionAdminService {

    private final JpaPlatformPermissionRepository repository;
    private final Clock clock;
    private final JpaPlatformRolePermissionRepository rolePermissions;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * An instance built this way relies on the foreign keys added in migration V12 to remove
     * a deleted permission's grant rows, and does not announce the change. Prefer the full
     * constructor.
     */
    public PermissionAdminService(JpaPlatformPermissionRepository repository, Clock clock) {
        this(repository, null, clock, null);
    }

    public PermissionAdminService(
            JpaPlatformPermissionRepository repository,
            JpaPlatformRolePermissionRepository rolePermissions,
            Clock clock,
            ApplicationEventPublisher eventPublisher
    ) {
        this.repository = repository;
        this.rolePermissions = rolePermissions;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public Permission create(String code, String description) {
        if (repository.findByCode(code).isPresent()) {
            throw new IllegalStateException("Permission already exists: code=" + code);
        }
        PlatformPermissionEntity entity = new PlatformPermissionEntity(UUID.randomUUID(), code, description, Instant.now(clock));
        repository.save(entity);
        return Permission.of(entity.getCode());
    }

    @Transactional
    public void updateDescription(PermissionId id, String newDescription) {
        PlatformPermissionEntity e = repository.findById(id.value())
                .orElseThrow(() -> new IllegalArgumentException("Permission not found: " + id));
        e.setDescription(newDescription);
    }

    /** Delete the permission and every grant of it to a role. */
    @Transactional
    public void delete(PermissionId id) {
        if (rolePermissions != null) {
            rolePermissions.deleteAllForPermission(id.value());
        }
        repository.deleteById(id.value());
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new AccessGrantsChangedEvent("permission.delete"));
        }
    }

    @Transactional(readOnly = true)
    public Optional<PlatformPermissionEntity> findById(PermissionId id) {
        return repository.findById(id.value());
    }

    @Transactional(readOnly = true)
    public List<PlatformPermissionEntity> listAll() {
        return repository.findAll();
    }
}
