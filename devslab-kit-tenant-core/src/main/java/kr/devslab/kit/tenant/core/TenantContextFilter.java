package kr.devslab.kit.tenant.core;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import kr.devslab.kit.tenant.TenantContextHolder;
import kr.devslab.kit.tenant.TenantResolver;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Binds the tenant that the configured {@link TenantResolver} resolves for a request to the
 * {@link TenantContextHolder} for the duration of that request, and clears it afterwards so
 * a pooled thread never carries one request's tenant into the next.
 *
 * <p>When the resolver cannot resolve a tenant (it throws), the holder is left empty and the
 * request continues: code that needs a tenant then fails on its own {@code current()} check
 * instead of every request, including ones that never touch tenant data, being rejected here.
 *
 * <p>Ordered just before Spring Security's filter chain and after Spring's request-context
 * filter, which the built-in resolvers read the request from. A request authenticated with a
 * kit-issued token then has the holder set to the token's tenant by the kit's authentication
 * filter, which takes precedence over what was resolved here.
 */
public class TenantContextFilter extends OncePerRequestFilter implements Ordered {

    /** Spring Security's chain is registered at -100 and the request-context filter at -105. */
    public static final int ORDER = -101;

    private final TenantResolver resolver;
    private final TenantContextHolder holder;

    public TenantContextFilter(TenantResolver resolver, TenantContextHolder holder) {
        this.resolver = resolver;
        this.holder = holder;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            try {
                holder.set(resolver.resolve());
            } catch (RuntimeException ex) {
                holder.clear();
                if (logger.isDebugEnabled()) {
                    logger.debug("No tenant resolved for " + request.getRequestURI() + ": " + ex.getMessage());
                }
            }
            chain.doFilter(request, response);
        } finally {
            holder.clear();
        }
    }
}
