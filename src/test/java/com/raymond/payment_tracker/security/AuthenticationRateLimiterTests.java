package com.raymond.payment_tracker.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthenticationRateLimiterTests {

	private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
	private static final String SOURCE_IP = "192.0.2.10";

	@Test
	void limitsLoginRequestsPerIpAndReturnsRetryAfter() throws Exception {
		AuthenticationRateLimiter limiter = limiter(new MutableClock(START), 5, 30, 2, 10);
		AuthenticationRateLimitingFilter filter = new AuthenticationRateLimitingFilter(limiter);

		for (int attempt = 0; attempt < 5; attempt++) {
			MockHttpServletResponse response = filterRequest(
					filter, request("POST", "/login", SOURCE_IP)).response();
			assertEquals(200, response.getStatus());
		}

		FilterResult limited = filterRequest(filter, request("POST", "/login", SOURCE_IP));
		assertEquals(429, limited.response().getStatus());
		assertEquals("60", limited.response().getHeader(HttpHeaders.RETRY_AFTER));
		assertNull(limited.chain().getRequest());
	}

	@Test
	void limitsBasicAuthenticationButNotStaticAssetsOrSessionRequests() throws Exception {
		AuthenticationRateLimiter limiter = limiter(new MutableClock(START), 1, 30, 2, 10);
		AuthenticationRateLimitingFilter filter = new AuthenticationRateLimitingFilter(limiter);

		MockHttpServletRequest basicRequest = request("GET", "/actuator/health", SOURCE_IP);
		basicRequest.addHeader(HttpHeaders.AUTHORIZATION, "Basic dGVzdDp0ZXN0");
		assertEquals(200, filterRequest(filter, basicRequest).response().getStatus());

		MockHttpServletRequest repeatedBasicRequest = request("GET", "/actuator/health", SOURCE_IP);
		repeatedBasicRequest.addHeader(HttpHeaders.AUTHORIZATION, "Basic dGVzdDp0ZXN0");
		repeatedBasicRequest.addHeader("X-Forwarded-For", "198.51.100.27");
		FilterResult limited = filterRequest(filter, repeatedBasicRequest);
		assertEquals(429, limited.response().getStatus());
		assertEquals("60", limited.response().getHeader(HttpHeaders.RETRY_AFTER));

		MockHttpServletRequest staticRequest = request("GET", "/css/app.css", SOURCE_IP);
		assertEquals(200, filterRequest(filter, staticRequest).response().getStatus());

		MockHttpServletRequest sessionRequest = request("GET", "/dashboard", SOURCE_IP);
		sessionRequest.setRequestedSessionId("existing-session");
		assertEquals(200, filterRequest(filter, sessionRequest).response().getStatus());
	}

	@Test
	void enforcesGlobalLimitAcrossSourceIps() {
		AuthenticationRateLimiter limiter = limiter(new MutableClock(START), 5, 2, 2, 10);

		consume(limiter, "192.0.2.1");
		consume(limiter, "192.0.2.2");

		AuthenticationRateLimiter.Acquisition limited = limiter.tryAcquire("192.0.2.3");
		assertFalse(limited.allowed());
		assertEquals(Duration.ofMinutes(1), limited.retryAfter());
	}

	@Test
	void expiresIpAttemptsUsingTheInjectedClock() {
		MutableClock clock = new MutableClock(START);
		AuthenticationRateLimiter limiter = limiter(clock, 1, 10, 2, 10);

		consume(limiter, SOURCE_IP);
		assertFalse(limiter.tryAcquire(SOURCE_IP).allowed());

		clock.advance(Duration.ofMinutes(1));
		AuthenticationRateLimiter.Acquisition expired = limiter.tryAcquire(SOURCE_IP);
		assertTrue(expired.allowed());
		expired.permit().close();
	}

	@Test
	void expiresGlobalAttemptsUsingTheInjectedClock() {
		MutableClock clock = new MutableClock(START);
		AuthenticationRateLimiter limiter = limiter(clock, 5, 1, 2, 10);

		consume(limiter, "192.0.2.1");
		assertFalse(limiter.tryAcquire("192.0.2.2").allowed());

		clock.advance(Duration.ofMinutes(1));
		AuthenticationRateLimiter.Acquisition expired = limiter.tryAcquire("192.0.2.2");
		assertTrue(expired.allowed());
		expired.permit().close();
	}

	@Test
	void capsConcurrentAuthenticationRequestsAndReleasesPermits() {
		AuthenticationRateLimiter limiter = limiter(new MutableClock(START), 5, 30, 2, 10);

		AuthenticationRateLimiter.Acquisition first = limiter.tryAcquire(SOURCE_IP);
		AuthenticationRateLimiter.Acquisition second = limiter.tryAcquire(SOURCE_IP);
		AuthenticationRateLimiter.Acquisition third = limiter.tryAcquire(SOURCE_IP);

		assertTrue(first.allowed());
		assertTrue(second.allowed());
		assertFalse(third.allowed());
		assertEquals(Duration.ofSeconds(1), third.retryAfter());

		first.permit().close();
		AuthenticationRateLimiter.Acquisition afterRelease = limiter.tryAcquire(SOURCE_IP);
		assertTrue(afterRelease.allowed());
		first.permit().close();
		second.permit().close();
		afterRelease.permit().close();
	}

	@Test
	void concurrentCallersCannotExceedTheActiveRequestLimit() throws Exception {
		AuthenticationRateLimiter limiter = limiter(new MutableClock(START), 30, 30, 2, 10);
		int callerCount = 8;
		ExecutorService executor = Executors.newFixedThreadPool(callerCount);
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch acquired = new CountDownLatch(callerCount);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger successfulAcquisitions = new AtomicInteger();
		List<Future<?>> callers = new ArrayList<>();

		try {
			for (int index = 0; index < callerCount; index++) {
				callers.add(executor.submit(() -> {
					start.await();
					AuthenticationRateLimiter.Acquisition acquisition = limiter.tryAcquire(SOURCE_IP);
					if (acquisition.allowed()) {
						successfulAcquisitions.incrementAndGet();
					}
					acquired.countDown();
					release.await();
					if (acquisition.allowed()) {
						acquisition.permit().close();
					}
					return null;
				}));
			}

			start.countDown();
			assertTrue(acquired.await(5, TimeUnit.SECONDS));
			assertEquals(2, successfulAcquisitions.get());
		}
		finally {
			release.countDown();
			executor.shutdown();
		}

		for (Future<?> caller : callers) {
			caller.get(5, TimeUnit.SECONDS);
		}
	}

	@Test
	void rejectsNewIpsAtCapacityUntilAnIpWindowExpires() {
		MutableClock clock = new MutableClock(START);
		AuthenticationRateLimiter limiter = limiter(clock, 5, 30, 2, 1);

		consume(limiter, "192.0.2.1");
		AuthenticationRateLimiter.Acquisition atCapacity = limiter.tryAcquire("192.0.2.2");
		assertFalse(atCapacity.allowed());
		assertEquals(Duration.ofMinutes(1), atCapacity.retryAfter());

		clock.advance(Duration.ofMinutes(1));
		AuthenticationRateLimiter.Acquisition afterExpiry = limiter.tryAcquire("192.0.2.2");
		assertTrue(afterExpiry.allowed());
		afterExpiry.permit().close();
	}

	private AuthenticationRateLimiter limiter(
			Clock clock,
			int perIpAttempts,
			int globalAttempts,
			int maxConcurrentRequests,
			int maxTrackedIps) {
		AuthenticationRateLimitProperties properties = new AuthenticationRateLimitProperties(
				perIpAttempts,
				globalAttempts,
				Duration.ofMinutes(1),
				maxConcurrentRequests,
				maxTrackedIps);
		return new AuthenticationRateLimiter(properties, clock);
	}

	private void consume(AuthenticationRateLimiter limiter, String sourceIp) {
		AuthenticationRateLimiter.Acquisition acquisition = limiter.tryAcquire(sourceIp);
		assertTrue(acquisition.allowed());
		acquisition.permit().close();
	}

	private FilterResult filterRequest(AuthenticationRateLimitingFilter filter, MockHttpServletRequest request)
			throws IOException, ServletException {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();
		filter.doFilter(request, response, chain);
		return new FilterResult(response, chain);
	}

	private MockHttpServletRequest request(String method, String path, String sourceIp) {
		MockHttpServletRequest request = new MockHttpServletRequest(method, path);
		request.setServletPath(path);
		request.setRemoteAddr(sourceIp);
		return request;
	}

	private record FilterResult(MockHttpServletResponse response, MockFilterChain chain) {
	}

	private static final class MutableClock extends Clock {

		private Instant currentInstant;
		private final ZoneId zone;

		private MutableClock(Instant currentInstant) {
			this(currentInstant, ZoneId.of("UTC"));
		}

		private MutableClock(Instant currentInstant, ZoneId zone) {
			this.currentInstant = currentInstant;
			this.zone = zone;
		}

		@Override
		public ZoneId getZone() {
			return zone;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return new MutableClock(currentInstant, zone);
		}

		@Override
		public Instant instant() {
			return currentInstant;
		}

		private void advance(Duration duration) {
			currentInstant = currentInstant.plus(duration);
		}
	}
}
