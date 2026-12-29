package kr.devslab.kit.menu.core.service;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import kr.devslab.kit.access.Permission;
import kr.devslab.kit.identity.CurrentUser;
import kr.devslab.kit.access.PermissionChecker;
import kr.devslab.kit.menu.MenuItem;
import kr.devslab.kit.menu.MenuTree;

public class PermissionBasedMenuFilter {

    private final PermissionChecker permissionChecker;

    public PermissionBasedMenuFilter(PermissionChecker permissionChecker) {
        this.permissionChecker = permissionChecker;
    }

    /**
     * Filter for whoever is making the current request.
     *
     * @deprecated the answer depends on the caller, not on the user the tree is for. Use
     *             {@link #filter(MenuTree, CurrentUser)}.
     */
    @Deprecated
    public MenuTree filter(MenuTree tree) {
        return filter(tree, item -> permissionChecker.hasPermission(item));
    }

    /**
     * Filter for {@code user}, whoever is making the current request. The user's effective
     * permission codes are resolved once for the whole tree.
     */
    public MenuTree filter(MenuTree tree, CurrentUser user) {
        Set<String> codes = permissionChecker.permissionCodesOf(user.id());
        return filter(tree, permission -> codes.contains(permission.code()));
    }

    private MenuTree filter(MenuTree tree, Predicate<Permission> allowed) {
        List<MenuItem> visibleRoots = tree.roots().stream()
                .map(item -> filterItem(item, allowed))
                .filter(Objects::nonNull)
                .toList();
        return new MenuTree(visibleRoots);
    }

    private MenuItem filterItem(MenuItem item, Predicate<Permission> allowed) {
        if (item.requiredPermission().isPresent()
                && !allowed.test(item.requiredPermission().get())) {
            return null;
        }
        List<MenuItem> visibleChildren = item.children().stream()
                .map(child -> filterItem(child, allowed))
                .filter(Objects::nonNull)
                .toList();
        return new MenuItem(
                item.id(),
                item.code(),
                item.label(),
                item.path(),
                item.icon(),
                item.requiredPermission(),
                visibleChildren
        );
    }
}
