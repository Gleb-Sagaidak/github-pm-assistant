package cz.cvut.pmassistant.tenant.web;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import cz.cvut.pmassistant.tenant.WorkspaceAccessService;

/**
 * Web wiring of the tenant package: the {@code CurrentUser} and {@code WorkspaceRef} controller arguments, and the
 * owner check in front of every handler under {@code /api/workspaces/{wid}}.
 */
@Configuration(proxyBeanMethods = false)
public class TenantWebConfig implements WebMvcConfigurer {

	private final WorkspaceGuard workspaceGuard;

	TenantWebConfig(ObjectProvider<WorkspaceAccessService> access) {
		this.workspaceGuard = new WorkspaceGuard(access);
	}

	@Override
	public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
		resolvers.add(new CurrentUserArgumentResolver());
		resolvers.add(workspaceGuard);
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(workspaceGuard).addPathPatterns("/api/workspaces/**");
	}
}
