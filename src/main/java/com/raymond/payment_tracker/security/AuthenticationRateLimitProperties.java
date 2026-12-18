package com.raymond.payment_tracker.security;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.security.authentication-rate-limit")
public record AuthenticationRateLimitProperties(
		int perIpAttempts,
		int globalAttempts,
		Duration window,
		int maxConcurrentRequests,
		int maxTrackedIps) {

	public AuthenticationRateLimitProperties {
		if (perIpAttempts < 1 || globalAttempts < 1 || window == null || window.isZero() || window.isNegative()
				|| maxConcurrentRequests < 1 || maxTrackedIps < 1) {
			throw new IllegalArgumentException("Authentication rate-limit settings must be positive");
		}
	}
}
