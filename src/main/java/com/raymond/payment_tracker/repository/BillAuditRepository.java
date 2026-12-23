package com.raymond.payment_tracker.repository;

import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class BillAuditRepository {

	private final JdbcClient jdbcClient;
	private final ObjectMapper objectMapper;

	public BillAuditRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
		this.jdbcClient = jdbcClient;
		this.objectMapper = objectMapper;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void record(long billId, String actorUsername, String action, Map<String, Object> changes) {
		String serializedChanges;
		try {
			serializedChanges = objectMapper.writeValueAsString(changes);
		}
		catch (JacksonException exception) {
			throw new AuditPersistenceException("Unable to serialize bill audit event.", exception);
		}

		try {
			jdbcClient.sql("INSERT INTO bill_audit_events "
							+ "(bill_id, actor_username, action, changes) "
							+ "VALUES (:billId, :actorUsername, :action, CAST(:changes AS jsonb))")
					.param("billId", billId)
					.param("actorUsername", actorUsername)
					.param("action", action)
					.param("changes", serializedChanges)
					.update();
		}
		catch (DataAccessException exception) {
			throw new AuditPersistenceException("Unable to persist bill audit event.", exception);
		}
	}

	public static final class AuditPersistenceException extends RuntimeException {
		private AuditPersistenceException(String message, Throwable cause) {
			super(message, cause);
		}
	}
}
