package kr.devslab.kit.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import kr.devslab.kit.access.Permission;
import kr.devslab.kit.access.PermissionChecker;
import kr.devslab.kit.core.id.UserId;
import org.junit.jupiter.api.Test;

/**
 * The menu filter asks the {@link PermissionChecker} for the permissions of a given user. A
 * checker written before that method existed inherits a default that throws; the
 * auto-configuration has to be able to tell the two apart to say so at startup.
 */
class MenuAutoConfigurationTest {

    @Test
    void tellsACheckerThatAnswersForAGivenUserFromOneThatInheritsTheThrowingDefault() {
        assertThat(MenuAutoConfiguration.answersForAGivenUser(new CallerOnlyChecker())).isFalse();
        assertThat(MenuAutoConfiguration.answersForAGivenUser(new PerUserChecker())).isTrue();
        // Building the filter with the older kind still succeeds: it is a warning, not a failure.
        assertThat(new MenuAutoConfiguration().permissionBasedMenuFilter(new CallerOnlyChecker())).isNotNull();
    }

    static class CallerOnlyChecker implements PermissionChecker {

        @Override
        public boolean hasPermission(Permission permission) {
            return false;
        }

        @Override
        public boolean hasAnyPermission(Permission... permissions) {
            return false;
        }

        @Override
        public boolean hasAllPermissions(Permission... permissions) {
            return false;
        }
    }

    static class PerUserChecker extends CallerOnlyChecker {

        @Override
        public Set<String> permissionCodesOf(UserId userId) {
            return Set.of();
        }
    }
}
