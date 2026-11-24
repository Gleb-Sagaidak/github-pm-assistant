package cz.cvut.pmassistant.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

import cz.cvut.pmassistant.tenant.web.SignInUserService;

/**
 * Skeleton configuration: the health endpoint is open, everything else requires a GitHub login. Signing in
 * creates or refreshes the team lead's {@code app_user}. Which workspaces a signed-in user may open is decided
 * by the workspace itself, not here.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SignInUserService signInUserService)
            throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2Login(login -> login
                        .userInfoEndpoint(userInfo -> userInfo.userService(signInUserService)));
        return http.build();
    }
}
