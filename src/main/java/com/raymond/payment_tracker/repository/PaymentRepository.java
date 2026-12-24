package com.raymond.payment_tracker.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.raymond.payment_tracker.model.Payment;

@Repository
public class PaymentRepository {

	private static final int MAX_PAGE_SIZE = 100;
	private static final long MAX_PAGE_OFFSET = 100_000;
	private static final String PAYMENT_COLUMNS = "id, bill_id, amount, payment_date, reference_number, remarks, "
			+ "recorded_by, created_at, updated_at, voided_at, voided_by, void_reason";
	private static final RowMapper<Payment> PAYMENT_ROW_MAPPER = PaymentRepository::mapPayment;
	private static final String JOINED_PAYMENT_COLUMNS = "p.id, p.bill_id, p.amount, p.payment_date, "
			+ "p.reference_number, p.remarks, p.recorded_by, p.created_at, p.updated_at, "
			+ "p.voided_at, p.voided_by, p.void_reason, b.bill_doc, b.department_code";

	private final JdbcClient jdbcClient;

	public PaymentRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Transactional
	public void lockIdempotencyKey(long actorId, String idempotencyKey) {
		String lockKey = actorId + ":" + idempotencyKey;
		safely("Unable to coordinate payment request.", () -> jdbcClient.sql(
						"SELECT pg_advisory_xact_lock(hashtextextended(:lockKey, 0)) IS NULL")
				.param("lockKey", lockKey)
				.query(Boolean.class)
				.single());
	}

	@Transactional(readOnly = true)
	public Optional<IdempotentPayment> findByIdempotencyKey(long actorId, String idempotencyKey) {
		return safely("Unable to retrieve payment request.", () -> jdbcClient.sql(
						"SELECT " + PAYMENT_COLUMNS + ", request_fingerprint FROM payments "
								+ "WHERE recorded_by = :actorId AND idempotency_key = :idempotencyKey")
				.param("actorId", actorId)
				.param("idempotencyKey", idempotencyKey)
				.query((resultSet, rowNumber) -> new IdempotentPayment(
						mapPayment(resultSet, rowNumber),
						resultSet.getString("request_fingerprint")))
				.optional());
	}

	@Transactional
	public Payment create(
			long billId,
			BigDecimal amount,
			LocalDate paymentDate,
			String referenceNumber,
			String remarks,
			long actorId,
			String idempotencyKey,
			String requestFingerprint) {
		return safely("Unable to record payment.", () -> jdbcClient.sql(
						"INSERT INTO payments "
								+ "(bill_id, amount, payment_date, reference_number, remarks, recorded_by, "
								+ "idempotency_key, request_fingerprint) "
								+ "VALUES (:billId, :amount, :paymentDate, :referenceNumber, :remarks, :actorId, "
								+ ":idempotencyKey, :requestFingerprint) RETURNING " + PAYMENT_COLUMNS)
				.param("billId", billId)
				.param("amount", amount)
				.param("paymentDate", paymentDate)
				.param("referenceNumber", referenceNumber)
				.param("remarks", remarks)
				.param("actorId", actorId)
				.param("idempotencyKey", idempotencyKey)
				.param("requestFingerprint", requestFingerprint)
				.query(PAYMENT_ROW_MAPPER)
				.single());
	}

	@Transactional(readOnly = true)
	public Optional<Payment> findById(long id) {
		requireId(id);
		return safely("Unable to retrieve payment.", () -> jdbcClient.sql(
						"SELECT " + PAYMENT_COLUMNS + " FROM payments WHERE id = :id")
				.param("id", id)
				.query(PAYMENT_ROW_MAPPER)
				.optional());
	}

	@Transactional
	public Payment lockById(long id) {
		requireId(id);
		return safely("Unable to lock payment.", () -> jdbcClient.sql(
						"SELECT " + PAYMENT_COLUMNS + " FROM payments WHERE id = :id FOR UPDATE")
				.param("id", id)
				.query(PAYMENT_ROW_MAPPER)
				.optional()
				.orElseThrow(PaymentNotFoundException::new));
	}

	@Transactional
	public Payment voidPayment(long id, long actorId, String reason) {
		requireId(id);
		return safely("Unable to void payment.", () -> jdbcClient.sql(
						"UPDATE payments SET "
								+ "voided_at = GREATEST(CURRENT_TIMESTAMP, updated_at + INTERVAL '1 microsecond'), "
								+ "voided_by = :actorId, void_reason = :reason, "
								+ "updated_at = GREATEST(CURRENT_TIMESTAMP, updated_at + INTERVAL '1 microsecond') "
								+ "WHERE id = :id AND voided_at IS NULL RETURNING " + PAYMENT_COLUMNS)
				.param("id", id)
				.param("actorId", actorId)
				.param("reason", reason)
				.query(PAYMENT_ROW_MAPPER)
				.optional()
				.orElseThrow(PaymentAlreadyVoidedException::new));
	}

	@Transactional(readOnly = true)
	public BigDecimal effectiveAmountPaid(long billId) {
		requireId(billId);
		return safely("Unable to calculate bill payments.", () -> jdbcClient.sql(
						"SELECT COALESCE(" + PaymentLedgerSql.activeAmountSum("payments") + ", 0::numeric) "
								+ "FROM payments WHERE bill_id = :billId")
				.param("billId", billId)
				.query(BigDecimal.class)
				.single());
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public PaymentPage findPage(int pageNumber, int pageSize, Long billId, boolean includeVoided) {
		validatePagination(pageNumber, pageSize);
		if (billId != null) {
			requireId(billId);
		}
		long offset = (long) pageNumber * pageSize;
		List<String> predicates = new ArrayList<>();
		Map<String, Object> parameters = new java.util.LinkedHashMap<>();
		if (billId != null) {
			predicates.add("p.bill_id = :billId");
			parameters.put("billId", billId);
		}
		if (!includeVoided) {
			predicates.add("p.voided_at IS NULL");
		}
		String where = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);
		List<PaymentItem> items = safely("Unable to retrieve payment history.", () -> bind(jdbcClient.sql(
						"SELECT " + JOINED_PAYMENT_COLUMNS + " FROM payments p "
								+ "JOIN bills b ON b.id = p.bill_id" + where
								+ " ORDER BY p.payment_date DESC, p.id DESC LIMIT :limit OFFSET :offset"), parameters)
				.param("limit", pageSize)
				.param("offset", offset)
				.query(PaymentRepository::mapPaymentItem)
				.list());
		long totalElements = safely("Unable to count payment history.", () -> bind(jdbcClient.sql(
						"SELECT COUNT(*) FROM payments p" + where), parameters)
				.query(Long.class)
				.single());
		return new PaymentPage(items, pageNumber, pageSize, totalElements);
	}

	@Transactional(readOnly = true)
	public Optional<PaymentItem> findItemById(long id) {
		requireId(id);
		return safely("Unable to retrieve payment.", () -> jdbcClient.sql(
						"SELECT " + JOINED_PAYMENT_COLUMNS + " FROM payments p "
								+ "JOIN bills b ON b.id = p.bill_id WHERE p.id = :id")
				.param("id", id)
				.query(PaymentRepository::mapPaymentItem)
				.optional());
	}

	private static void validatePagination(int pageNumber, int pageSize) {
		if (pageNumber < 0 || pageSize < 1 || pageSize > MAX_PAGE_SIZE
				|| (long) pageNumber * pageSize > MAX_PAGE_OFFSET) {
			throw new IllegalArgumentException("Invalid payment pagination.");
		}
	}

	private static JdbcClient.StatementSpec bind(
			JdbcClient.StatementSpec statement,
			Map<String, Object> parameters) {
		parameters.forEach(statement::param);
		return statement;
	}

	private static Payment mapPayment(ResultSet resultSet, int rowNumber) throws SQLException {
		return new Payment(
				resultSet.getLong("id"),
				resultSet.getLong("bill_id"),
				resultSet.getBigDecimal("amount"),
				resultSet.getObject("payment_date", LocalDate.class),
				resultSet.getString("reference_number"),
				resultSet.getString("remarks"),
				resultSet.getLong("recorded_by"),
				toInstant(resultSet, "created_at"),
				toInstant(resultSet, "updated_at"),
				toInstant(resultSet, "voided_at"),
				resultSet.getObject("voided_by", Long.class),
				resultSet.getString("void_reason"));
	}

	private static PaymentItem mapPaymentItem(ResultSet resultSet, int rowNumber) throws SQLException {
		return new PaymentItem(
				mapPayment(resultSet, rowNumber),
				resultSet.getString("bill_doc"),
				resultSet.getString("department_code"));
	}

	private static Instant toInstant(ResultSet resultSet, String column) throws SQLException {
		OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private static void requireId(long id) {
		if (id <= 0) {
			throw new IllegalArgumentException("Payment and bill IDs must be positive.");
		}
	}

	private <T> T safely(String message, Supplier<T> operation) {
		try {
			return operation.get();
		}
		catch (DataAccessException exception) {
			throw new PaymentRepositoryException(message, exception);
		}
	}

	public record PaymentItem(Payment payment, String billDoc, String departmentCode) {
	}

	public record IdempotentPayment(Payment payment, String requestFingerprint) {
	}

	public record PaymentPage(List<PaymentItem> items, int pageNumber, int pageSize, long totalElements) {
		public PaymentPage {
			items = List.copyOf(items);
		}

		public long totalPages() {
			return totalElements == 0 ? 0 : (totalElements + pageSize - 1) / pageSize;
		}
	}

	public static class PaymentRepositoryException extends RuntimeException {
		private PaymentRepositoryException(String message, Throwable cause) {
			super(message, cause);
		}
	}

	public static final class PaymentNotFoundException extends PaymentRepositoryException {
		public PaymentNotFoundException() {
			super("Payment does not exist.", null);
		}
	}

	public static final class PaymentAlreadyVoidedException extends PaymentRepositoryException {
		public PaymentAlreadyVoidedException() {
			super("Payment has already been voided.", null);
		}
	}
}
