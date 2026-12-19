package com.raymond.payment_tracker.service;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.UserRepository;

@Service
public class InitialUserProvisioningService {

	private final JdbcClient jdbcClient;
	private final UserRepository userRepository;

	public InitialUserProvisioningService(JdbcClient jdbcClient, UserRepository userRepository) {
		this.jdbcClient = jdbcClient;
		this.userRepository = userRepository;
	}

	@Transactional
	public User provisionFirstUser(String username, String passwordHash) {
		jdbcClient.sql("LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE").update();

		long existingUsers = jdbcClient.sql("SELECT COUNT(*) FROM users")
				.query(Long.class)
				.single();
		if (existingUsers != 0) {
			throw new IllegalStateException("Provisioning is only allowed when no users exist.");
		}

		return userRepository.create(username, passwordHash);
	}
}
