package com.raymond.payment_tracker.security;

import java.io.IOException;
import java.time.Duration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

public final class AuthenticationRateLimitingFilter extends OncePerRequestFilter {

	private static final String BASIC_SCHEME = "Basic ";

	private final AuthenticationRateLimiter rateLimiter;

	public AuthenticationRateLimitingFilter(AuthenticationRateLimiter rateLimiter) {
		this.rateLimiter = rateLimiter;
	}

	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		if (!isAuthenticationAttempt(request)) {
			filterChain.doFilter(request, response);
			return;
		}

		AuthenticationRateLimiter.Acquisition acquisition = rateLimiter.tryAcquire(request.getRemoteAddr());
		if (!acquisition.allowed()) {
			response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
			response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds(acquisition.retryAfter())));
			return;
		}

		try (AuthenticationRateLimiter.Permit ignored = acquisition.permit()) {
			filterChain.doFilter(request, response);
		}
	}

	private boolean isAuthenticationAttempt(HttpServletRequest request) {
		String path = request.getServletPath();
		if (path == null) {
			path = request.getRequestURI();
		}
		if ("POST".equalsIgnoreCase(request.getMethod()) && "/login".equals(path)) {
			return true;
		}

		String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
		return authorization != null
				&& authorization.regionMatches(true, 0, BASIC_SCHEME, 0, BASIC_SCHEME.length());
	}

	private long retryAfterSeconds(Duration retryAfter) {
		long seconds = retryAfter.getSeconds();
		if (retryAfter.getNano() > 0) {
			seconds++;
		}
		return Math.max(1, seconds);
	}
}
