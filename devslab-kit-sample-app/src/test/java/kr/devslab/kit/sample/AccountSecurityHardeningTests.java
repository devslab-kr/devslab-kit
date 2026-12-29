package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import kr.devslab.kit.access.Role;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.identity.AccountLoginException;
import kr.devslab.kit.identity.LoginCommand;
import kr.devslab.kit.identity.UserAccountView;
import kr.devslab.kit.identity.UserStatus;
import kr.devslab.kit.identity.core.entity.PlatformUserAccountEntity;
import kr.devslab.kit.identity.core.repository.JpaPlatformUserAccountRepository;
import kr.devslab.kit.identity.core.service.LocalLoginService;
import kr.devslab.kit.tenant.TenantMode;
import kr.devslab.kit.tenant.TenantService;
import kr.devslab.kit.tenant.TenantStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Sign-in and session rules that must hold against the real transaction manager and the real
 * HTTP stack: the lockout survives the failed sign-in that causes it, a token dies with the
 * account state it was issued under, a suspended tenant cannot sign in, the tenant of a
 * request is available to application code, and failed sign-ins cannot mint metric series.
 */
class AccountSecurityHardeningTests extends HardeningTestSupport {

    @Autowired
    LocalLoginService loginService;

    @Autowired
    JpaPlatformUserAccountRepository accountRepository;

    @Autowired
    TenantService tenantService;

    @Autowired
    MeterRegistry meterRegistry;

    // ── failed-login bookkeeping ─────────────────────────────────────────────

    @Test
    void failedSignInsAreCountedAndLockTheAccountEvenThoughEachOneThrows() {
        UserAccountView user = createUser(defaultTenant, unique("lockout"));

        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(failureReason(user.loginId(), "wrong-password")).isEqualTo("BAD_CREDENTIALS");
            assertThat(account(user).getFailedLoginCount()).isEqualTo(attempt);
            assertThat(account(user).isLocked()).isFalse();
        }
        Instant before = CLOCK.instant();
        assertThat(failureReason(user.loginId(), "wrong-password")).isEqualTo("ACCOUNT_LOCKED");

        PlatformUserAccountEntity locked = account(user);
        assertThat(locked.getFailedLoginCount()).isEqualTo(5);
        assertThat(locked.isLocked()).isTrue();
        assertThat(locked.getLockedUntil())
                .isBetween(before.plus(Duration.ofMinutes(14)), before.plus(Duration.ofMinutes(16)));

        // The right password does not get past the lock while it is in force.
        assertThat(failureReason(user.loginId(), PASSWORD)).isEqualTo("ACCOUNT_LOCKED");

        // lockedUntil is honoured: once it has passed, the right password signs in and the
        // counter and lock are cleared.
        CLOCK.advance(Duration.ofMinutes(16));
        assertThat(loginService.login(command(user.loginId(), PASSWORD)).user().loginId())
                .isEqualTo(user.loginId());
        PlatformUserAccountEntity reopened = account(user);
        assertThat(reopened.getFailedLoginCount()).isZero();
        assertThat(reopened.isLocked()).isFalse();
        assertThat(reopened.getLockedUntil()).isNull();
    }

    @Test
    void aSuccessfulSignInResetsTheFailureCounter() {
        UserAccountView user = createUser(defaultTenant, unique("reset"));

        failureReason(user.loginId(), "wrong-password");
        failureReason(user.loginId(), "wrong-password");
        assertThat(account(user).getFailedLoginCount()).isEqualTo(2);

        loginService.login(command(user.loginId(), PASSWORD));

        assertThat(account(user).getFailedLoginCount()).isZero();
    }

    /**
     * A burst of parallel guesses must not get more password comparisons than a sequence of
     * the same guesses would: the counter is read and written under a row lock, so exactly
     * {@code max-failed-attempts} of them are evaluated and the account ends the burst locked.
     */
    @Test
    void parallelWrongPasswordsAreCountedOneByOne() throws Exception {
        UserAccountView user = createUser(defaultTenant, unique("burst"));
        int guesses = 24;
        ExecutorService pool = Executors.newFixedThreadPool(guesses);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> answers = new ArrayList<>();
            for (int i = 0; i < guesses; i++) {
                Callable<String> guess = () -> {
                    start.await();
                    return failureReason(user.loginId(), "wrong-password");
                };
                answers.add(pool.submit(guess));
            }
            start.countDown();

            List<String> reasons = new ArrayList<>();
            for (Future<String> answer : answers) {
                reasons.add(answer.get(60, TimeUnit.SECONDS));
            }

            // Four wrong passwords are answered as such, the fifth locks the account, and
            // every later guess is turned away at the lock without its password being looked at.
            assertThat(reasons).filteredOn("BAD_CREDENTIALS"::equals).hasSize(4);
            assertThat(reasons).filteredOn("ACCOUNT_LOCKED"::equals).hasSize(guesses - 4);
        } finally {
            pool.shutdownNow();
        }

        PlatformUserAccountEntity after = account(user);
        assertThat(after.getFailedLoginCount()).isEqualTo(5);
        assertThat(after.isLocked()).isTrue();
        assertThat(after.getLockedUntil()).isNotNull();
    }

    /**
     * Anyone can make five wrong guesses for a login id they know. That locks sign-in for the
     * lockout window, but it must not let them end the account holder's open session.
     */
    @Test
    void aLockFromFailedSignInsBlocksSignInButDoesNotEndOpenSessions() throws Exception {
        UserAccountView victim = userAllowedToReadUsers();
        String token = token("default", victim.loginId(), PASSWORD);
        assertThat(get(USERS, token).statusCode()).isEqualTo(200);

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThat(login("default", victim.loginId(), "wrong-password").statusCode()).isEqualTo(401);
        }
        assertThat(account(victim).isLocked()).isTrue();

        assertThat(get(USERS, token).statusCode()).as("open session").isEqualTo(200);
        assertThat(login("default", victim.loginId(), PASSWORD).statusCode()).as("new sign-in").isEqualTo(401);
    }

    /**
     * An administrator's lock is a different thing: it has no end time, it ends open sessions,
     * and it replaces a lock from failed sign-ins instead of expiring with it.
     */
    @Test
    void anAdministratorLockReplacesALockFromFailedSignInsAndDoesNotExpire() throws Exception {
        UserAccountView user = userAllowedToReadUsers();
        String token = token("default", user.loginId(), PASSWORD);
        for (int attempt = 0; attempt < 5; attempt++) {
            failureReason(user.loginId(), "wrong-password");
        }
        assertThat(account(user).getLockedUntil()).isNotNull();

        userAccounts.lock(user.id());

        assertThat(account(user).getLockedUntil()).isNull();
        assertThat(get(USERS, token).statusCode()).isEqualTo(401);
        CLOCK.advance(Duration.ofMinutes(16));
        assertThat(failureReason(user.loginId(), PASSWORD)).isEqualTo("ACCOUNT_LOCKED");
        assertThat(get(USERS, token).statusCode()).isEqualTo(401);

        // Unlocking gives the account a clean slate: one more wrong password is one failure,
        // not the sixth.
        userAccounts.unlock(user.id());
        assertThat(get(USERS, token).statusCode()).isEqualTo(200);
        assertThat(account(user).getFailedLoginCount()).isZero();
        assertThat(failureReason(user.loginId(), "wrong-password")).isEqualTo("BAD_CREDENTIALS");
        assertThat(account(user).isLocked()).isFalse();
    }

    // ── a token dies with the account state it was issued under ──────────────

    @Test
    void aTokenStopsWorkingWhenItsAccountIsDeleted() throws Exception {
        UserAccountView user = userAllowedToReadUsers();
        String token = token("default", user.loginId(), PASSWORD);
        assertThat(get(USERS, token).statusCode()).isEqualTo(200);

        userAccounts.delete(user.id());

        assertThat(get(USERS, token).statusCode()).isEqualTo(401);
    }

    @Test
    void aTokenStopsWorkingWhileItsAccountIsLockedOrNotActive() throws Exception {
        UserAccountView user = userAllowedToReadUsers();
        String token = token("default", user.loginId(), PASSWORD);

        userAccounts.lock(user.id());
        assertThat(get(USERS, token).statusCode()).isEqualTo(401);
        userAccounts.unlock(user.id());
        assertThat(get(USERS, token).statusCode()).isEqualTo(200);

        userAccounts.setStatus(user.id(), UserStatus.DISABLED);
        assertThat(get(USERS, token).statusCode()).isEqualTo(401);
        userAccounts.setStatus(user.id(), UserStatus.ACTIVE);
        assertThat(get(USERS, token).statusCode()).isEqualTo(200);
    }

    @Test
    void anAdministratorPasswordResetEndsExistingSessions() throws Exception {
        UserAccountView user = userAllowedToReadUsers();
        String oldToken = token("default", user.loginId(), PASSWORD);

        CLOCK.advance(Duration.ofSeconds(2));
        userAccounts.resetPassword(user.id(), "a-brand-new-password");

        assertThat(get(USERS, oldToken).statusCode()).isEqualTo(401);
        String newToken = token("default", user.loginId(), "a-brand-new-password");
        assertThat(get(USERS, newToken).statusCode()).isEqualTo(200);
    }

    @Test
    void changingYourOwnPasswordEndsOlderSessionsButNotTheTokenReturnedByTheChange() throws Exception {
        UserAccountView user = userAllowedToReadUsers();
        String oldToken = token("default", user.loginId(), PASSWORD);

        CLOCK.advance(Duration.ofSeconds(2));
        HttpResponse<String> changed = postJson(BASE + "/auth/change-password",
                "{\"oldPassword\":\"" + PASSWORD + "\",\"newPassword\":\"another-good-password\"}", oldToken);
        assertThat(changed.statusCode()).isEqualTo(200);
        String reissued = objectMapper.readTree(changed.body()).get("token").asText();

        assertThat(get(USERS, oldToken).statusCode()).isEqualTo(401);
        assertThat(get(USERS, reissued).statusCode()).isEqualTo(200);
    }

    // ── tenants ──────────────────────────────────────────────────────────────

    @Test
    void usersOfASuspendedTenantCannotSignIn() throws Exception {
        TenantId tenant = TenantId.of(unique("acme"));
        tenantService.create(tenant, "Acme", TenantMode.MULTI);
        UserAccountView user = createUser(tenant, unique("member"));
        assertThat(login(tenant.value(), user.loginId(), PASSWORD).statusCode()).isEqualTo(200);

        tenantService.setStatus(tenant, TenantStatus.SUSPENDED);

        assertThat(login(tenant.value(), user.loginId(), PASSWORD).statusCode()).isEqualTo(401);
        AccountLoginException refused = catchThrowableOfType(AccountLoginException.class,
                () -> loginService.login(new LoginCommand(tenant, user.loginId(), PASSWORD)));
        assertThat(refused.reason().name()).isEqualTo("TENANT_NOT_ACTIVE");
        // Being turned away at the tenant gate is not a wrong password.
        assertThat(account(user).getFailedLoginCount()).isZero();

        tenantService.setStatus(tenant, TenantStatus.ACTIVE);
        assertThat(login(tenant.value(), user.loginId(), PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    void theTenantOfTheRequestIsAvailableToApplicationCode() throws Exception {
        // No token: the configured resolver decides (the sample app uses the fixed resolver).
        assertThat(get("/test-app/tenant", null).body()).isEqualTo("default");

        // Signed in: the token's tenant is the tenant of the request.
        TenantId tenant = TenantId.of(unique("globex"));
        tenantService.create(tenant, "Globex", TenantMode.MULTI);
        UserAccountView user = createUser(tenant, unique("member"));
        String token = token(tenant.value(), user.loginId(), PASSWORD);
        assertThat(get("/test-app/tenant", token).body()).isEqualTo(tenant.value());

        // ... and it does not leak into later requests served by the same worker threads.
        for (int i = 0; i < 20; i++) {
            assertThat(get("/test-app/tenant", null).body()).isEqualTo("default");
        }
    }

    // ── metrics ──────────────────────────────────────────────────────────────

    @Test
    void failedSignInsForTenantsThatDoNotExistShareOneMetricSeries() throws Exception {
        String ghostA = unique("ghost");
        String ghostB = unique("ghost");
        double unknownBefore = failureCount("unknown");

        assertThat(login(ghostA, "someone", "whatever").statusCode()).isEqualTo(401);
        assertThat(login(ghostB, "someone", "whatever").statusCode()).isEqualTo(401);

        assertThat(failureTenantTags()).doesNotContain(ghostA, ghostB);
        assertThat(failureCount("unknown")).isEqualTo(unknownBefore + 2);

        // A tenant that exists keeps its own series: the default tenant and a registered one.
        double defaultBefore = failureCount("default");
        assertThat(login("default", "nobody-" + UUID.randomUUID(), "whatever").statusCode()).isEqualTo(401);
        assertThat(failureCount("default")).isEqualTo(defaultBefore + 1);

        TenantId registered = TenantId.of(unique("initech"));
        tenantService.create(registered, "Initech", TenantMode.MULTI);
        assertThat(login(registered.value(), "nobody", "whatever").statusCode()).isEqualTo(401);
        assertThat(failureCount(registered.value())).isEqualTo(1);
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private UserAccountView userAllowedToReadUsers() {
        UserAccountView user = createUser(defaultTenant, unique("reader"));
        Role role = roleWith(defaultTenant, "admin.user.read");
        userRoles.assign(user.id(), role.id(), defaultTenant);
        return user;
    }

    private LoginCommand command(String loginId, String password) {
        return new LoginCommand(defaultTenant, loginId, password);
    }

    private String failureReason(String loginId, String password) {
        AccountLoginException ex = catchThrowableOfType(AccountLoginException.class,
                () -> loginService.login(command(loginId, password)));
        assertThat(ex).as("sign-in should have been rejected").isNotNull();
        return ex.reason().name();
    }

    private PlatformUserAccountEntity account(UserAccountView user) {
        return accountRepository.findById(user.id().value()).orElseThrow();
    }

    private List<String> failureTenantTags() {
        return meterRegistry.find("devslab.identity.login.failure").counters().stream()
                .map(counter -> counter.getId().getTag("tenant"))
                .toList();
    }

    private double failureCount(String tenantTag) {
        return meterRegistry.find("devslab.identity.login.failure").tag("tenant", tenantTag).counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }
}
