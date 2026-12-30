package kr.devslab.kit.access.core.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.access.core.entity.PlatformUserGroupEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JpaPlatformUserGroupRepository extends JpaRepository<PlatformUserGroupEntity, UUID> {

    List<PlatformUserGroupEntity> findAllByUserId(UUID userId);

    List<PlatformUserGroupEntity> findAllByGroupId(UUID groupId);

    Optional<PlatformUserGroupEntity> findByUserIdAndGroupId(UUID userId, UUID groupId);

    void deleteByUserIdAndGroupId(UUID userId, UUID groupId);

    @Modifying
    @Query("delete from PlatformUserGroupEntity e where e.userId = :id")
    int deleteAllForUser(@Param("id") UUID id);

    /** Whether a group with this id exists. Checked before writing a row that points at it. */
    @Query("select count(g) > 0 from PlatformGroupEntity g where g.id = :id")
    boolean groupExists(@Param("id") UUID id);
}
