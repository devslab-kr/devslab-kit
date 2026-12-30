package kr.devslab.kit.autoconfigure;

import kr.devslab.kit.admin.PermissionDeniedExceptionHandler;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Import;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Registers the application-wide {@code PermissionDeniedException} to {@code 403} mapping.
 * Kept apart from {@link AdminApiWebAutoConfiguration} on purpose: it must stay active when
 * the admin API is switched off, because the exception comes from application controllers.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(DispatcherServlet.class)
@Import(PermissionDeniedExceptionHandler.class)
public class PermissionDeniedWebAutoConfiguration {
}
