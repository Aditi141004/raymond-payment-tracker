package com.raymond.payment_tracker.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public final class AuthenticationRateLimiter {

	private final AuthenticationRateLimitProperties properties;
	private final Clock clock;
	private final Deque<Instant> globalAttempts = new ArrayDeque<>();
	private final Map<String, IpWindow> attemptsByIp = new HashMap<>();
	private final PriorityQueue<IpExpiry> ipExpiries = new PriorityQueue<>(
			(left, right) -> left.expiresAt().compareTo(right.expiresAt()));
	private int concurrentRequests;

	public AuthenticationRateLimiter(AuthenticationRateLimitProperties properties, Clock clock) {
		this.properties = Objects.requireNonNull(properties);
		this.clock = Objects.requireNonNull(clock);
	}

	public synchronized Acquisition tryAcquire(String sourceIp) {
		Objects.requireNonNull(sourceIp);
		Instant now = clock.instant();
		purgeExpired(now);

		if (globalAttempts.size() >= properties.globalAttempts()) {
			return rejected(retryAfter(now, globalAttempts.peekFirst()));
		}

		IpWindow ipWindow = attemptsByIp.get(sourceIp);
		if (ipWindow != null) {
			purgeExpired(ipWindow.attempts(), now);
			if (ipWindow.attempts().isEmpty()) {
				attemptsByIp.remove(sourceIp);
				ipWindow = null;
			}
		}
		if (ipWindow != null && ipWindow.attempts().size() >= properties.perIpAttempts()) {
			return rejected(retryAfter(now, ipWindow.attempts().peekFirst()));
		}

		if (ipWindow == null && attemptsByIp.size() >= properties.maxTrackedIps()) {
			globalAttempts.addLast(now);
			return rejected(remainingUntil(now, earliestIpExpiry()));
		}

		if (ipWindow == null) {
			ipWindow = new IpWindow();
			attemptsByIp.put(sourceIp, ipWindow);
		}
		ipWindow.attempts().addLast(now);
		globalAttempts.addLast(now);
		scheduleIpExpiry(sourceIp, ipWindow, now.plus(properties.window()));

		if (concurrentRequests >= properties.maxConcurrentRequests()) {
			return rejected(Duration.ofSeconds(1));
		}

		concurrentRequests++;
		return new Acquisition(new Permit(this), Duration.ZERO);
	}

	private void purgeExpired(Instant now) {
		purgeExpired(globalAttempts, now);
		while (!ipExpiries.isEmpty() && !ipExpiries.peek().expiresAt().isAfter(now)) {
			IpExpiry expiry = ipExpiries.remove();
			IpWindow current = attemptsByIp.get(expiry.sourceIp());
			if (current != null && current.generation() == expiry.generation()) {
				attemptsByIp.remove(expiry.sourceIp());
			}
		}
	}

	private void purgeExpired(Deque<Instant> attempts, Instant now) {
		Instant cutoff = now.minus(properties.window());
		while (!attempts.isEmpty() && !attempts.peekFirst().isAfter(cutoff)) {
			attempts.removeFirst();
		}
	}

	private void scheduleIpExpiry(String sourceIp, IpWindow ipWindow, Instant expiresAt) {
		long generation = ipWindow.nextGeneration();
		ipExpiries.add(new IpExpiry(sourceIp, expiresAt, generation));
	}

	private Instant earliestIpExpiry() {
		while (!ipExpiries.isEmpty()) {
			IpExpiry expiry = ipExpiries.peek();
			IpWindow current = attemptsByIp.get(expiry.sourceIp());
			if (current != null && current.generation() == expiry.generation()) {
				return expiry.expiresAt();
			}
			ipExpiries.remove();
		}
		throw new IllegalStateException("No expiry exists for tracked authentication attempts");
	}

	private Duration retryAfter(Instant now, Instant oldestAttempt) {
		return remainingUntil(now, oldestAttempt.plus(properties.window()));
	}

	private Duration remainingUntil(Instant now, Instant retryAt) {
		Duration remaining = Duration.between(now, retryAt);
		return remaining.isNegative() || remaining.isZero() ? Duration.ofSeconds(1) : remaining;
	}

	private Acquisition rejected(Duration retryAfter) {
		return new Acquisition(null, retryAfter);
	}

	private synchronized void release() {
		if (concurrentRequests < 1) {
			throw new IllegalStateException("No authentication request is currently active");
		}
		concurrentRequests--;
	}

	public record Acquisition(Permit permit, Duration retryAfter) {
		public boolean allowed() {
			return permit != null;
		}
	}

	public static final class Permit implements AutoCloseable {

		private final AuthenticationRateLimiter limiter;
		private final AtomicBoolean closed = new AtomicBoolean();

		private Permit(AuthenticationRateLimiter limiter) {
			this.limiter = limiter;
		}

		@Override
		public void close() {
			if (closed.compareAndSet(false, true)) {
				limiter.release();
			}
		}
	}

	private static final class IpWindow {

		private final Deque<Instant> attempts = new ArrayDeque<>();
		private long generation;

		private Deque<Instant> attempts() {
			return attempts;
		}

		private long generation() {
			return generation;
		}

		private long nextGeneration() {
			return ++generation;
		}
	}

	private record IpExpiry(String sourceIp, Instant expiresAt, long generation) {
	}
}
