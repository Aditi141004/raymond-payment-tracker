package com.raymond.payment_tracker.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.model.User;

@IntegrationTest
class UserRepositoryIntegrationTests {

	@Autowired
	private UserRepository userRepository;

	@Test
	void createsUserWithGeneratedIdAndDefaultTimestamps() {
		User user = userRepository.create(uniqueUsername(), syntheticPasswordHash());

		assertTrue(user.id() > 0);
		assertTrue(user.enabled());
		assertNotNull(user.createdAt());
		assertNotNull(user.updatedAt());
		assertEquals(user.createdAt(), user.updatedAt());
	}

	@Test
	void findsUsersByIdAndExactUsername() {
		String username = uniqueUsername();
		User created = userRepository.create(username, syntheticPasswordHash());

		assertEquals(created, userRepository.findById(created.id()).orElseThrow());
		assertEquals(created, userRepository.findByUsername(username).orElseThrow());
		assertTrue(userRepository.findByUsername(username.toUpperCase()).isEmpty());
	}

	@Test
	void returnsEmptyWhenUserDoesNotExist() {
		assertTrue(userRepository.findById(Long.MAX_VALUE).isEmpty());
		assertTrue(userRepository.findByUsername(uniqueUsername()).isEmpty());
	}

	@Test
	void rejectsDuplicateUsername() {
		String username = uniqueUsername();
		userRepository.create(username, syntheticPasswordHash());

		assertThrows(DataIntegrityViolationException.class,
				() -> userRepository.create(username, syntheticPasswordHash()));
	}

	private String uniqueUsername() {
		return "repository-test-" + UUID.randomUUID();
	}

	private String syntheticPasswordHash() {
		return "synthetic-hash-" + UUID.randomUUID();
	}
}
