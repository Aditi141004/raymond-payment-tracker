package com.raymond.payment_tracker.provisioning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import com.raymond.payment_tracker.config.TestPostgresConfiguration;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.UserRepository;
import com.raymond.payment_tracker.service.InitialUserProvisioningService;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestPostgresConfiguration.class)
class InitialUserProvisioningIntegrationTests {

	private static final String TEST_PASSWORD = "synthetic-provisioning-password-47";

	@Autowired
	private InitialUserProvisioningService provisioningService;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private ApplicationContext applicationContext;

	@BeforeEach
	void clearUsers() {
		jdbcTemplate.update("DELETE FROM users");
	}

	@AfterEach
	void removeUsers() {
		jdbcTemplate.update("DELETE FROM users");
	}

	@Test
	void provisionsFirstUserWithVerifiableArgon2Hash() {
		String username = uniqueUsername();
		String passwordHash = passwordEncoder.encode(TEST_PASSWORD);

		User provisionedUser = provisioningService.provisionFirstUser(username, passwordHash);

		assertTrue(provisionedUser.id() > 0);
		assertNotNull(provisionedUser.createdAt());
		User storedUser = userRepository.findByUsername(username).orElseThrow();
		assertEquals(passwordHash, storedUser.passwordHash());
		assertTrue(passwordEncoder.matches(TEST_PASSWORD, storedUser.passwordHash()));
	}

	@Test
	void rejectsRepeatedProvisioningAndPreservesTheExistingAccount() {
		String existingUsername = uniqueUsername();
		User existingUser = provisioningService.provisionFirstUser(
				existingUsername, passwordEncoder.encode(TEST_PASSWORD));

		assertThrows(IllegalStateException.class,
				() -> provisioningService.provisionFirstUser(
						uniqueUsername(), passwordEncoder.encode("another-synthetic-password-51")));

		assertEquals(existingUser, userRepository.findByUsername(existingUsername).orElseThrow());
		assertEquals(1, countUsers());
	}

	@Test
	void concurrentProvisioningAllowsOnlyOneAccount() throws Exception {
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);

		try {
			Future<Boolean> firstAttempt = executor.submit(() ->
					attemptAfterBarrier(ready, start, uniqueUsername()));
			Future<Boolean> secondAttempt = executor.submit(() ->
					attemptAfterBarrier(ready, start, uniqueUsername()));

			assertTrue(ready.await(5, TimeUnit.SECONDS));
			start.countDown();

			boolean firstSucceeded = firstAttempt.get(15, TimeUnit.SECONDS);
			boolean secondSucceeded = secondAttempt.get(15, TimeUnit.SECONDS);
			assertNotEquals(firstSucceeded, secondSucceeded);
			assertEquals(1, countUsers());
		}
		finally {
			start.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void normalApplicationModeDoesNotRegisterProvisioningCommand() {
		assertTrue(applicationContext.getBeansOfType(InitialUserProvisioningCommand.class).isEmpty());
		assertEquals(0, countUsers());
	}

	private boolean attemptAfterBarrier(
			CountDownLatch ready,
			CountDownLatch start,
			String username) throws InterruptedException {
		ready.countDown();
		if (!start.await(5, TimeUnit.SECONDS)) {
			throw new IllegalStateException("Concurrent provisioning test did not start.");
		}

		try {
			provisioningService.provisionFirstUser(username, passwordEncoder.encode(TEST_PASSWORD));
			return true;
		}
		catch (IllegalStateException expectedForConcurrentAttempt) {
			return false;
		}
	}

	private long countUsers() {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Long.class);
	}

	private String uniqueUsername() {
		return "provision-test-" + UUID.randomUUID();
	}
}
