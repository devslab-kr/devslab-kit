package kr.devslab.kit.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletException;
import java.util.concurrent.atomic.AtomicReference;
import kr.devslab.kit.core.id.TenantId;
import kr.devslab.kit.tenant.TenantContext;
import kr.devslab.kit.tenant.TenantContextHolder;
import kr.devslab.kit.tenant.core.DefaultTenantContextHolder;
import kr.devslab.kit.tenant.core.TenantContextFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The holder is populated for the request and always cleared afterwards. */
class TenantContextFilterTest {

    private final TenantContextHolder holder = new DefaultTenantContextHolder();

    @Test
    void bindsTheResolvedTenantForTheRequestAndClearsItAfterwards() throws Exception {
        TenantContextFilter filter =
                new TenantContextFilter(() -> TenantContext.of(TenantId.of("acme")), holder);
        AtomicReference<String> seenInside = new AtomicReference<>();

        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (request, response) ->
                seenInside.set(holder.current().map(context -> context.tenantId().value()).orElse("none")));

        assertThat(seenInside.get()).isEqualTo("acme");
        assertThat(holder.current()).isEmpty();
    }

    @Test
    void clearsTheHolderEvenWhenTheRequestFails() {
        TenantContextFilter filter =
                new TenantContextFilter(() -> TenantContext.of(TenantId.of("acme")), holder);

        assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(),
                (request, response) -> {
                    throw new ServletException("boom");
                })).isInstanceOf(ServletException.class);

        assertThat(holder.current()).isEmpty();
    }

    @Test
    void leavesTheHolderEmptyAndLetsTheRequestThroughWhenNoTenantCanBeResolved() throws Exception {
        holder.set(TenantContext.of(TenantId.of("left-over")));
        TenantContextFilter filter = new TenantContextFilter(() -> {
            throw new IllegalStateException("no tenant header");
        }, holder);
        AtomicReference<Boolean> reached = new AtomicReference<>(false);
        AtomicReference<Boolean> emptyInside = new AtomicReference<>(false);

        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (request, response) -> {
            reached.set(true);
            emptyInside.set(holder.current().isEmpty());
        });

        assertThat(reached.get()).isTrue();
        assertThat(emptyInside.get()).isTrue();
    }
}
