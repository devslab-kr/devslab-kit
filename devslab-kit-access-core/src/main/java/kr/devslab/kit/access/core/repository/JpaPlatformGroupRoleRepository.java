package kr.devslab.kit.access.core.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.access.core.entity.PlatformGroupRoleEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JpaPlatformGroupRoleRepository extends JpaRepository<PlatformGroupRoleEntity, UUID> {

    List<PlatformGroupRoleEntity> findAllByGroupId(UUID groupId);

    Optional<PlatformGroupRoleEntity> findByGroupIdAndRoleId(UUID groupId, UUID roleId);

    void deleteByGroupIdAndRoleId(UUID groupId, UUID roleId);

    @Modifying
    @Query("delete from PlatformGroupRoleEntity e where e.roleId = :id")
    int deleteAllForRole(@Param("id") UUID id);

    /** Whether any group holds the role, in whichever tenant the group lives. */
    boolean existsByRoleId(UUID roleId);

    /** Whether a role with this id exists. Checked before writing a row that points at it. */
    @Query("select count(r) > 0 from PlatformRoleEntity r where r.id = :id")
    boolean roleExists(@Param("id") UUID id);

    /** Whether a group with this id exists. */
    @Query("select count(g) > 0 from PlatformGroupEntity g where g.id = :id")
    boolean groupExists(@Param("id") UUID id);
}
