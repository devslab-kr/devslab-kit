package kr.devslab.kit.admin.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import kr.devslab.kit.access.core.repository.JpaPlatformPermissionRepository;
import kr.devslab.kit.identity.AuthTokenService;
import kr.devslab.kit.identity.CurrentUser;
import kr.devslab.kit.identity.VerifiedAuthToken;
import kr.devslab.kit.identity.core.service.TokenAccountVerifier;
import kr.devslab.kit.tenant.TenantContext;
import kr.devslab.kit.tenant.TenantContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates admin-API requests from a Bearer JWT and populates the Spring
 * Security context with the caller's roles <em>and effective permissions</em>, so
 * {@link AdminSecurityConfig}'s {@code hasAuthority("admin.*")} rules enforce real RBAC.
 *
 * <p>Permissions are resolved <strong>per request</strong> from the database
 * ({@link JpaPlatformPermissionRepository#findCodesForUserId} — the same effective-grant
 * query, spanning direct role grants and group→role grants, that {@code PermissionChecker}
 * uses) rather than read from the token. That keeps the JWT small and, more importantly,
 * makes a permission grant/revocation take effect on the very next request instead of
 * lingering until the token expires.
 *
 * <p>The account itself is checked per request too ({@link TokenAccountVerifier}): a token
 * stops working as soon as its account is deleted, locked by an administrator, disabled, or
 * has its password changed or reset. Together that is two indexed queries per authenticated request.
 *
 * <p>For an authenticated request the user's tenant is also bound to the
 * {@link TenantContextHolder} until the request completes.
 *
 * <ul>
 *   <li>roles → {@code ROLE_<code>} authorities (for any role-based rules a consumer adds);</li>
 *   <li>permissions → the raw {@code admin.x.y} code as the authority, matched by
 *       {@code hasAuthority(...)} in the admin security chain.</li>
 * </ul>
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String AUTH_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final AuthTokenService tokenService;
    private final JpaPlatformPermissionRepository permissionRepository;
    private final TokenAccountVerifier accountVerifier;
    private final TenantContextHolder tenantContextHolder;

    /**
     * @param accountVerifier     checks, on every request, that the account behind the token
     *                            still exists, is active, is not locked by an administrator and
     *                            has not changed its password since the token was issued; required
     * @param tenantContextHolder receives the authenticated user's tenant for the duration of
     *                            the request; may be {@code null} when the tenant module is off
     */
    public JwtAuthenticationFilter(AuthTokenService tokenService,
                                   JpaPlatformPermissionRepository permissionRepository,
                                   TokenAccountVerifier accountVerifier,
                                   TenantContextHolder tenantContextHolder) {
        this.tokenService = tokenService;
        this.permissionRepository = permissionRepository;
        this.accountVerifier = Objects.requireNonNull(accountVerifier, "accountVerifier");
        this.tenantContextHolder = tenantContextHolder;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        CurrentUser authenticated = null;
        String header = request.getHeader(AUTH_HEADER);
        if (header != null && header.startsWith(BEARER_PREFIX)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            // A valid signature only proves what was true at issue time. The account is
            // looked up on every request (one primary-key query); a token whose account is
            // gone, locked by an administrator, not active, or has changed its password since is ignored, which
            // leaves the request unauthenticated and the security chain answers 401.
            VerifiedAuthToken verified = tokenService.verify(token).orElse(null);
            if (verified != null && accountVerifier.isUsable(verified.user().id(), verified.issuedAt())) {
                authenticated = verified.user();
                authenticate(authenticated, request);
            }
        }
        if (authenticated == null || tenantContextHolder == null) {
            chain.doFilter(request, response);
            return;
        }
        // The signed-in user's tenant is the tenant of the request, whatever a header or
        // host name resolved to earlier in the chain.
        Optional<TenantContext> previous = tenantContextHolder.current();
        tenantContextHolder.set(TenantContext.of(authenticated.tenantId()));
        try {
            chain.doFilter(request, response);
        } finally {
            if (previous.isPresent()) {
                tenantContextHolder.set(previous.get());
            } else {
                tenantContextHolder.clear();
            }
        }
    }

    private void authenticate(CurrentUser user, HttpServletRequest request) {
        List<SimpleGrantedAuthority> authorities = new ArrayList<>();
        for (String role : user.roles()) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
        }
        for (String permission : permissionRepository.findCodesForUserId(user.id().value())) {
            authorities.add(new SimpleGrantedAuthority(permission));
        }
        var auth = new UsernamePasswordAuthenticationToken(user, null, authorities);
        auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
