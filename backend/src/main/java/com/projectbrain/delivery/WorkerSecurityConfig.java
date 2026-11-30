package com.projectbrain.delivery;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import com.projectbrain.identity.api.AccessTokenAuthentication;
import com.projectbrain.identity.api.AccessTokenResolver;
import com.projectbrain.identity.api.AccessTokenResolver.ResolvedToken;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/** /api/v1/worker accepts only an agent run's token, except claim, which takes a one-time ticket in its body. */
@Configuration
class WorkerSecurityConfig {

	private static final String UNAUTHORIZED_BODY = """
			{"title":"Unauthorized","status":401,"detail":"This worker cannot use this run."}""";

	@Bean
	@Order(2)
	SecurityFilterChain workerSecurityFilterChain(HttpSecurity http, AccessTokenResolver resolver) throws Exception {
		return http.securityMatcher("/api/v1/worker/**")
			.csrf(AbstractHttpConfigurer::disable)
			.cors(AbstractHttpConfigurer::disable)
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.addFilterBefore(new RunTokenFilter(resolver), AnonymousAuthenticationFilter.class)
			.authorizeHttpRequests(requests -> requests.requestMatchers("/api/v1/worker/claim")
				.permitAll()
				.anyRequest()
				.authenticated())
			.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint((request, response, exception) -> {
				response.setStatus(HttpStatus.UNAUTHORIZED.value());
				response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
				response.setCharacterEncoding(StandardCharsets.UTF_8);
				response.getWriter().write(UNAUTHORIZED_BODY);
			}))
			.build();
	}

	/** Signs in only agent run tokens. Personal tokens and anything else stay signed out. */
	private static final class RunTokenFilter extends OncePerRequestFilter {

		private static final String BEARER = "Bearer ";

		private final AccessTokenResolver resolver;

		RunTokenFilter(AccessTokenResolver resolver) {
			this.resolver = resolver;
		}

		@Override
		protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
				throws ServletException, IOException {
			String header = request.getHeader(HttpHeaders.AUTHORIZATION);
			Optional<ResolvedToken> token = header != null && header.startsWith(BEARER)
					? resolver.resolve(header.substring(BEARER.length()).strip()).filter(ResolvedToken::isAgentRun)
					: Optional.empty();
			if (token.isEmpty()) {
				chain.doFilter(request, response);
				return;
			}
			SecurityContext context = SecurityContextHolder.createEmptyContext();
			context.setAuthentication(new AccessTokenAuthentication(token.get()));
			SecurityContextHolder.setContext(context);
			try {
				chain.doFilter(request, response);
			}
			finally {
				SecurityContextHolder.clearContext();
			}
		}

	}

}
