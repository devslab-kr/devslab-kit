package kr.devslab.kit.autoconfigure;

import jakarta.persistence.EntityManager;
import kr.devslab.kit.access.PermissionChecker;
import kr.devslab.kit.core.id.UserId;
import kr.devslab.kit.menu.MenuProvider;
import kr.devslab.kit.menu.core.repository.JpaPlatformMenuRepository;
import kr.devslab.kit.menu.core.service.CachingMenuProvider;
import kr.devslab.kit.menu.core.service.DefaultMenuProvider;
import kr.devslab.kit.menu.core.service.MenuTreeBuilder;
import kr.devslab.kit.menu.core.service.PermissionBasedMenuFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(afterName = {
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration"
}, after = AccessAutoConfiguration.class)
@ConditionalOnClass(EntityManager.class)
@ConditionalOnProperty(
        prefix = "devslab.kit.menu",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
@EnableConfigurationProperties(DevslabKitProperties.class)
public class MenuAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(MenuAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public MenuTreeBuilder menuTreeBuilder() {
        return new MenuTreeBuilder();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(PermissionChecker.class)
    public PermissionBasedMenuFilter permissionBasedMenuFilter(PermissionChecker permissionChecker) {
        if (!answersForAGivenUser(permissionChecker)) {
            // Said at startup because otherwise the first sign of it is an exception on the
            // first menu request. Not a startup failure: the menu module is on by default,
            // and an application that never asks the kit for a menu must still start.
            log.warn("{} does not implement PermissionChecker.permissionCodesOf(UserId). devslab-kit builds "
                            + "each user's menu from that method, so MenuProvider.menusFor(...) will throw "
                            + "UnsupportedOperationException until it is implemented. If the application does "
                            + "not use the kit's menus, set devslab.kit.menu.enabled=false.",
                    AopUtils.getTargetClass(permissionChecker).getName());
        }
        return new PermissionBasedMenuFilter(permissionChecker);
    }

    /**
     * Whether the checker overrides {@link PermissionChecker#permissionCodesOf}, whose
     * default implementation throws. {@code true} when that cannot be determined.
     */
    static boolean answersForAGivenUser(PermissionChecker permissionChecker) {
        try {
            return AopUtils.getTargetClass(permissionChecker)
                    .getMethod("permissionCodesOf", UserId.class)
                    .getDeclaringClass() != PermissionChecker.class;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return true;
        }
    }

    /**
     * The database-backed {@link DefaultMenuProvider}, wrapped in a
     * {@link CachingMenuProvider} riding the shared {@link CacheManager} when one
     * is present (ADR 0002 §5). The cache backend — in-memory, Redis, or no-op —
     * follows {@code devslab.kit.cache.type}; TTL and distribution are the cache
     * manager's concern, not this provider's. When no {@code CacheManager} bean
     * exists (caching disabled entirely), the bare database-backed provider is
     * returned, so menus always work.
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({PermissionBasedMenuFilter.class})
    public MenuProvider menuProvider(
            JpaPlatformMenuRepository repository,
            MenuTreeBuilder menuTreeBuilder,
            PermissionBasedMenuFilter filter,
            org.springframework.beans.factory.ObjectProvider<CacheManager> cacheManager
    ) {
        MenuProvider base = new DefaultMenuProvider(repository, menuTreeBuilder, filter);
        CacheManager cm = cacheManager.getIfAvailable();
        if (cm == null) {
            return base;
        }
        return new CachingMenuProvider(base, cm);
    }

    /**
     * Evicts the menu cache when menus, roles, grants or assignments change. Only present
     * when the kit's own caching provider is the {@link MenuProvider}; a consumer that
     * replaces the provider owns its own invalidation.
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(MenuProvider.class)
    public MenuCacheEvictionListener menuCacheEvictionListener(MenuProvider menuProvider) {
        return new MenuCacheEvictionListener(menuProvider);
    }
}
