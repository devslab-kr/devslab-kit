package kr.devslab.kit.access.core.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.access.core.entity.PlatformRolePermissionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JpaPlatformRolePermissionRepository extends JpaRepository<PlatformRolePermissionEntity, UUID> {

    List<PlatformRolePermissionEntity> findAllByRoleId(UUID roleId);

    Optional<PlatformRolePermissionEntity> findByRoleIdAndPermissionId(UUID roleId, UUID permissionId);

    void deleteByRoleIdAndPermissionId(UUID roleId, UUID permissionId);

    @Modifying
    @Query("delete from PlatformRolePermissionEntity e where e.roleId = :id")
    int deleteAllForRole(@Param("id") UUID id);

    @Modifying
    @Query("delete from PlatformRolePermissionEntity e where e.permissionId = :id")
    int deleteAllForPermission(@Param("id") UUID id);

    /** Whether a role with this id exists. Checked before writing a row that points at it. */
    @Query("select count(r) > 0 from PlatformRoleEntity r where r.id = :id")
    boolean roleExists(@Param("id") UUID id);

    /** Whether a permission with this id exists. */
    @Query("select count(p) > 0 from PlatformPermissionEntity p where p.id = :id")
    boolean permissionExists(@Param("id") UUID id);
}
