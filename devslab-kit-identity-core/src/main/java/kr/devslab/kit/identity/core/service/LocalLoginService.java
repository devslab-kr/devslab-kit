package kr.devslab.kit.identity.core.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import kr.devslab.kit.core.id.PublicId;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.core.id.UserId;
import kr.devslab.kit.identity.AccountLoginException;
import kr.devslab.kit.identity.CurrentUser;
import kr.devslab.kit.identity.LoginCommand;
import kr.devslab.kit.identity.LoginFailureReason;
import kr.devslab.kit.identity.LoginResult;
import kr.devslab.kit.identity.PasswordHasher;
import kr.devslab.kit.identity.core.entity.PlatformUserAccountEntity;
import kr.devslab.kit.identity.core.repository.JpaPlatformUserAccountRepository;
import kr.devslab.kit.identity.event.LoginFailedEvent;
import kr.devslab.kit.identity.event.LoginSucceededEvent;
import kr.devslab.kit.tenant.TenantMetadata;
import kr.devslab.kit.tenant.TenantService;
import kr.devslab.kit.tenant.TenantStatus;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

public class LocalLoginService {

    private final JpaPlatformUserAccountRepository repository;
    private final PasswordHasher passwordHasher;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final Duration lockoutDuration;
    private final TenantService tenantService;

    /**
     * Without a {@link TenantService} the tenant's lifecycle state is not consulted, so a
     * suspended tenant's users can still sign in. Prefer the constructor that takes one.
     */
    public LocalLoginService(
            JpaPlatformUserAccountRepository repository,
            PasswordHasher passwordHasher,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            int maxFailedAttempts,
            Duration lockoutDuration
    ) {
        this(repository, passwordHasher, eventPublisher, clock, maxFailedAttempts, lockoutDuration, null);
    }

    /**
     * @param tenantService used to refuse sign-in for a tenant that is registered but not
     *                      {@code ACTIVE}; may be {@code null} when the tenant registry is
     *                      not in use
     */
    public LocalLoginService(
            JpaPlatformUserAccountRepository repository,
            PasswordHasher passwordHasher,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            int maxFailedAttempts,
            Duration lockoutDuration,
            TenantService tenantService
    ) {
        this.tenantService = tenantService;
        this.repository = repository;
        this.passwordHasher = passwordHasher;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.maxFailedAttempts = Math.max(1, maxFailedAttempts);
        this.lockoutDuration = lockoutDuration == null ? Duration.ofMinutes(15) : lockoutDuration;
    }

    /**
     * {@code noRollbackFor}: a rejected sign-in ends in {@link AccountLoginException}, and the
     * failure counter, the lock and {@code lockedUntil} written just before it must be
     * committed. With the default rollback rule they were discarded with the transaction and
     * the lockout never took effect.
     *
     * <p>The rule applies to the transaction this method runs in. A caller that wraps the
     * call in its own transaction and lets the exception propagate rolls that outer
     * transaction back, and the bookkeeping with it; do not call this from inside a
     * transaction you intend to roll back on failure.
     *
     * <p>The account row is locked for the length of the attempt, so attempts for the same
     * account are evaluated one at a time: {@code maxFailedAttempts} wrong passwords lock the
     * account whether they arrive in sequence or all at once, and no further password is
     * compared while the lock is in force. The lock that failed sign-ins set carries an end
     * time ({@code lockedUntil}) and only refuses sign-in; it does not end sessions that are
     * already open (see {@link TokenAccountVerifier}).
     */
    @Transactional(noRollbackFor = AccountLoginException.class)
    public LoginResult login(LoginCommand command) {
        Instant now = Instant.now(clock);
        TenantId tenantId = command.tenantId();
        String loginId = command.loginId();

        if (!tenantAllowsLogin(tenantId)) {
            failAndThrow(tenantId, loginId, LoginFailureReason.TENANT_NOT_ACTIVE, now);
        }

        // Row-locked: the counter below is read, compared against and written back, and
        // parallel attempts must not all start from the same value.
        Optional<PlatformUserAccountEntity> maybeAccount =
                repository.findForSignIn(tenantId.value(), loginId);

        if (maybeAccount.isEmpty()) {
            failAndThrow(tenantId, loginId, LoginFailureReason.UNKNOWN_USER, now);
        }
        PlatformUserAccountEntity account = maybeAccount.get();

        // Auto-unlock if lockout window has elapsed
        if (account.isLocked() && account.getLockedUntil() != null && !now.isBefore(account.getLockedUntil())) {
            account.setLocked(false);
            account.setLockedUntil(null);
            account.setFailedLoginCount(0);
            account.setUpdatedAt(now);
        }

        if (account.isLocked()) {
            failAndThrow(tenantId, loginId, LoginFailureReason.ACCOUNT_LOCKED, now);
        }
        switch (account.getStatus()) {
            case DISABLED -> failAndThrow(tenantId, loginId, LoginFailureReason.ACCOUNT_DISABLED, now);
            case PENDING_VERIFICATION ->
                    failAndThrow(tenantId, loginId, LoginFailureReason.PENDING_VERIFICATION, now);
            case LOCKED -> failAndThrow(tenantId, loginId, LoginFailureReason.ACCOUNT_LOCKED, now);
            case ACTIVE -> { /* proceed */ }
        }

        if (!passwordHasher.matches(command.rawPassword(), account.getPasswordHash())) {
            int next = account.getFailedLoginCount() + 1;
            account.setFailedLoginCount(next);
            account.setUpdatedAt(now);
            LoginFailureReason reason = LoginFailureReason.BAD_CREDENTIALS;
            if (next >= maxFailedAttempts) {
                account.setLocked(true);
                account.setLockedUntil(now.plus(lockoutDuration));
                reason = LoginFailureReason.ACCOUNT_LOCKED;
            }
            repository.save(account);
            failAndThrow(tenantId, loginId, reason, now);
        }

        // Success — reset counters
        if (account.getFailedLoginCount() != 0 || account.getLockedUntil() != null) {
            account.setFailedLoginCount(0);
            account.setLockedUntil(null);
            account.setUpdatedAt(now);
        }

        UserId userId = UserId.of(account.getId());
        eventPublisher.publishEvent(new LoginSucceededEvent(userId, tenantId, loginId, now));

        CurrentUser currentUser = new CurrentUser(
                userId,
                PublicId.of(account.getPublicId()),
                tenantId,
                loginId,
                account.getStatus(),
                Set.of(),
                account.isMustChangePassword()
        );
        return new LoginResult(currentUser);
    }

    /**
     * A tenant that is registered and not {@code ACTIVE} (suspended or archived) may not
     * sign in. A tenant id with no registry row is allowed through: the registry is optional
     * and the account lookup that follows rejects ids that have no users. That includes a
     * tenant whose row was <em>deleted</em>: deleting a tenant does not block its users, so
     * suspend or archive a tenant to keep its users out, or remove their accounts with it.
     */
    private boolean tenantAllowsLogin(TenantId tenantId) {
        if (tenantService == null) {
            return true;
        }
        return tenantService.findById(tenantId)
                .map(TenantMetadata::status)
                .map(status -> status == TenantStatus.ACTIVE)
                .orElse(true);
    }

    private void failAndThrow(TenantId tenantId, String loginId, LoginFailureReason reason, Instant now) {
        eventPublisher.publishEvent(new LoginFailedEvent(tenantId, loginId, reason, now));
        throw new AccountLoginException(reason);
    }
}
