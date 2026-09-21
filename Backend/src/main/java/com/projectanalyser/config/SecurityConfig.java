package com.projectanalyser.config;

import com.projectanalyser.user.GithubOAuth2UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.util.matcher.RequestMatcher;

@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    /**
     * Declared as a lambda rather than AntPathRequestMatcher/PathPatternRequestMatcher:
     * RequestMatcher is a functional interface, so this stays correct across
     * Spring Security versions that have shuffled those implementations around.
     */
    private static final RequestMatcher API_REQUESTS =
            request -> request.getRequestURI().startsWith("/api/");

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http,
                                    GithubOAuth2UserService userService,
                                    AppProperties appProperties) throws Exception {

        if (appProperties.authDisabled()) {
            return openChain(http);
        }

        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health/**", "/api/csrf", "/error").permitAll()
                .requestMatchers("/api/**").authenticated()
                .anyRequest().permitAll())
            // Session cookie auth needs CSRF protection. withHttpOnlyFalse lets the
            // SPA read the XSRF-TOKEN cookie and echo it back in the X-XSRF-TOKEN header.
            .csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse()))
            // Unauthenticated XHR should get a 401, not a 302 to GitHub, which the
            // browser would follow into an opaque CORS failure.
            .exceptionHandling(ex -> ex.defaultAuthenticationEntryPointFor(
                    new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), API_REQUESTS))
            .oauth2Login(oauth -> oauth
                .userInfoEndpoint(info -> info.userService(userService))
                .defaultSuccessUrl(appProperties.frontendUrl(), true)
                // Both targets are absolute SPA URLs, which matters more than it
                // looks: the OAuth callback arrives through the dev proxy, so a
                // relative target gets absolutised against the backend's own
                // host and the browser lands on an API server that serves no
                // pages. Without this, declining consent on GitHub returns a
                // raw 404 problem-detail document.
                .failureUrl(appProperties.frontendUrl() + "login?error"))
            .logout(logout -> logout
                .logoutUrl("/api/logout")
                .logoutSuccessHandler((req, res, authn) -> res.setStatus(HttpStatus.NO_CONTENT.value())));

        return http.build();
    }

    /**
     * Everything open, for working on the features instead of on the login flow.
     *
     * <p>CSRF goes too. It exists to stop another origin riding an ambient
     * session cookie, and with no session there is nothing to ride - keeping it
     * on would only add a way for this mode to fail, which defeats the point of
     * having it.
     *
     * <p>The warning is deliberately hard to miss. A misconfiguration that
     * quietly grants everyone access looks identical to everything working,
     * which is the worst property a security setting can have, so this one
     * announces itself on every single startup.
     */
    private SecurityFilterChain openChain(HttpSecurity http) throws Exception {
        log.warn("""

                ******************************************************************
                * AUTHENTICATION IS DISABLED (app.auth-mode=none).                *
                * Every request is served as the local developer account, and     *
                * CSRF protection is off. Do not expose this port to a network.   *
                * Set app.auth-mode=github to restore GitHub sign-in.             *
                ******************************************************************
                """);

        http
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .csrf(csrf -> csrf.disable())
            // Kept so the SPA's sign-out button gets a clean 204 rather than a
            // 404 on a route that silently stopped existing.
            .logout(logout -> logout
                .logoutUrl("/api/logout")
                .logoutSuccessHandler((req, res, authn) -> res.setStatus(HttpStatus.NO_CONTENT.value())));

        return http.build();
    }
}
