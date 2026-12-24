package com.raymond.payment_tracker.config;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CsrfFilter;

import com.raymond.payment_tracker.security.AuthenticationRateLimitProperties;
import com.raymond.payment_tracker.security.AuthenticationRateLimiter;
import com.raymond.payment_tracker.security.AuthenticationRateLimitingFilter;
import com.raymond.payment_tracker.security.ApiRequestBoundaryFilter;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@Profile("!provision")
@EnableConfigurationProperties(AuthenticationRateLimitProperties.class)
@EnableMethodSecurity
public class SecurityConfiguration {

	@Bean
	Clock authenticationRateLimitClock() {
		return Clock.systemUTC();
	}

	@Bean
	AuthenticationRateLimiter authenticationRateLimiter(
			AuthenticationRateLimitProperties properties,
			@Qualifier("authenticationRateLimitClock") Clock authenticationRateLimitClock) {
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
		RequestMatcher apiMatcher = ApiRequestBoundaryFilter::isApiRequest;
		AuthenticationEntryPoint apiAuthenticationEntryPoint = (request, response, exception) ->
				ApiRequestBoundaryFilter.writeError(
						response, HttpStatus.UNAUTHORIZED, "unauthorized", "Authentication is required.");
		AccessDeniedHandler fallbackAccessDeniedHandler = new AccessDeniedHandlerImpl();
		AccessDeniedHandler apiAccessDeniedHandler = (request, response, exception) -> {
			if (apiMatcher.matches(request)) {
				ApiRequestBoundaryFilter.writeError(
						response, HttpStatus.FORBIDDEN, "forbidden", "You are not authorized to perform this action.");
			}
			else {
				fallbackAccessDeniedHandler.handle(request, response, exception);
			}
		};

		http
				.authenticationProvider(authenticationProvider)
				.addFilterBefore(
						new AuthenticationRateLimitingFilter(authenticationRateLimiter),
						UsernamePasswordAuthenticationFilter.class)
				.addFilterAfter(new ApiRequestBoundaryFilter(), AuthorizationFilter.class)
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
						.requestMatchers("/api/bills", "/api/bills/**").hasRole("USER")
						.requestMatchers("/api/payments", "/api/payments/**").hasRole("USER")
						.requestMatchers("/api/excel-imports", "/api/excel-imports/**").hasRole("USER")
						.requestMatchers(
								"/api/dashboard",
								"/api/dashboard/**")
						.hasRole("USER")
						.anyRequest().authenticated())
				.exceptionHandling(exceptionHandling -> exceptionHandling
						.defaultAuthenticationEntryPointFor(apiAuthenticationEntryPoint, apiMatcher)
						.accessDeniedHandler(apiAccessDeniedHandler))
				.csrf(csrf -> csrf.withObjectPostProcessor(new ObjectPostProcessor<CsrfFilter>() {
					@Override
					public <O extends CsrfFilter> O postProcess(O filter) {
						filter.setAccessDeniedHandler(apiAccessDeniedHandler);
						return filter;
					}
				}))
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
