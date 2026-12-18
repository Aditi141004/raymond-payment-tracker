package com.raymond.payment_tracker.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.raymond.payment_tracker.model.User;

@Repository
public class UserRepository {

	private static final String USER_COLUMNS = "id, username, password_hash, enabled, created_at, updated_at";

	private static final RowMapper<User> USER_ROW_MAPPER = (resultSet, rowNumber) -> new User(
			resultSet.getLong("id"),
			resultSet.getString("username"),
			resultSet.getString("password_hash"),
			resultSet.getBoolean("enabled"),
			resultSet.getObject("created_at", OffsetDateTime.class).toInstant(),
			resultSet.getObject("updated_at", OffsetDateTime.class).toInstant());

	private final JdbcClient jdbcClient;

	public UserRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	public Optional<User> findById(long id) {
		return jdbcClient.sql("SELECT " + USER_COLUMNS + " FROM users WHERE id = :id")
				.param("id", id)
				.query(USER_ROW_MAPPER)
				.optional();
	}

	public Optional<User> findByUsername(String username) {
		return jdbcClient.sql("SELECT " + USER_COLUMNS + " FROM users WHERE username = :username")
				.param("username", username)
				.query(USER_ROW_MAPPER)
				.optional();
	}

	public User create(String username, String passwordHash) {
		return jdbcClient.sql("INSERT INTO users (username, password_hash) "
						+ "VALUES (:username, :passwordHash) RETURNING " + USER_COLUMNS)
				.param("username", username)
				.param("passwordHash", passwordHash)
				.query(USER_ROW_MAPPER)
				.single();
	}
}
