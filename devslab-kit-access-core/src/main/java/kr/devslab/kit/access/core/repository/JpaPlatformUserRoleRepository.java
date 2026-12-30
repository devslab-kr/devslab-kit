package kr.devslab.kit.access.core.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.access.core.entity.PlatformUserRoleEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JpaPlatformUserRoleRepository extends JpaRepository<PlatformUserRoleEntity, UUID> {

    List<PlatformUserRoleEntity> findAllByUserId(UUID userId);

    Optional<PlatformUserRoleEntity> findByUserIdAndRoleId(UUID userId, UUID roleId);

    void deleteByUserIdAndRoleId(UUID userId, UUID roleId);

    @Modifying
    @Query("delete from PlatformUserRoleEntity e where e.roleId = :id")
    int deleteAllForRole(@Param("id") UUID id);

    @Modifying
    @Query("delete from PlatformUserRoleEntity e where e.userId = :id")
    int deleteAllForUser(@Param("id") UUID id);

    /** Whether any user holds the role, in whichever tenant the assignment was made. */
    boolean existsByRoleId(UUID roleId);

    /** Whether a role with this id exists. Checked before writing a row that points at it. */
    @Query("select count(r) > 0 from PlatformRoleEntity r where r.id = :id")
    boolean roleExists(@Param("id") UUID id);
}
