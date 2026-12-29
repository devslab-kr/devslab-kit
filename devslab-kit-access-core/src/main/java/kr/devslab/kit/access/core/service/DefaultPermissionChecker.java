package kr.devslab.kit.access.core.service;

import java.util.Set;
import kr.devslab.kit.access.Permission;
import kr.devslab.kit.access.PermissionChecker;
import kr.devslab.kit.access.core.repository.JpaPlatformPermissionRepository;
import kr.devslab.kit.access.policy.PolicyContext;
import kr.devslab.kit.access.policy.PolicyDecision;
import kr.devslab.kit.access.policy.PolicyEvaluator;
import kr.devslab.kit.core.id.UserId;
import kr.devslab.kit.identity.CurrentUserProvider;
import org.springframework.transaction.annotation.Transactional;

public class DefaultPermissionChecker implements PermissionChecker {

    private final CurrentUserProvider currentUserProvider;
    private final JpaPlatformPermissionRepository permissionRepository;
    private final PolicyEvaluator policyEvaluator;

    public DefaultPermissionChecker(
            CurrentUserProvider currentUserProvider,
            JpaPlatformPermissionRepository permissionRepository,
            PolicyEvaluator policyEvaluator
    ) {
        this.currentUserProvider = currentUserProvider;
        this.permissionRepository = permissionRepository;
        this.policyEvaluator = policyEvaluator;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasPermission(Permission permission) {
        return currentPermissionCodes().contains(permission.code());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasAnyPermission(Permission... permissions) {
        Set<String> codes = currentPermissionCodes();
        for (Permission permission : permissions) {
            if (codes.contains(permission.code())) {
                return true;
            }
        }
        return false;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasAllPermissions(Permission... permissions) {
        Set<String> codes = currentPermissionCodes();
        for (Permission permission : permissions) {
            if (!codes.contains(permission.code())) {
                return false;
            }
        }
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isAllowed(Permission permission, String policyName, PolicyContext context) {
        if (!hasPermission(permission)) {
            return false;
        }
        if (policyName == null || policyEvaluator == null) {
            return true;
        }
        PolicyDecision decision = policyEvaluator.evaluate(policyName, context);
        return decision != PolicyDecision.DENY;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<String> permissionCodesOf(UserId userId) {
        if (userId == null) {
            return Set.of();
        }
        return permissionRepository.findCodesForUserId(userId.value());
    }

    private Set<String> currentPermissionCodes() {
        return currentUserProvider.current()
                .map(user -> permissionRepository.findCodesForUserId(user.id().value()))
                .orElse(Set.of());
    }
}
