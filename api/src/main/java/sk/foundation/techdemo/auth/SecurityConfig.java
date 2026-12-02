package sk.foundation.techdemo.auth;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.RegisterSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Session-based security for the JSON API and SPA.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

	private static final String[] PUBLIC_PATHS = {
		"/api/auth/login",
		"/api/auth/csrf",
		"/api/auth/password-reset/**",
		"/actuator/health",
		"/actuator/health/**",
		"/swagger-ui/**",
		"/swagger-ui.html",
		"/v3/api-docs/**",
	};

	// Registry role name (without the ROLE_ prefix that hasRole adds automatically). The full
	// per-endpoint matrix (contract x-required-roles) is enforced by method-level @PreAuthorize
	// on the registry controllers; only infra paths are matched here.
	private static final String SUPERVISOR = Role.SUPERVISOR.name();

	// Defense-in-depth CSP for API-origin responses (error pages, and swagger-ui outside prod).
	// The SPA is served from its own origin and ships its own CSP, so this does not govern it.
	// script-src is 'self' only (no unsafe-eval/inline script — the prod bundle is eval-free,
	// SEC-13); 'unsafe-inline' is permitted for styles only, which swagger-ui and Bootstrap need.
	private static final String CSP_POLICY = String.join("; ",
		"default-src 'self'",
		"script-src 'self'",
		"style-src 'self' 'unsafe-inline'",
		"img-src 'self' data:",
		"font-src 'self' data:",
		"connect-src 'self'",
		"object-src 'none'",
		"base-uri 'self'",
		"form-action 'self'",
		"frame-ancestors 'none'");

	@Bean
	public PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
		return configuration.getAuthenticationManager();
	}

	/** Tracks live sessions per user, so that a password reset can expire them (in memory, one instance). */
	@Bean
	public SessionRegistry sessionRegistry() {
		return new SessionRegistryImpl();
	}

	/** Removes destroyed sessions from the {@link SessionRegistry}. */
	@Bean
	public static HttpSessionEventPublisher httpSessionEventPublisher() {
		return new HttpSessionEventPublisher();
	}

	/** Login rotates the session ID (fixation defence) and registers the new session. */
	@Bean
	public SessionAuthenticationStrategy sessionAuthenticationStrategy(SessionRegistry sessionRegistry) {
		return new CompositeSessionAuthenticationStrategy(List.of(
				new ChangeSessionIdAuthenticationStrategy(),
				new RegisterSessionAuthenticationStrategy(sessionRegistry)));
	}

	/**
	 * Credentialed CORS is restricted to explicitly configured SPA origins.
	 */
	@Bean
	public CorsConfigurationSource corsConfigurationSource(
			@org.springframework.beans.factory.annotation.Value("${app.security.allowed-origins}")
			List<String> allowedOrigins) {
		CorsConfiguration config = new CorsConfiguration();
		config.setAllowedOrigins(allowedOrigins);
		config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
		config.setAllowedHeaders(List.of("Content-Type", "X-XSRF-TOKEN", "Cache-Control", "Pragma", "Expires",
				"X-Access-Purpose", "X-Request-Id", "traceparent"));
		// The SPA reads the trace ID of a failed call and shows it in the error dialog.
		config.setExposedHeaders(List.of("traceparent"));
		config.setAllowCredentials(true);
		config.setMaxAge(3600L);
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", config);
		return source;
	}

	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http, SessionRegistry sessionRegistry)
			throws Exception {
		CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
		// The SPA must read this cookie (double-submit), so it cannot be HttpOnly. SameSite=Lax matches
		// the session cookie (server.servlet.session.cookie.same-site); the ZAP scan flagged its absence.
		csrfTokenRepository.setCookieCustomizer(cookie -> cookie.sameSite("Lax"));
		CsrfTokenRequestAttributeHandler csrfTokenRequestHandler = new CsrfTokenRequestAttributeHandler();
		http
				.cors(Customizer.withDefaults())
				.csrf(csrf -> csrf
						.csrfTokenRepository(csrfTokenRepository)
						.csrfTokenRequestHandler(csrfTokenRequestHandler))
				.authorizeHttpRequests(auth -> auth
						.requestMatchers(PUBLIC_PATHS).permitAll()
						// Per-operation registry authorization is enforced by @PreAuthorize on the
						// controllers (contract x-required-roles). Only infra paths are matched here.
						.requestMatchers("/actuator/**").hasRole(SUPERVISOR)
						// The SPA (index.html, bundle, client-side routes) is public: it holds no data and
						// asks the API, which stays authenticated, for everything.
						.requestMatchers(SecurityConfig::isSpaRequest).permitAll()
						.anyRequest().authenticated())
				.sessionManagement(session -> session
						.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
						// No session limit; the registry lets a password reset expire all sessions.
						// An expired session gets 401, like an anonymous request.
						.maximumSessions(-1)
						.sessionRegistry(sessionRegistry)
						.expiredSessionStrategy(event -> event.getResponse()
								.sendError(HttpStatus.UNAUTHORIZED.value())))
				.exceptionHandling(handling -> handling
						.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
				.headers(headers -> headers
						// HSTS for one year on HTTPS requests. Behind the edge the request counts as HTTPS
						// through X-Forwarded-Proto (server.forward-headers-strategy in the azure profile).
						.httpStrictTransportSecurity(hsts -> hsts
								.maxAgeInSeconds(31_536_000)
								.includeSubDomains(true))
						.frameOptions(frame -> frame.deny())
						.contentSecurityPolicy(csp -> csp.policyDirectives(CSP_POLICY))
						.referrerPolicy(referrer -> referrer
								.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
						.permissionsPolicyHeader(policy -> policy
								.policy("camera=(), geolocation=(), microphone=()")));
		return http.build();
	}

	/** A GET outside the server paths: a static SPA file or a client-side route. */
	static boolean isSpaRequest(HttpServletRequest request) {
		String path = request.getRequestURI().substring(request.getContextPath().length());
		return HttpMethod.GET.matches(request.getMethod())
				&& !path.startsWith("/api/") && !path.equals("/api")
				&& !path.startsWith("/actuator") && !path.startsWith("/v3/") && !path.startsWith("/swagger-ui");
	}
}
