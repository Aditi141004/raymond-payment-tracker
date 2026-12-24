package com.raymond.payment_tracker.database;

import java.math.BigDecimal;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.raymond.payment_tracker.config.IntegrationTest;

@IntegrationTest
class DatabaseSchemaIntegrationTests {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private Flyway flyway;

	private final List<Long> createdUserIds = new ArrayList<>();
	private final List<Long> createdBillIds = new ArrayList<>();
	private final List<Long> createdImportIds = new ArrayList<>();

	@AfterEach
	void cleanSyntheticRows() {
		for (Long importId : createdImportIds) {
			jdbcTemplate.update("DELETE FROM excel_import_rows WHERE import_id = ?", importId);
			jdbcTemplate.update("DELETE FROM excel_imports WHERE id = ?", importId);
		}
		for (Long billId : createdBillIds) {
			jdbcTemplate.update("DELETE FROM payments WHERE bill_id = ?", billId);
			jdbcTemplate.update("DELETE FROM bills WHERE id = ?", billId);
		}
		for (Long userId : createdUserIds) {
			jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
		}
		createdImportIds.clear();
		createdBillIds.clear();
		createdUserIds.clear();
	}

	@Test
	void appliesAllEightSchemaMigrations() {
		assertEquals("8", flyway.info().current().getVersion().getVersion());
		assertEquals(8, flyway.info().applied().length);
		assertEquals("users",
				jdbcTemplate.queryForObject("SELECT to_regclass('public.users')::text", String.class));
		assertEquals("bill_audit_events",
				jdbcTemplate.queryForObject("SELECT to_regclass('public.bill_audit_events')::text", String.class));
		assertEquals("payment_audit_events",
				jdbcTemplate.queryForObject("SELECT to_regclass('public.payment_audit_events')::text", String.class));
	}

	@Test
	void enforcesUsernameAndBillDocumentUniqueness() {
		String username = uniqueValue("username");
		insertUser(username);
		assertThrows(DataIntegrityViolationException.class, () -> insertUser(username));

		String billDoc = uniqueValue("bill");
		insertBill(billDoc, uniqueValue("department"));
		assertThrows(DataIntegrityViolationException.class,
				() -> insertBill(billDoc, uniqueValue("department")));
	}

	@Test
	void preservesLeadingZerosInBillAndDepartmentCodes() {
		long billId = insertBill("000045", "0007");
		assertEquals("000045",
				jdbcTemplate.queryForObject("SELECT bill_doc FROM bills WHERE id = ?", String.class, billId));
		assertEquals("0007",
				jdbcTemplate.queryForObject("SELECT department_code FROM bills WHERE id = ?", String.class, billId));

		long userId = insertUser(uniqueValue("user"));
		long importId = jdbcTemplate.queryForObject(
				"INSERT INTO excel_imports "
						+ "(department_code, original_filename, file_hash, total_rows, uploaded_by) "
						+ "VALUES ('0007', 'sample.xlsx', ?, 0, ?) RETURNING id",
				Long.class, "b".repeat(64), userId);
		createdImportIds.add(importId);
		assertEquals("0007", jdbcTemplate.queryForObject(
				"SELECT department_code FROM excel_imports WHERE id = ?", String.class, importId));
	}

	@Test
	void rejectsMissingForeignKeyReferences() {
		long userId = insertUser(uniqueValue("user"));
		long billId = insertBill(uniqueValue("bill"), uniqueValue("department"));
		long importId = insertImport(userId, "STAGED");

		assertThrows(DataIntegrityViolationException.class,
				() -> insertPayment(Long.MAX_VALUE, userId));
		assertThrows(DataIntegrityViolationException.class,
				() -> insertPayment(billId, Long.MAX_VALUE));
		assertThrows(DataIntegrityViolationException.class,
				() -> insertImport(Long.MAX_VALUE, "STAGED"));
		assertThrows(DataIntegrityViolationException.class,
				() -> insertRow(Long.MAX_VALUE, 1, null, null, "STAGED"));
		assertThrows(DataIntegrityViolationException.class,
				() -> insertRow(importId, 1, null, Long.MAX_VALUE, "STAGED"));
	}

	@Test
	void requiresBillAndPaymentAmountsToBePositiveAndFinite() {
		assertInvalidBillAmount("0");
		assertInvalidBillAmount("-1.00");
		assertInvalidBillAmount("'NaN'::NUMERIC");
		assertInvalidBillAmount("'Infinity'::NUMERIC");

		long userId = insertUser(uniqueValue("user"));
		long billId = insertBill(uniqueValue("bill"), uniqueValue("department"));
		assertThrows(DataIntegrityViolationException.class, () -> insertPaymentWithAmount(billId, userId, "0"));
		assertThrows(DataIntegrityViolationException.class, () -> insertPaymentWithAmount(billId, userId, "-1.00"));
		assertThrows(DataIntegrityViolationException.class,
				() -> insertPaymentWithAmount(billId, userId, "'NaN'::NUMERIC"));
		assertThrows(DataIntegrityViolationException.class,
				() -> insertPaymentWithAmount(billId, userId, "'Infinity'::NUMERIC"));
	}

	@Test
	void requiresCompletePaymentVoidAndIdempotencyMetadata() {
		long userId = insertUser(uniqueValue("user"));
		long billId = insertBill(uniqueValue("bill"), uniqueValue("department"));
		String key = uniqueValue("idempotency");
		String fingerprint = "a".repeat(64);
		jdbcTemplate.update(
				"INSERT INTO payments "
						+ "(bill_id, amount, payment_date, recorded_by, idempotency_key, request_fingerprint) "
						+ "VALUES (?, 1.00, DATE '2026-01-02', ?, ?, ?)",
				billId, userId, key, fingerprint);
		assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
				"INSERT INTO payments "
						+ "(bill_id, amount, payment_date, recorded_by, idempotency_key, request_fingerprint) "
						+ "VALUES (?, 1.00, DATE '2026-01-02', ?, ?, ?)",
				billId, userId, key, fingerprint));
		assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
				"INSERT INTO payments "
						+ "(bill_id, amount, payment_date, recorded_by, voided_at, voided_by, void_reason) "
						+ "VALUES (?, 1.00, DATE '2026-01-02', ?, CURRENT_TIMESTAMP, ?, '  ')",
				billId, userId, userId));
		assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
				"INSERT INTO payments "
						+ "(bill_id, amount, payment_date, recorded_by, idempotency_key, request_fingerprint) "
						+ "VALUES (?, 1.00, DATE '2026-01-02', ?, ?, ?)",
				billId, userId, uniqueValue("idempotency"), "z".repeat(64)));
	}

	@Test
	void restrictsImportStatusesToAllowedValues() {
		long userId = insertUser(uniqueValue("user"));
		String[] importStatuses = {"STAGED", "PROCESSING", "COMPLETED", "FAILED", "CANCELLED"};
		for (String status : importStatuses) {
			long importId = insertImport(userId, status);
			assertTrue(importId > 0);
		}
		assertThrows(DataIntegrityViolationException.class, () -> insertImport(userId, "UNKNOWN"));

		long importId = insertImport(userId, "STAGED");
		String[] rowStatuses = {"STAGED", "INSERTED", "UNCHANGED", "DUPLICATE", "INVALID", "CONFLICT"};
		int rowNumber = 1;
		for (String status : rowStatuses) {
			assertTrue(insertRow(importId, rowNumber++, null, null, status) > 0);
		}
		int invalidRowNumber = rowNumber;
		assertThrows(DataIntegrityViolationException.class,
				() -> insertRow(importId, invalidRowNumber, null, null, "UNKNOWN"));
	}

	private void assertInvalidBillAmount(String amountExpression) {
		String sql = "INSERT INTO bills (bill_doc, department_code, doc_date, due_date, bill_amount) "
				+ "VALUES (?, ?, DATE '2026-01-01', DATE '2026-01-31', " + amountExpression + ")";
		assertThrows(DataIntegrityViolationException.class,
				() -> jdbcTemplate.update(sql, uniqueValue("bill"), uniqueValue("department")));
	}

	private long insertUser(String username) {
		long userId = jdbcTemplate.queryForObject(
				"INSERT INTO users (username, password_hash) VALUES (?, 'test-hash') RETURNING id",
				Long.class, username);
		createdUserIds.add(userId);
		return userId;
	}

	private long insertBill(String billDoc, String departmentCode) {
		long billId = jdbcTemplate.queryForObject(
				"INSERT INTO bills (bill_doc, department_code, doc_date, due_date, bill_amount) "
						+ "VALUES (?, ?, DATE '2026-01-01', DATE '2026-01-31', 10.00) RETURNING id",
				Long.class, billDoc, departmentCode);
		createdBillIds.add(billId);
		return billId;
	}

	private long insertPayment(long billId, long recordedBy) {
		return insertPaymentWithAmount(billId, recordedBy, "10.00");
	}

	private long insertPaymentWithAmount(long billId, long recordedBy, String amountExpression) {
		return jdbcTemplate.queryForObject(
				"INSERT INTO payments (bill_id, amount, payment_date, recorded_by) "
						+ "VALUES (?, " + amountExpression + ", DATE '2026-01-02', ?) RETURNING id",
				Long.class, billId, recordedBy);
	}

	private long insertImport(long uploadedBy, String status) {
		long importId = jdbcTemplate.queryForObject(
				"INSERT INTO excel_imports "
						+ "(department_code, original_filename, file_hash, status, total_rows, uploaded_by) "
						+ "VALUES (?, 'sample.xlsx', ?, ?, 0, ?) RETURNING id",
				Long.class, uniqueValue("department"), "a".repeat(64), status, uploadedBy);
		createdImportIds.add(importId);
		return importId;
	}

	private long insertRow(long importId, int rowNumber, String sourceBillDoc, Long billId, String status) {
		boolean requiresStagedData = List.of("STAGED", "INSERTED", "UNCHANGED", "CONFLICT").contains(status);
		String billDoc = requiresStagedData && sourceBillDoc == null
				? uniqueValue("import-row-bill")
				: sourceBillDoc;
		return jdbcTemplate.queryForObject(
				"INSERT INTO excel_import_rows "
						+ "(import_id, row_number, source_bill_doc, bill_id, processing_status, "
						+ "source_doc_date, source_due_date, source_bill_amount) "
						+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
				Long.class,
				importId,
				rowNumber,
				billDoc,
				billId,
				status,
				requiresStagedData ? LocalDate.of(2026, 1, 1) : null,
				requiresStagedData ? LocalDate.of(2026, 1, 31) : null,
				requiresStagedData ? new BigDecimal("10.00") : null);
	}

	private String uniqueValue(String prefix) {
		return prefix + "-" + UUID.randomUUID();
	}
}
