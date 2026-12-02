package com.projectbrain.billing;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/** Payment webhooks come from the gateway with no sign-in; the gateway implementation checks their signature. */
@Configuration
class WebhookSecurityConfig {

	@Bean
	@Order(3)
	SecurityFilterChain paymentWebhookSecurityFilterChain(HttpSecurity http) throws Exception {
		return http.securityMatcher("/api/v1/payments/webhooks/**")
			.csrf(AbstractHttpConfigurer::disable)
			.cors(AbstractHttpConfigurer::disable)
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
			.build();
	}

}
