package com.raymond.payment_tracker.config;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.raymond.payment_tracker.security.AuthenticationRateLimitProperties;
import com.raymond.payment_tracker.security.AuthenticationRateLimiter;
import com.raymond.payment_tracker.security.AuthenticationRateLimitingFilter;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@Profile("!provision")
@EnableConfigurationProperties(AuthenticationRateLimitProperties.class)
public class SecurityConfiguration {

	@Bean
	Clock authenticationRateLimitClock() {
		return Clock.systemUTC();
	}

	@Bean
	AuthenticationRateLimiter authenticationRateLimiter(
			AuthenticationRateLimitProperties properties,
			Clock authenticationRateLimitClock) {
		return new AuthenticationRateLimiter(properties, authenticationRateLimitClock);
	}

	@Bean
	DaoAuthenticationProvider authenticationProvider(
			UserDetailsService userDetailsService,
			PasswordEncoder passwordEncoder) {
		DaoAuthenticationProvider authenticationProvider = new DaoAuthenticationProvider(userDetailsService);
		authenticationProvider.setPasswordEncoder(passwordEncoder);
		return authenticationProvider;
	}

	@Bean
	SecurityFilterChain applicationSecurity(
			HttpSecurity http,
			DaoAuthenticationProvider authenticationProvider,
			AuthenticationRateLimiter authenticationRateLimiter) throws Exception {
		http
				.authenticationProvider(authenticationProvider)
				.addFilterBefore(
						new AuthenticationRateLimitingFilter(authenticationRateLimiter),
						UsernamePasswordAuthenticationFilter.class)
				.authorizeHttpRequests(authorize -> authorize
						.requestMatchers(
								"/login",
								"/manifest.webmanifest",
								"/service-worker.js",
								"/offline.html",
								"/css/**",
								"/js/**",
								"/icons/**",
								"/favicon.ico")
						.permitAll()
						.anyRequest().authenticated())
				.formLogin(form -> form
						.loginPage("/login")
						.defaultSuccessUrl("/dashboard", false)
						.failureUrl("/login?error")
						.permitAll())
				.httpBasic(Customizer.withDefaults())
				.sessionManagement(session -> session
						.sessionFixation(sessionFixation -> sessionFixation.changeSessionId()))
				.logout(logout -> logout
						.logoutUrl("/logout")
						.invalidateHttpSession(true)
						.clearAuthentication(true)
						.deleteCookies("JSESSIONID")
						.logoutSuccessUrl("/login?logout")
						.permitAll());

		return http.build();
	}
}
