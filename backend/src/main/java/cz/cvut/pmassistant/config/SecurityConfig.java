package cz.cvut.pmassistant.config;

import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.filter.OncePerRequestFilter;

import cz.cvut.pmassistant.tenant.web.SignInUserService;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Who may open what. The API ({@code /api/**}) and the page GitHub returns to after an installation need a GitHub
 * login; the health endpoint is open. The pages and files of the web UI are open too: they hold no data, and the
 * UI asks the API who is signed in.
 * <p>
 * A request to the API without a login is answered {@code 401}, not redirected to GitHub, because the UI decides
 * itself what to show. The session is a cookie. The CSRF token travels in the cookie {@code XSRF-TOKEN}, which the
 * UI reads and sends back in the header {@code X-XSRF-TOKEN} on every change. Which workspaces a signed-in user may
 * open is decided by the workspace itself, not here.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

	private static final String GITHUB_SIGN_IN = "/oauth2/authorization/github";

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, SignInUserService signInUserService,
			@Value("${app.web.frontend-url:}") String frontendUrl) throws Exception {
		SavedRequestAwareAuthenticationSuccessHandler afterSignIn = new SavedRequestAwareAuthenticationSuccessHandler();
		afterSignIn.setDefaultTargetUrl(frontendUrl.strip().replaceAll("/+$", "") + "/");

		http
				.authorizeHttpRequests(auth -> auth
						.requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
						.requestMatchers("/api/**", "/github/setup").authenticated()
						.anyRequest().permitAll())
				.exceptionHandling(errors -> errors
						.defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
								SecurityConfig::isApiRequest)
						.defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint(GITHUB_SIGN_IN),
								request -> !isApiRequest(request)))
				.csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
						// The token is sent as it is: the API answers JSON only, so there is nothing to mask it for.
						.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
				.addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class)
				.oauth2Login(login -> login
						.userInfoEndpoint(userInfo -> userInfo.userService(signInUserService))
						.successHandler(afterSignIn))
				.logout(logout -> logout.logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler()));
		return http.build();
	}

	private static boolean isApiRequest(HttpServletRequest request) {
		return request.getRequestURI().startsWith(request.getContextPath() + "/api/");
	}

	/** Spring writes the CSRF cookie only when the token is read, so read it on every request. */
	private static final class CsrfCookieFilter extends OncePerRequestFilter {

		@Override
		protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
				throws ServletException, IOException {
			CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
			if (token != null) {
				token.getToken();
			}
			chain.doFilter(request, response);
		}
	}
}
