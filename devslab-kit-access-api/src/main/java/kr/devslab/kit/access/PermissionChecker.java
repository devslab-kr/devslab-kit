package kr.devslab.kit.access;

import java.util.Set;
import kr.devslab.kit.access.policy.PolicyContext;
import kr.devslab.kit.core.id.UserId;

public interface PermissionChecker {

    /**
     * The effective permission codes of a specific user, whoever is making the current
     * request. The other methods answer for the <em>caller</em>; this one is for code that
     * builds something on behalf of another user (the menu tree for a given user, an admin
     * screen previewing someone's access).
     *
     * <p>The default throws, so an implementation that predates this method fails loudly
     * rather than silently answering for the wrong user.
     */
    default Set<String> permissionCodesOf(UserId userId) {
        throw new UnsupportedOperationException(
                getClass().getName() + " does not implement PermissionChecker.permissionCodesOf(UserId)");
    }

    boolean hasPermission(Permission permission);

    boolean hasAnyPermission(Permission... permissions);

    boolean hasAllPermissions(Permission... permissions);

    default boolean isAllowed(Permission permission, String policyName, PolicyContext context) {
        return hasPermission(permission);
    }

    default void check(Permission permission) {
        if (!hasPermission(permission)) {
            throw new PermissionDeniedException(permission);
        }
    }

    default void check(Permission permission, String policyName, PolicyContext context) {
        if (!isAllowed(permission, policyName, context)) {
            throw new PermissionDeniedException(permission);
        }
    }
}
