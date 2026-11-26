package cz.cvut.pmassistant.tenant.web;

import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import cz.cvut.pmassistant.api.ApiException;
import cz.cvut.pmassistant.tenant.CurrentUser;
import cz.cvut.pmassistant.tenant.WorkspaceAccessService;
import cz.cvut.pmassistant.tenant.WorkspaceRef;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Lets only the owner through to a handler whose path names a workspace ({@code /api/workspaces/{wid}...}): before
 * the handler runs, the workspace is opened for the signed-in user, and a missing or foreign one ends the request
 * with 404. A new handler under that path is covered without doing anything, so the check cannot be forgotten.
 * The handler gets the opened workspace as a {@link WorkspaceRef} parameter.
 */
class WorkspaceGuard implements HandlerInterceptor, HandlerMethodArgumentResolver {

	private static final String ATTRIBUTE = WorkspaceRef.class.getName();

	/** Asked for only when a request names a workspace, so web slices without workspaces need no such bean. */
	private final ObjectProvider<WorkspaceAccessService> access;

	WorkspaceGuard(ObjectProvider<WorkspaceAccessService> access) {
		this.access = access;
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		@SuppressWarnings("unchecked")
		Map<String, String> variables = (Map<String, String>) request
				.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
		String wid = variables == null ? null : variables.get("wid");
		if (wid != null) {
			CurrentUser user = CurrentUser.from(SecurityContextHolder.getContext().getAuthentication());
			request.setAttribute(ATTRIBUTE, access.getObject().requireOwned(parse(wid), user));
		}
		return true;
	}

	/** An id that is not even a UUID names no workspace either. */
	private static UUID parse(String wid) {
		try {
			return UUID.fromString(wid);
		}
		catch (IllegalArgumentException e) {
			throw ApiException.notFound("Workspace " + wid + " not found");
		}
	}

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return WorkspaceRef.class.equals(parameter.getParameterType());
	}

	@Override
	public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
			NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
		Object workspace = webRequest.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
		if (workspace == null) {
			throw new IllegalStateException(parameter.getMethod() + " asks for a WorkspaceRef but names no {wid}");
		}
		return workspace;
	}
}
