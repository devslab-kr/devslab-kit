package kr.devslab.kit.menu.core.service;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kr.devslab.kit.core.id.MenuId;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.menu.core.entity.PlatformMenuEntity;
import kr.devslab.kit.menu.core.repository.JpaPlatformMenuRepository;
import kr.devslab.kit.menu.event.MenuChangedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class MenuAdminService {

    private final JpaPlatformMenuRepository repository;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    /** Changes made through an instance built this way are not announced, so cached menu trees are not evicted. */
    public MenuAdminService(JpaPlatformMenuRepository repository, Clock clock) {
        this(repository, clock, null);
    }

    public MenuAdminService(JpaPlatformMenuRepository repository, Clock clock, ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
    }

    private void menuChanged(String tenantId) {
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new MenuChangedEvent(tenantId));
        }
    }

    @Transactional
    public PlatformMenuEntity create(
            TenantId tenantId,
            String code,
            String label,
            String path,
            MenuId parentId,
            int sortOrder,
            String requiredPermissionCode,
            String icon
    ) {
        if (repository.findByTenantIdAndCode(tenantId.value(), code).isPresent()) {
            throw new IllegalStateException("Menu already exists: tenant=" + tenantId + " code=" + code);
        }
        PlatformMenuEntity entity = new PlatformMenuEntity(
                UUID.randomUUID(),
                tenantId.value(),
                code,
                label,
                path,
                parentId == null ? null : parentId.value(),
                sortOrder,
                requiredPermissionCode,
                icon,
                Instant.now(clock)
        );
        repository.save(entity);
        menuChanged(entity.getTenantId());
        return entity;
    }

    @Transactional
    public void update(
            MenuId id,
            String label,
            String path,
            Integer sortOrder,
            String requiredPermissionCode,
            String icon
    ) {
        PlatformMenuEntity e = repository.findById(id.value())
                .orElseThrow(() -> new IllegalArgumentException("Menu not found: " + id));
        if (label != null) e.setLabel(label);
        if (path != null) e.setPath(path);
        if (sortOrder != null) e.setSortOrder(sortOrder);
        if (requiredPermissionCode != null) e.setRequiredPermissionCode(requiredPermissionCode);
        if (icon != null) e.setIcon(icon);
        menuChanged(e.getTenantId());
    }

    /**
     * Set every editable field to exactly the given value, {@code null} included.
     * {@link #update} skips {@code null} arguments, so it can neither clear a path, icon or
     * required permission nor move an item; a declarative import needs both.
     *
     * <p>The item may not be moved under itself or under one of its own descendants. That
     * would close a loop with no root above it, and the menu tree is built from the roots
     * down: the items in the loop, and everything below them, would disappear from every
     * user's menu.
     *
     * @param parentId the new parent, or {@code null} to make the item a root
     * @throws IllegalArgumentException if the item does not exist, or would become its own
     *                                  parent or the child of one of its descendants
     */
    @Transactional
    public void replace(
            MenuId id,
            String label,
            String path,
            MenuId parentId,
            int sortOrder,
            String requiredPermissionCode,
            String icon
    ) {
        PlatformMenuEntity e = repository.findById(id.value())
                .orElseThrow(() -> new IllegalArgumentException("Menu not found: " + id));
        if (parentId != null && parentId.value().equals(e.getId())) {
            throw new IllegalArgumentException("Menu cannot be its own parent: " + e.getCode());
        }
        if (parentId != null && isAtOrBelow(parentId.value(), e.getId())) {
            throw new IllegalArgumentException(
                    "Menu cannot be moved under its own descendant: " + e.getCode());
        }
        e.setLabel(label);
        e.setPath(path);
        e.setParentId(parentId == null ? null : parentId.value());
        e.setSortOrder(sortOrder);
        e.setRequiredPermissionCode(requiredPermissionCode);
        e.setIcon(icon);
        menuChanged(e.getTenantId());
    }

    /** Whether {@code start} is {@code ancestor} or sits somewhere below it. */
    private boolean isAtOrBelow(UUID start, UUID ancestor) {
        Set<UUID> seen = new HashSet<>();
        UUID cursor = start;
        // "seen" ends the walk on data that already holds a loop elsewhere.
        while (cursor != null && seen.add(cursor)) {
            if (cursor.equals(ancestor)) {
                return true;
            }
            cursor = repository.findById(cursor).map(PlatformMenuEntity::getParentId).orElse(null);
        }
        return false;
    }

    @Transactional(readOnly = true)
    public java.util.Optional<PlatformMenuEntity> findById(MenuId id) {
        return repository.findById(id.value());
    }

    @Transactional
    public void delete(MenuId id) {
        String tenantId = repository.findById(id.value()).map(PlatformMenuEntity::getTenantId).orElse(null);
        repository.deleteById(id.value());
        menuChanged(tenantId);
    }

    @Transactional(readOnly = true)
    public List<PlatformMenuEntity> listByTenant(TenantId tenantId) {
        return repository.findAllByTenantIdOrderBySortOrderAsc(tenantId.value());
    }
}
