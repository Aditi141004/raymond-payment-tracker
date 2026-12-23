package com.raymond.payment_tracker.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.raymond.payment_tracker.dto.ExcelImportHistoryResponse;
import com.raymond.payment_tracker.dto.ExcelImportDetailsResponse;
import com.raymond.payment_tracker.dto.ExcelImportRowResponse;
import com.raymond.payment_tracker.dto.ExcelImportSummaryResponse;
import com.raymond.payment_tracker.enums.ExcelImportRowStatus;
import com.raymond.payment_tracker.enums.ExcelImportStatus;
import com.raymond.payment_tracker.model.ExcelImport;

@Repository
public class ExcelImportRepository {

	private static final String IMPORT_COLUMNS =
			"i.id, i.department_code, i.original_filename, i.file_hash, i.status, i.total_rows, "
					+ "i.uploaded_by, i.created_at, i.completed_at";
	private static final RowMapper<ExcelImport> IMPORT_ROW_MAPPER = ExcelImportRepository::mapImport;
	private static final RowMapper<BillToInsert> BILL_TO_INSERT_MAPPER = (rs, rowNum) -> new BillToInsert(
			rs.getLong("id"),
			rs.getString("bill_doc"),
			rs.getString("department_code"),
			rs.getObject("doc_date", LocalDate.class),
			rs.getObject("due_date", LocalDate.class),
			rs.getBigDecimal("bill_amount"));

	private final JdbcClient jdbcClient;
	private final JdbcTemplate jdbcTemplate;

	public ExcelImportRepository(JdbcClient jdbcClient, JdbcTemplate jdbcTemplate) {
		this.jdbcClient = jdbcClient;
		this.jdbcTemplate = jdbcTemplate;
	}

	@Transactional
	public ExcelImport createStaged(
			String departmentCode,
			String originalFilename,
			String fileHash,
			long uploadedBy,
			String worksheetName,
			int headerRow,
			String columnMappings,
			List<StagedRow> rows) {
		String lockKey = departmentCode.length() + ":" + departmentCode + ":" + fileHash;
		jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
			try (PreparedStatement statement =
					connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
				statement.setString(1, lockKey);
				statement.execute();
			}
			return null;
		});
		boolean alreadyProcessed = jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM excel_imports "
						+ "WHERE department_code = :departmentCode AND file_hash = :fileHash "
						+ "AND status IN ('STAGED', 'PROCESSING', 'COMPLETED'))")
				.param("departmentCode", departmentCode)
				.param("fileHash", fileHash)
				.query(Boolean.class)
				.single();
		if (alreadyProcessed) {
			throw new DuplicateWorkbookException();
		}

		ExcelImport excelImport;
		try {
			excelImport = jdbcClient.sql("INSERT INTO excel_imports "
							+ "(department_code, original_filename, file_hash, total_rows, uploaded_by, "
							+ "worksheet_name, header_row, column_mappings) "
							+ "VALUES (:departmentCode, :filename, :fileHash, :totalRows, :uploadedBy, "
							+ ":worksheetName, :headerRow, CAST(:columnMappings AS jsonb)) "
							+ "RETURNING id, department_code, original_filename, file_hash, status, total_rows, "
							+ "uploaded_by, created_at, completed_at")
					.param("departmentCode", departmentCode)
					.param("filename", originalFilename)
					.param("fileHash", fileHash)
					.param("totalRows", rows.size())
					.param("uploadedBy", uploadedBy)
					.param("worksheetName", worksheetName)
					.param("headerRow", headerRow)
					.param("columnMappings", columnMappings)
					.query(IMPORT_ROW_MAPPER)
					.single();
			insertRows(excelImport.id(), rows);
			classifyExistingBills(excelImport.id());
		}
		catch (DataAccessException exception) {
			throw new ExcelImportStorageException(exception);
		}
		return excelImport;
	}

	@Transactional(readOnly = true)
	public ExcelImportHistoryResponse findHistory(int page, int size) {
		validatePagination(page, size);
		long total = jdbcClient.sql("SELECT COUNT(*) FROM excel_imports")
				.query(Long.class)
				.single();
		List<ExcelImportSummaryResponse> imports = jdbcClient.sql(summarySql()
						+ " GROUP BY i.id ORDER BY i.created_at DESC, i.id DESC LIMIT :limit OFFSET :offset")
				.param("limit", size)
				.param("offset", (long) page * size)
				.query(ExcelImportRepository::mapSummary)
				.list();
		return new ExcelImportHistoryResponse(imports, page, size, total, totalPages(total, size));
	}

	@Transactional(readOnly = true)
	public ExcelImportDetailsResponse findDetails(long importId, int page, int size) {
		validatePagination(page, size);
		ExcelImportSummaryResponse summary = findSummary(importId)
				.orElseThrow(ImportNotFoundException::new);
		long total = jdbcClient.sql("SELECT COUNT(*) FROM excel_import_rows WHERE import_id = :importId")
				.param("importId", importId)
				.query(Long.class)
				.single();
		List<ExcelImportRowResponse> rows = jdbcClient.sql(
						"SELECT row_number, source_bill_doc, source_doc_date, source_due_date, "
								+ "source_bill_amount, processing_status, error_code, error_message, bill_id "
								+ "FROM excel_import_rows WHERE import_id = :importId "
								+ "ORDER BY row_number ASC LIMIT :limit OFFSET :offset")
				.param("importId", importId)
				.param("limit", size)
				.param("offset", (long) page * size)
				.query(ExcelImportRepository::mapRowResponse)
				.list();
		return new ExcelImportDetailsResponse(summary, rows, page, size, total, totalPages(total, size));
	}

	@Transactional
	public ExcelImport lockImport(long importId) {
		return safely(() -> jdbcClient.sql("SELECT id, department_code, original_filename, file_hash, status, "
								+ "total_rows, uploaded_by, created_at, completed_at FROM excel_imports "
								+ "WHERE id = :importId FOR UPDATE")
				.param("importId", importId)
				.query(IMPORT_ROW_MAPPER)
				.optional()
				.orElseThrow(ImportNotFoundException::new));
	}

	@Transactional
	public void markProcessing(long importId) {
		int updated = safely(() -> jdbcClient.sql("UPDATE excel_imports SET status = 'PROCESSING' "
						+ "WHERE id = :importId AND status = 'STAGED'")
				.param("importId", importId)
				.update());
		if (updated != 1) {
			throw new InvalidImportStateException();
		}
	}

	@Transactional
	public void lockMatchingBills(long importId) {
		safely(() -> jdbcClient.sql("SELECT b.id FROM bills b "
								+ "JOIN excel_import_rows r ON r.source_bill_doc = b.bill_doc "
								+ "WHERE r.import_id = :importId "
								+ "AND r.processing_status IN ('STAGED', 'UNCHANGED', 'CONFLICT') "
								+ "ORDER BY b.id FOR UPDATE OF b")
				.param("importId", importId)
				.query(Long.class)
				.list());
	}

	@Transactional
	public void revalidateExistingBills(long importId) {
		safely(() -> jdbcClient.sql("UPDATE excel_import_rows r SET "
								+ "bill_id = b.id, "
								+ "processing_status = CASE WHEN b.department_code = i.department_code "
								+ "AND b.doc_date = r.source_doc_date AND b.due_date = r.source_due_date "
								+ "AND b.bill_amount = r.source_bill_amount THEN 'UNCHANGED' ELSE 'CONFLICT' END, "
								+ "error_code = CASE WHEN b.department_code = i.department_code "
								+ "AND b.doc_date = r.source_doc_date AND b.due_date = r.source_due_date "
								+ "AND b.bill_amount = r.source_bill_amount THEN NULL ELSE 'EXISTING_BILL_DIFFERS' END, "
								+ "error_message = CASE WHEN b.department_code = i.department_code "
								+ "AND b.doc_date = r.source_doc_date AND b.due_date = r.source_due_date "
								+ "AND b.bill_amount = r.source_bill_amount THEN NULL "
								+ "ELSE 'An existing bill has different department, dates, or amount.' END "
								+ "FROM bills b, excel_imports i "
								+ "WHERE i.id = r.import_id AND r.import_id = :importId "
								+ "AND r.processing_status IN ('STAGED', 'UNCHANGED', 'CONFLICT') "
								+ "AND b.bill_doc = r.source_bill_doc")
				.param("importId", importId)
				.update());
	}

	@Transactional(readOnly = true)
	public long countIssues(long importId) {
		return safely(() -> jdbcClient.sql("SELECT COUNT(*) FROM excel_import_rows "
								+ "WHERE import_id = :importId "
								+ "AND processing_status IN ('DUPLICATE', 'INVALID', 'CONFLICT')")
				.param("importId", importId)
				.query(Long.class)
				.single());
	}

	@Transactional
	public List<BillToInsert> insertNewBills(long importId) {
		return safely(() -> jdbcClient.sql("INSERT INTO bills "
								+ "(bill_doc, department_code, doc_date, due_date, bill_amount) "
								+ "SELECT r.source_bill_doc, i.department_code, r.source_doc_date, "
								+ "r.source_due_date, r.source_bill_amount "
								+ "FROM excel_import_rows r JOIN excel_imports i ON i.id = r.import_id "
								+ "WHERE r.import_id = :importId AND r.processing_status = 'STAGED' "
								+ "ORDER BY r.source_bill_doc ON CONFLICT (bill_doc) DO NOTHING "
								+ "RETURNING id, bill_doc, department_code, doc_date, due_date, bill_amount")
				.param("importId", importId)
				.query(BILL_TO_INSERT_MAPPER)
				.list());
	}

	@Transactional
	public void markInsertedRows(long importId, List<BillToInsert> insertedBills) {
		if (insertedBills.isEmpty()) {
			return;
		}
		List<Object[]> parameters = insertedBills.stream()
				.map(bill -> new Object[] {importId, bill.billDoc()})
				.toList();
		safely(() -> jdbcTemplate.batchUpdate(
				"UPDATE excel_import_rows r SET bill_id = b.id, processing_status = 'INSERTED', "
						+ "error_code = NULL, error_message = NULL "
						+ "FROM bills b WHERE r.import_id = ? AND r.source_bill_doc = ? "
						+ "AND r.processing_status = 'STAGED' AND b.bill_doc = r.source_bill_doc",
				parameters));
	}

	@Transactional
	public void completeImport(long importId) {
		int updated = safely(() -> jdbcClient.sql("UPDATE excel_imports SET status = 'COMPLETED', "
								+ "completed_at = CURRENT_TIMESTAMP "
								+ "WHERE id = :importId AND status = 'PROCESSING'")
				.param("importId", importId)
				.update());
		if (updated != 1) {
			throw new InvalidImportStateException();
		}
	}

	@Transactional
	public ExcelImport cancel(long importId) {
		ExcelImport current = lockImport(importId);
		if (current.status() != ExcelImportStatus.STAGED) {
			throw new InvalidImportStateException();
		}
		return safely(() -> jdbcClient.sql("UPDATE excel_imports SET status = 'CANCELLED' "
								+ "WHERE id = :importId AND status = 'STAGED' "
								+ "RETURNING id, department_code, original_filename, file_hash, status, total_rows, "
								+ "uploaded_by, created_at, completed_at")
				.param("importId", importId)
				.query(IMPORT_ROW_MAPPER)
				.optional()
				.orElseThrow(InvalidImportStateException::new));
	}

	private Optional<ExcelImportSummaryResponse> findSummary(long importId) {
		return jdbcClient.sql(summarySql() + " WHERE i.id = :importId GROUP BY i.id")
				.param("importId", importId)
				.query(ExcelImportRepository::mapSummary)
				.optional();
	}

	private String summarySql() {
		return "SELECT " + IMPORT_COLUMNS + ", "
				+ "COUNT(r.id) FILTER (WHERE r.processing_status = 'STAGED') AS staged_count, "
				+ "COUNT(r.id) FILTER (WHERE r.processing_status = 'INSERTED') AS inserted_count, "
				+ "COUNT(r.id) FILTER (WHERE r.processing_status = 'UNCHANGED') AS unchanged_count, "
				+ "COUNT(r.id) FILTER (WHERE r.processing_status = 'DUPLICATE') AS duplicate_count, "
				+ "COUNT(r.id) FILTER (WHERE r.processing_status = 'INVALID') AS invalid_count, "
				+ "COUNT(r.id) FILTER (WHERE r.processing_status = 'CONFLICT') AS conflict_count "
				+ "FROM excel_imports i LEFT JOIN excel_import_rows r ON r.import_id = i.id";
	}

	private void insertRows(long importId, List<StagedRow> rows) {
		if (rows.isEmpty()) {
			return;
		}
		List<Object[]> parameters = rows.stream()
				.map(row -> new Object[] {
						importId,
						row.rowNumber(),
						row.billDoc(),
						row.docDate(),
						row.dueDate(),
						row.amount(),
						row.status().name(),
						row.errorCode(),
						row.errorMessage()
				})
				.toList();
		jdbcTemplate.batchUpdate(
				"INSERT INTO excel_import_rows "
						+ "(import_id, row_number, source_bill_doc, source_doc_date, source_due_date, "
						+ "source_bill_amount, processing_status, error_code, error_message) "
						+ "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
				parameters);
	}

	private void classifyExistingBills(long importId) {
		jdbcClient.sql("UPDATE excel_import_rows r SET bill_id = b.id, "
						+ "processing_status = CASE WHEN b.department_code = i.department_code "
						+ "AND b.doc_date = r.source_doc_date AND b.due_date = r.source_due_date "
						+ "AND b.bill_amount = r.source_bill_amount THEN 'UNCHANGED' ELSE 'CONFLICT' END, "
						+ "error_code = CASE WHEN b.department_code = i.department_code "
						+ "AND b.doc_date = r.source_doc_date AND b.due_date = r.source_due_date "
						+ "AND b.bill_amount = r.source_bill_amount THEN NULL ELSE 'EXISTING_BILL_DIFFERS' END, "
						+ "error_message = CASE WHEN b.department_code = i.department_code "
						+ "AND b.doc_date = r.source_doc_date AND b.due_date = r.source_due_date "
						+ "AND b.bill_amount = r.source_bill_amount THEN NULL "
						+ "ELSE 'An existing bill has different department, dates, or amount.' END "
						+ "FROM bills b, excel_imports i "
						+ "WHERE i.id = r.import_id AND r.import_id = :importId "
						+ "AND r.processing_status = 'STAGED' AND b.bill_doc = r.source_bill_doc")
				.param("importId", importId)
				.update();
	}

	private static ExcelImport mapImport(ResultSet rs, int rowNumber) throws SQLException {
		return new ExcelImport(
				rs.getLong("id"),
				rs.getString("department_code"),
				rs.getString("original_filename"),
				rs.getString("file_hash"),
				ExcelImportStatus.valueOf(rs.getString("status")),
				rs.getInt("total_rows"),
				rs.getLong("uploaded_by"),
				rs.getObject("created_at", OffsetDateTime.class).toInstant(),
				toInstant(rs, "completed_at"));
	}

	private static ExcelImportSummaryResponse mapSummary(ResultSet rs, int rowNumber) throws SQLException {
		Map<String, Long> counts = new LinkedHashMap<>();
		counts.put("STAGED", rs.getLong("staged_count"));
		counts.put("INSERTED", rs.getLong("inserted_count"));
		counts.put("UNCHANGED", rs.getLong("unchanged_count"));
		counts.put("DUPLICATE", rs.getLong("duplicate_count"));
		counts.put("INVALID", rs.getLong("invalid_count"));
		counts.put("CONFLICT", rs.getLong("conflict_count"));
		return new ExcelImportSummaryResponse(
				rs.getLong("id"),
				rs.getString("department_code"),
				rs.getString("original_filename"),
				ExcelImportStatus.valueOf(rs.getString("status")),
				rs.getInt("total_rows"),
				rs.getObject("created_at", OffsetDateTime.class).toInstant(),
				toInstant(rs, "completed_at"),
				counts);
	}

	private static ExcelImportRowResponse mapRowResponse(ResultSet rs, int rowNumber) throws SQLException {
		return new ExcelImportRowResponse(
				rs.getInt("row_number"),
				rs.getString("source_bill_doc"),
				rs.getObject("source_doc_date", LocalDate.class),
				rs.getObject("source_due_date", LocalDate.class),
				rs.getBigDecimal("source_bill_amount"),
				ExcelImportRowStatus.valueOf(rs.getString("processing_status")),
				rs.getString("error_code"),
				rs.getString("error_message"),
				nullableLong(rs, "bill_id"));
	}

	private static Instant toInstant(ResultSet rs, String column) throws SQLException {
		OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private static Long nullableLong(ResultSet rs, String column) throws SQLException {
		long value = rs.getLong(column);
		return rs.wasNull() ? null : value;
	}

	private static void validatePagination(int page, int size) {
		if (page < 0 || size < 1 || size > 100 || (long) page * size > 100_000) {
			throw new IllegalArgumentException("Invalid import pagination.");
		}
	}

	private static long totalPages(long total, int size) {
		return total == 0 ? 0 : (total + size - 1) / size;
	}

	private static <T> T safely(java.util.function.Supplier<T> operation) {
		try {
			return operation.get();
		}
		catch (ExcelImportRepositoryException exception) {
			throw exception;
		}
		catch (DataAccessException exception) {
			throw new ExcelImportStorageException(exception);
		}
	}

	public record StagedRow(
			int rowNumber,
			String billDoc,
			LocalDate docDate,
			LocalDate dueDate,
			BigDecimal amount,
			ExcelImportRowStatus status,
			String errorCode,
			String errorMessage) {
	}

	public record BillToInsert(
			long id,
			String billDoc,
			String departmentCode,
			LocalDate docDate,
			LocalDate dueDate,
			BigDecimal amount) {
	}

	public static class ExcelImportRepositoryException extends RuntimeException {
		private ExcelImportRepositoryException(String message, Throwable cause) {
			super(message, cause);
		}

		private ExcelImportRepositoryException(String message) {
			super(message);
		}
	}

	public static final class ExcelImportStorageException extends ExcelImportRepositoryException {
		public ExcelImportStorageException(Throwable cause) {
			super("Unable to process the import.", cause);
		}
	}

	public static final class DuplicateWorkbookException extends ExcelImportRepositoryException {
		public DuplicateWorkbookException() {
			super("This workbook is already staged or completed for the selected department.");
		}
	}

	public static final class ImportNotFoundException extends ExcelImportRepositoryException {
		public ImportNotFoundException() {
			super("Import was not found.");
		}
	}

	public static final class InvalidImportStateException extends ExcelImportRepositoryException {
		public InvalidImportStateException() {
			super("The import is not in a state that permits this operation.");
		}
	}

}
