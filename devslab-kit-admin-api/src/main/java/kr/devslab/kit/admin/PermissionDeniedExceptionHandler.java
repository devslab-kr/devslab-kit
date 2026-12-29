package kr.devslab.kit.admin;

import kr.devslab.kit.access.PermissionDeniedException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns a {@link PermissionDeniedException} thrown by <em>any</em> controller into
 * {@code 403 Forbidden}. {@code PermissionChecker.check(...)} is the documented way for an
 * application to guard its own endpoints, and {@link AdminApiExceptionHandler} only covers
 * the kit's own controllers, so without this a denied check in application code surfaced as
 * {@code 500}.
 *
 * <p>It handles this one exception type and nothing else, and sits at the lowest precedence:
 * an {@code @ExceptionHandler} in the controller itself, or in any advice the application
 * declares that matches the exception, is consulted first and wins.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class PermissionDeniedExceptionHandler {

    @ExceptionHandler(PermissionDeniedException.class)
    public ProblemDetail handleDenied(PermissionDeniedException ex) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        problem.setTitle("Forbidden");
        if (ex.getMessage() != null) {
            problem.setDetail(ex.getMessage());
        }
        return problem;
    }
}
