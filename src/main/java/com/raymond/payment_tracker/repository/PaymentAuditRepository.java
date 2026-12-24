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
public class PaymentAuditRepository {

	private final JdbcClient jdbcClient;
	private final ObjectMapper objectMapper;

	public PaymentAuditRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
		this.jdbcClient = jdbcClient;
		this.objectMapper = objectMapper;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void record(long paymentId, long billId, long actorId, String action, Map<String, Object> changes) {
		String serializedChanges;
		try {
			serializedChanges = objectMapper.writeValueAsString(changes);
		}
		catch (JacksonException exception) {
			throw new PaymentAuditPersistenceException(exception);
		}

		try {
			jdbcClient.sql("INSERT INTO payment_audit_events "
							+ "(payment_id, bill_id, actor_id, action, changes) "
							+ "VALUES (:paymentId, :billId, :actorId, :action, CAST(:changes AS jsonb))")
					.param("paymentId", paymentId)
					.param("billId", billId)
					.param("actorId", actorId)
					.param("action", action)
					.param("changes", serializedChanges)
					.update();
		}
		catch (DataAccessException exception) {
			throw new PaymentAuditPersistenceException(exception);
		}
	}

	public static final class PaymentAuditPersistenceException extends RuntimeException {
		private PaymentAuditPersistenceException(Throwable cause) {
			super("Unable to persist payment audit event.", cause);
		}
	}
}
