package kr.devslab.kit.identity.core.repository;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import kr.devslab.kit.identity.core.entity.PlatformUserAccountEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface JpaPlatformUserAccountRepository extends JpaRepository<PlatformUserAccountEntity, UUID> {

    Optional<PlatformUserAccountEntity> findByTenantIdAndLoginId(String tenantId, String loginId);

    Optional<PlatformUserAccountEntity> findByPublicId(String publicId);

    /**
     * The account for a sign-in attempt, with its row locked ({@code SELECT ... FOR UPDATE})
     * until the calling transaction ends. Sign-in reads the failure counter, compares the
     * password and writes the counter back; without the lock, attempts made in parallel all
     * read the same counter, so a burst got many more guesses than the configured maximum
     * and could leave the account unlocked.
     *
     * <p>Attempts for one account therefore run one after another. Attempts for different
     * accounts do not wait for each other. Call it inside a transaction: on its own it
     * locks only for the length of this one query.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional
    @Query("select a from PlatformUserAccountEntity a where a.tenantId = :tenantId and a.loginId = :loginId")
    Optional<PlatformUserAccountEntity> findForSignIn(
            @Param("tenantId") String tenantId, @Param("loginId") String loginId);

    /** One primary-key lookup; empty when the account no longer exists. */
    @Query("""
            select new kr.devslab.kit.identity.core.repository.AccountSecurityState(
                a.status, a.locked, a.lockedUntil, a.credentialsChangedAt)
            from PlatformUserAccountEntity a
            where a.id = :id
            """)
    Optional<AccountSecurityState> findSecurityStateById(@Param("id") UUID id);
}
