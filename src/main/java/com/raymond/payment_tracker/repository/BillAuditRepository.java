package com.raymond.payment_tracker.repository;

import java.util.Map;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class BillAuditRepository {

	private final JdbcClient jdbcClient;
	private final JdbcTemplate jdbcTemplate;
	private final ObjectMapper objectMapper;

	public BillAuditRepository(JdbcClient jdbcClient, JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
		this.jdbcClient = jdbcClient;
		this.jdbcTemplate = jdbcTemplate;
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

	@Transactional(propagation = Propagation.MANDATORY)
	public void recordBatch(List<AuditEvent> events) {
		if (events.isEmpty()) {
			return;
		}
		List<Object[]> parameters = new ArrayList<>(events.size());
		try {
			for (AuditEvent event : events) {
				parameters.add(new Object[] {
						event.billId(),
						event.actorUsername(),
						event.action(),
						objectMapper.writeValueAsString(event.changes())
				});
			}
		}
		catch (JacksonException exception) {
			throw new AuditPersistenceException("Unable to serialize bill audit events.", exception);
		}
		try {
			jdbcTemplate.batchUpdate(
					"INSERT INTO bill_audit_events (bill_id, actor_username, action, changes) "
							+ "VALUES (?, ?, ?, CAST(? AS jsonb))",
					parameters);
		}
		catch (DataAccessException exception) {
			throw new AuditPersistenceException("Unable to persist bill audit events.", exception);
		}
	}

	public record AuditEvent(long billId, String actorUsername, String action, Map<String, Object> changes) {
	}

	public static final class AuditPersistenceException extends RuntimeException {
		private AuditPersistenceException(String message, Throwable cause) {
			super(message, cause);
		}
	}
}
