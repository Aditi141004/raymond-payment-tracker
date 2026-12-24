package com.raymond.payment_tracker.repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.ZoneOffset;
import com.raymond.payment_tracker.enums.DashboardDateBasis;

import com.raymond.payment_tracker.enums.DueStatus;
import com.raymond.payment_tracker.enums.PaymentStatus;
import com.raymond.payment_tracker.model.Bill;

@Repository
public class BillRepository {

	public static final int DEFAULT_PAGE_SIZE = 25;
	public static final int MAX_PAGE_SIZE = 100;
	public static final int MAX_SEARCH_LENGTH = 100;

	private static final long MAX_PAGE_OFFSET = 100_000;
	private static final String BILL_COLUMNS =
			"id, bill_doc, department_code, doc_date, due_date, bill_amount, remarks, "
					+ "archived_at, created_at, updated_at";

	private static final RowMapper<Bill> BILL_ROW_MAPPER = BillRepository::mapBill;
	private static final RowMapper<BillListItem> BILL_LIST_ROW_MAPPER = (resultSet, rowNumber) -> new BillListItem(
			mapBill(resultSet, rowNumber),
			resultSet.getBigDecimal("amount_paid"),
			resultSet.getBigDecimal("outstanding_amount"),
			PaymentStatus.valueOf(resultSet.getString("payment_status")),
			DueStatus.valueOf(resultSet.getString("due_status")),
			resultSet.getLong("icd"));

	private static final Map<String, String> SORT_COLUMNS = Map.ofEntries(
			Map.entry("id", "id"),
			Map.entry("billDoc", "bill_doc"),
			Map.entry("departmentCode", "department_code"),
			Map.entry("docDate", "doc_date"),
			Map.entry("dueDate", "due_date"),
			Map.entry("billAmount", "bill_amount"),
			Map.entry("amountPaid", "amount_paid"),
			Map.entry("outstandingAmount", "outstanding_amount"),
			Map.entry("paymentStatus", "payment_status"),
			Map.entry("dueStatus", "due_status"),
			Map.entry("icd", "icd"),
			Map.entry("createdAt", "created_at"),
			Map.entry("updatedAt", "updated_at"));

	private final JdbcClient jdbcClient;

	public BillRepository(JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
	}

	@Transactional(readOnly = true)
	public Optional<Bill> findById(long id) {
		requireId(id);
		return safely("Unable to retrieve bill.", () -> jdbcClient.sql(
						"SELECT " + BILL_COLUMNS + " FROM bills WHERE id = :id")
				.param("id", id)
				.query(BILL_ROW_MAPPER)
				.optional());
	}

	@Transactional(readOnly = true)
	public Optional<BillListItem> findListItemById(long id, LocalDate businessDate) {
		requireId(id);
		if (businessDate == null) {
			throw new IllegalArgumentException("Business date is required.");
		}
		Query query = buildSummaryQuery(new BillFilters(null, null, null, null, true), businessDate, id);
		return safely("Unable to retrieve bill.", () -> bind(
						jdbcClient.sql(query.sql()
								+ " SELECT " + LIST_COLUMNS + " FROM bill_summaries WHERE id = :billId"),
						query.parameters())
				.param("billId", id)
				.query(BILL_LIST_ROW_MAPPER)
				.optional());
	}

	@Transactional(readOnly = true)
	public Optional<Bill> findByBillDoc(String billDoc) {
		requireNonBlank(billDoc, "Bill document");
		return safely("Unable to retrieve bill.", () -> jdbcClient.sql(
						"SELECT " + BILL_COLUMNS + " FROM bills WHERE bill_doc = :billDoc")
				.param("billDoc", billDoc)
				.query(BILL_ROW_MAPPER)
				.optional());
	}

	@Transactional(readOnly = true)
	public boolean existsByBillDoc(String billDoc) {
		requireNonBlank(billDoc, "Bill document");
		return safely("Unable to check bill document.", () -> jdbcClient.sql(
						"SELECT EXISTS (SELECT 1 FROM bills WHERE bill_doc = :billDoc)")
				.param("billDoc", billDoc)
				.query(Boolean.class)
				.single());
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public BillPage findPage(
			int pageNumber,
			BillFilters filters,
			String sortColumn,
			String sortDirection,
			LocalDate businessDate) {
		return findPage(pageNumber, DEFAULT_PAGE_SIZE, filters, sortColumn, sortDirection, businessDate);
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public BillPage findPage(
			int pageNumber,
			int pageSize,
			BillFilters filters,
			String sortColumn,
			String sortDirection,
			LocalDate businessDate) {
		validatePagination(pageNumber, pageSize);
		if (businessDate == null) {
			throw new IllegalArgumentException("Business date is required.");
		}
		BillFilters effectiveFilters = filters == null ? BillFilters.activeBills() : filters;
		validateFilters(effectiveFilters);
		String orderBy = resolveSortColumn(sortColumn) + " " + resolveSortDirection(sortDirection);
		long offset = (long) pageNumber * pageSize;

		Query query = buildSummaryQuery(effectiveFilters, businessDate);
		String selectSql = query.sql()
				+ " SELECT " + LIST_COLUMNS + " FROM bill_summaries "
				+ query.statusWhere()
				+ " ORDER BY " + orderBy + ", id ASC LIMIT :limit OFFSET :offset";
		String countSql = query.sql()
				+ " SELECT COUNT(*) FROM bill_summaries "
				+ query.statusWhere();

		List<BillListItem> items = safely("Unable to retrieve bills.", () -> {
			JdbcClient.StatementSpec statement = bind(jdbcClient.sql(selectSql), query.parameters());
			return statement.param("limit", pageSize)
					.param("offset", offset)
					.query(BILL_LIST_ROW_MAPPER)
					.list();
		});
		long totalElements = safely("Unable to count bills.", () ->
				bind(jdbcClient.sql(countSql), query.parameters())
						.query(Long.class)
						.single());
		return new BillPage(items, pageNumber, pageSize, totalElements);
	}

	@Transactional(readOnly = true)
	public List<String> findDistinctDepartmentCodes() {
		return safely("Unable to retrieve department codes.", () -> jdbcClient.sql(
						"SELECT DISTINCT department_code FROM bills "
								+ "WHERE archived_at IS NULL ORDER BY department_code")
				.query(String.class)
				.list());
	}

	@Transactional(readOnly = true)
	public DashboardSnapshot findDashboardSnapshot(LocalDate businessDate) {
		return findDashboardSnapshot(
				businessDate,
				DashboardDateBasis.DOCUMENT_DATE,
				null,
				null);
	}

@Transactional(readOnly = true)
public DashboardSnapshot findDashboardSnapshot(
        LocalDate businessDate,
        DashboardDateBasis dateBasis,
        LocalDate from,
        LocalDate to) {

    if (businessDate == null) {
        throw new IllegalArgumentException("Business date is required.");
    }

    if (dateBasis == null) {
        throw new IllegalArgumentException("Date basis is required.");
    }

    if (from != null && to != null && from.isAfter(to)) {
        throw new IllegalArgumentException(
                "From date cannot be after the to date.");
    }

    String dateColumn = switch (dateBasis) {
        case DOCUMENT_DATE -> "doc_date";
        case DUE_DATE -> "due_date";
    };

    String dateConditions =
            (from != null ? " AND " + dateColumn + " >= :fromDate" : "")
            + (to != null ? " AND " + dateColumn + " <= :toDate" : "");

		String sql = "WITH active_bills AS ("
				+ "SELECT id, bill_doc, department_code, due_date, bill_amount "
				+ "FROM bills WHERE archived_at IS NULL"
				+ dateConditions
				+ "), payment_totals AS ("
				+ "SELECT p.bill_id, " + PaymentLedgerSql.activeAmountSum("p") + " AS amount_paid "
				+ "FROM payments p JOIN active_bills b ON b.id = p.bill_id GROUP BY p.bill_id"
				+ "), bill_summaries AS ("
				+ "SELECT b.*, COALESCE(p.amount_paid, 0::numeric) AS amount_paid, "
				+ "GREATEST(b.bill_amount - COALESCE(p.amount_paid, 0::numeric), 0::numeric) "
				+ "AS outstanding_amount, "
				+ "CASE WHEN COALESCE(p.amount_paid, 0::numeric) >= b.bill_amount THEN 'PAID' "
				+ "WHEN COALESCE(p.amount_paid, 0::numeric) > 0 THEN 'PARTIALLY_PAID' ELSE 'UNPAID' "
				+ "END AS payment_status, "
				+ "CASE WHEN COALESCE(p.amount_paid, 0::numeric) >= b.bill_amount THEN 'SETTLED' "
				+ "WHEN b.due_date > CAST(:businessDate AS date) THEN 'UPCOMING' "
				+ "WHEN b.due_date = CAST(:businessDate AS date) THEN 'DUE_TODAY' ELSE 'OVERDUE' "
				+ "END AS due_status, CAST(:businessDate AS date) - b.due_date AS icd "
				+ "FROM active_bills b LEFT JOIN payment_totals p ON p.bill_id = b.id"
				+ "), dashboard_totals AS ("
				+ "SELECT COUNT(*) AS total_bills, "
				+ "COALESCE(SUM(bill_amount), 0::numeric) AS total_bill_amount, "
				+ "COALESCE(SUM(amount_paid), 0::numeric) AS total_amount_paid, "
				+ "COALESCE(SUM(outstanding_amount), 0::numeric) AS outstanding_amount, "
				+ "COUNT(*) FILTER (WHERE due_status = 'UPCOMING') AS upcoming_count, "
				+ "COUNT(*) FILTER (WHERE due_status = 'DUE_TODAY') AS due_today_count, "
				+ "COUNT(*) FILTER (WHERE due_status = 'OVERDUE') AS overdue_count "
				+ "FROM bill_summaries"
				+ "), priority_bills AS ("
				+ "SELECT id, bill_doc, department_code, due_date, bill_amount, amount_paid, "
				+ "outstanding_amount, payment_status, due_status, icd, "
				+ "ROW_NUMBER() OVER (ORDER BY "
				+ "CASE due_status WHEN 'OVERDUE' THEN 0 WHEN 'DUE_TODAY' THEN 1 ELSE 2 END, "
				+ "due_date ASC, outstanding_amount DESC, id ASC) AS priority_rank "
				+ "FROM bill_summaries WHERE outstanding_amount > 0 "
				+ "AND (due_status IN ('OVERDUE', 'DUE_TODAY') "
				+ "OR due_date <= CAST(:businessDate AS date) + 7)"
				+ "), limited_priority_bills AS ("
				+ "SELECT * FROM priority_bills WHERE priority_rank <= 5"
				+ ") "
				+ "SELECT t.total_bills, t.total_bill_amount, t.total_amount_paid, t.outstanding_amount, "
				+ "t.upcoming_count, t.due_today_count, t.overdue_count, "
				+ "p.id AS priority_bill_id, p.bill_doc, p.department_code, p.due_date, p.bill_amount, "
				+ "p.amount_paid, p.outstanding_amount AS priority_outstanding_amount, "
				+ "p.payment_status, p.due_status, p.icd "
				+ "FROM dashboard_totals t LEFT JOIN limited_priority_bills p ON TRUE "
				+ "ORDER BY p.priority_rank NULLS LAST";

		return safely("Unable to retrieve dashboard summary.", () -> {

    var statement = jdbcClient.sql(sql)
            .param("businessDate", businessDate);

    if (from != null) {
        statement = statement.param("fromDate", from);
    }

    if (to != null) {
        statement = statement.param("toDate", to);
    }

    List<DashboardRow> rows = statement
            .query((resultSet, rowNumber) -> new DashboardRow(
							resultSet.getLong("total_bills"),
							resultSet.getBigDecimal("total_bill_amount"),
							resultSet.getBigDecimal("total_amount_paid"),
							resultSet.getBigDecimal("outstanding_amount"),
							resultSet.getLong("upcoming_count"),
							resultSet.getLong("due_today_count"),
							resultSet.getLong("overdue_count"),
							resultSet.getObject("priority_bill_id", Long.class),
							resultSet.getString("bill_doc"),
							resultSet.getString("department_code"),
							resultSet.getObject("due_date", LocalDate.class),
							resultSet.getBigDecimal("bill_amount"),
							resultSet.getBigDecimal("amount_paid"),
							resultSet.getBigDecimal("priority_outstanding_amount"),
							resultSet.getString("payment_status"),
							resultSet.getString("due_status"),
							resultSet.getLong("icd")))
					.list();
			DashboardRow totals = rows.get(0);
			List<DashboardBill> priorityBills = rows.stream()
					.filter(row -> row.priorityBillId() != null)
					.map(row -> new DashboardBill(
							row.priorityBillId(),
							row.billDoc(),
							row.departmentCode(),
							row.dueDate(),
							row.billAmount(),
							row.amountPaid(),
							row.priorityOutstandingAmount(),
							PaymentStatus.valueOf(row.paymentStatus()),
							DueStatus.valueOf(row.dueStatus()),
							row.icd()))
					.toList();
			return new DashboardSnapshot(
					totals.totalBills(),
					totals.totalBillAmount(),
					totals.totalAmountPaid(),
					totals.outstandingAmount(),
					totals.upcomingCount(),
					totals.dueTodayCount(),
					totals.overdueCount(),
					priorityBills);
		});
	}

	@Transactional
	public Bill create(
			String billDoc,
			String departmentCode,
			LocalDate docDate,
			LocalDate dueDate,
			BigDecimal billAmount,
			String remarks) {
		validateWritableFields(billDoc, departmentCode, docDate, dueDate, billAmount);
		try {
			return jdbcClient.sql("INSERT INTO bills "
							+ "(bill_doc, department_code, doc_date, due_date, bill_amount, remarks) "
							+ "VALUES (:billDoc, :departmentCode, :docDate, :dueDate, :billAmount, :remarks) "
							+ "RETURNING " + BILL_COLUMNS)
					.param("billDoc", billDoc)
					.param("departmentCode", departmentCode)
					.param("docDate", docDate)
					.param("dueDate", dueDate)
					.param("billAmount", billAmount)
					.param("remarks", remarks)
					.query(BILL_ROW_MAPPER)
					.single();
		}
		catch (DuplicateKeyException exception) {
			throw new BillDocumentConflictException();
		}
		catch (DataAccessException exception) {
			throw new BillRepositoryException("Unable to create bill.", exception);
		}
	}

	/**
	 * Bill updates and payment mutations serialize through this row lock before changing financial
	 * state. Payment writes must use {@link #lockForPayment(long)} and validate totals in the same
	 * transaction; archival and amount reductions rely on this shared protocol.
	 */
	@Transactional
	public Bill update(
			long id,
			Instant expectedUpdatedAt,
			String departmentCode,
			LocalDate docDate,
			LocalDate dueDate,
			BigDecimal billAmount,
			String remarks) {
		requireId(id);
		requireExpectedUpdatedAt(expectedUpdatedAt);
		validateMutableFields(departmentCode, docDate, dueDate, billAmount);
		Bill current = lockBill(id);
		checkExpectedUpdatedAt(current, expectedUpdatedAt);
		if (current.archivedAt() != null) {
			throw new BillArchivedException();
		}

		BigDecimal amountPaid = totalPayments(id);
		if (billAmount.compareTo(amountPaid) < 0) {
			throw new BillAmountBelowPaymentsException();
		}

		return safely("Unable to update bill.", () -> jdbcClient.sql("UPDATE bills SET "
						+ "department_code = :departmentCode, doc_date = :docDate, due_date = :dueDate, "
						+ "bill_amount = :billAmount, remarks = :remarks, "
						+ "updated_at = GREATEST(CURRENT_TIMESTAMP, updated_at + INTERVAL '1 microsecond') "
						+ "WHERE id = :id AND updated_at = :expectedUpdatedAt AND archived_at IS NULL "
						+ "RETURNING " + BILL_COLUMNS)
				.param("id", id)
				.param("expectedUpdatedAt", expectedUpdatedAt.atOffset(ZoneOffset.UTC))
				.param("departmentCode", departmentCode)
				.param("docDate", docDate)
				.param("dueDate", dueDate)
				.param("billAmount", billAmount)
				.param("remarks", remarks)
				.query(BILL_ROW_MAPPER)
				.optional()
				.orElseThrow(StaleBillException::new));
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public Bill lockForPayment(long id) {
		requireId(id);
		return lockBill(id);
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void touchAfterPayment(long id) {
		requireId(id);
		int updated = safely("Unable to update bill timestamp.", () -> jdbcClient.sql(
						"UPDATE bills SET updated_at = GREATEST("
								+ "CURRENT_TIMESTAMP, updated_at + INTERVAL '1 microsecond') "
								+ "WHERE id = :id AND archived_at IS NULL")
				.param("id", id)
				.update());
		if (updated != 1) {
			throw new BillArchivedException();
		}
	}

	@Transactional
	public Bill archive(long id, Instant expectedUpdatedAt) {
		requireId(id);
		requireExpectedUpdatedAt(expectedUpdatedAt);
		Bill current = lockBill(id);
		checkExpectedUpdatedAt(current, expectedUpdatedAt);
		if (current.archivedAt() != null) {
			throw new BillArchivedException();
		}
		if (hasPayments(id)) {
			throw new BillHasPaymentsException();
		}

		return safely("Unable to archive bill.", () -> jdbcClient.sql("UPDATE bills SET "
						+ "archived_at = GREATEST(CURRENT_TIMESTAMP, updated_at + INTERVAL '1 microsecond'), "
						+ "updated_at = GREATEST(CURRENT_TIMESTAMP, updated_at + INTERVAL '1 microsecond') "
						+ "WHERE id = :id AND updated_at = :expectedUpdatedAt AND archived_at IS NULL "
						+ "RETURNING " + BILL_COLUMNS)
				.param("id", id)
				.param("expectedUpdatedAt", expectedUpdatedAt.atOffset(ZoneOffset.UTC))
				.query(BILL_ROW_MAPPER)
				.optional()
				.orElseThrow(StaleBillException::new));
	}

	@Transactional
	public Bill restore(long id, Instant expectedUpdatedAt) {
		requireId(id);
		requireExpectedUpdatedAt(expectedUpdatedAt);
		Bill current = lockBill(id);
		checkExpectedUpdatedAt(current, expectedUpdatedAt);
		if (current.archivedAt() == null) {
			throw new BillNotArchivedException();
		}

		return safely("Unable to restore bill.", () -> jdbcClient.sql("UPDATE bills SET "
						+ "archived_at = NULL, "
						+ "updated_at = GREATEST(CURRENT_TIMESTAMP, updated_at + INTERVAL '1 microsecond') "
						+ "WHERE id = :id AND updated_at = :expectedUpdatedAt AND archived_at IS NOT NULL "
						+ "RETURNING " + BILL_COLUMNS)
				.param("id", id)
				.param("expectedUpdatedAt", expectedUpdatedAt.atOffset(ZoneOffset.UTC))
				.query(BILL_ROW_MAPPER)
				.optional()
				.orElseThrow(StaleBillException::new));
	}

	private static final String LIST_COLUMNS = "id, bill_doc, department_code, doc_date, due_date, bill_amount, "
			+ "remarks, archived_at, created_at, updated_at, amount_paid, outstanding_amount, "
			+ "payment_status, due_status, icd";

	private Query buildSummaryQuery(BillFilters filters, LocalDate businessDate) {
		return buildSummaryQuery(filters, businessDate, null);
	}

	private Query buildSummaryQuery(BillFilters filters, LocalDate businessDate, Long billId) {
		List<String> candidatePredicates = new ArrayList<>();
		candidatePredicates.add("TRUE");
		Map<String, Object> parameters = new java.util.LinkedHashMap<>();

		if (billId != null) {
			candidatePredicates.add("b.id = :billId");
			parameters.put("billId", billId);
		}
		if (!filters.includeArchived()) {
			candidatePredicates.add("b.archived_at IS NULL");
		}
		if (filters.departmentCode() != null) {
			candidatePredicates.add("b.department_code = :departmentCode");
			parameters.put("departmentCode", filters.departmentCode());
		}
		if (filters.search() != null && !filters.search().isBlank()) {
			candidatePredicates.add("(b.bill_doc ILIKE :searchPattern ESCAPE '!' "
					+ "OR b.department_code ILIKE :searchPattern ESCAPE '!' "
					+ "OR COALESCE(b.remarks, '') ILIKE :searchPattern ESCAPE '!')");
			parameters.put("searchPattern", "%" + escapeLikeLiteral(filters.search()) + "%");
		}
		parameters.put("businessDate", businessDate);

		String sql = "WITH candidate_bills AS (SELECT " + prefixedBillColumns() + " FROM bills b WHERE "
				+ String.join(" AND ", candidatePredicates)
				+ "), payment_totals AS ("
				+ "SELECT p.bill_id, " + PaymentLedgerSql.activeAmountSum("p") + " AS amount_paid FROM payments p "
				+ "JOIN candidate_bills cb ON cb.id = p.bill_id GROUP BY p.bill_id"
				+ "), bill_summaries AS ("
				+ "SELECT cb.*, COALESCE(pt.amount_paid, 0::numeric) AS amount_paid, "
				+ "GREATEST(cb.bill_amount - COALESCE(pt.amount_paid, 0::numeric), 0::numeric) "
				+ "AS outstanding_amount, "
				+ "CASE WHEN COALESCE(pt.amount_paid, 0::numeric) >= cb.bill_amount THEN 'PAID' "
				+ "WHEN COALESCE(pt.amount_paid, 0::numeric) > 0 THEN 'PARTIALLY_PAID' ELSE 'UNPAID' "
				+ "END AS payment_status, "
				+ "CASE WHEN COALESCE(pt.amount_paid, 0::numeric) >= cb.bill_amount THEN 'SETTLED' "
				+ "WHEN cb.due_date > CAST(:businessDate AS date) THEN 'UPCOMING' "
				+ "WHEN cb.due_date = CAST(:businessDate AS date) THEN 'DUE_TODAY' ELSE 'OVERDUE' "
				+ "END AS due_status, CAST(:businessDate AS date) - cb.due_date AS icd "
				+ "FROM candidate_bills cb LEFT JOIN payment_totals pt ON pt.bill_id = cb.id"
				+ ")";
		List<String> statusPredicates = new ArrayList<>();
		if (filters.paymentStatus() != null) {
			statusPredicates.add("payment_status = :paymentStatus");
			parameters.put("paymentStatus", filters.paymentStatus().name());
		}
		if (filters.dueStatus() != null) {
			statusPredicates.add("due_status = :dueStatus");
			parameters.put("dueStatus", filters.dueStatus().name());
		}
		return new Query(sql, statusPredicates.isEmpty()
				? ""
				: "WHERE " + String.join(" AND ", statusPredicates), parameters);
	}

	private BigDecimal totalPayments(long billId) {
		return safely("Unable to verify bill payments.", () -> jdbcClient.sql(
							"SELECT COALESCE(" + PaymentLedgerSql.activeAmountSum("payments") + ", 0::numeric) "
									+ "FROM payments WHERE bill_id = :billId")
					.param("billId", billId)
					.query(BigDecimal.class)
					.single());
	}

	private boolean hasPayments(long billId) {
		return safely("Unable to verify bill payments.", () -> jdbcClient.sql(
						"SELECT EXISTS (SELECT 1 FROM payments WHERE bill_id = :billId)")
				.param("billId", billId)
				.query(Boolean.class)
				.single());
	}

	private Bill lockBill(long id) {
		return safely("Unable to lock bill.", () -> jdbcClient.sql(
						"SELECT " + BILL_COLUMNS + " FROM bills WHERE id = :id FOR UPDATE")
				.param("id", id)
				.query(BILL_ROW_MAPPER)
				.optional()
				.orElseThrow(BillNotFoundException::new));
	}

	private static String prefixedBillColumns() {
		return "b.id, b.bill_doc, b.department_code, b.doc_date, b.due_date, b.bill_amount, "
				+ "b.remarks, b.archived_at, b.created_at, b.updated_at";
	}

	private static JdbcClient.StatementSpec bind(
			JdbcClient.StatementSpec statement,
			Map<String, Object> parameters) {
		for (Map.Entry<String, Object> parameter : parameters.entrySet()) {
			statement.param(parameter.getKey(), parameter.getValue());
		}
		return statement;
	}

	private static String resolveSortColumn(String sortColumn) {
		if (sortColumn == null) {
			return "created_at";
		}
		String column = SORT_COLUMNS.get(sortColumn);
		if (column == null) {
			throw new IllegalArgumentException("Unsupported bill sort column.");
		}
		return column;
	}

	private static String resolveSortDirection(String sortDirection) {
		if (sortDirection == null) {
			return "DESC";
		}
		String direction = sortDirection.toUpperCase(Locale.ROOT);
		if (!direction.equals("ASC") && !direction.equals("DESC")) {
			throw new IllegalArgumentException("Unsupported bill sort direction.");
		}
		return direction;
	}

	private static void validatePagination(int pageNumber, int pageSize) {
		if (pageNumber < 0 || pageSize < 1 || pageSize > MAX_PAGE_SIZE
				|| (long) pageNumber * pageSize > MAX_PAGE_OFFSET) {
			throw new IllegalArgumentException("Invalid bill pagination.");
		}
	}

	private static void validateFilters(BillFilters filters) {
		if (filters.search() != null
				&& filters.search().codePointCount(0, filters.search().length()) > MAX_SEARCH_LENGTH) {
			throw new IllegalArgumentException("Bill search must not exceed 100 characters.");
		}
		if (filters.departmentCode() != null && filters.departmentCode().isBlank()) {
			throw new IllegalArgumentException("Department code must not be blank.");
		}
	}

	private static void validateWritableFields(
			String billDoc,
			String departmentCode,
			LocalDate docDate,
			LocalDate dueDate,
			BigDecimal billAmount) {
		requireNonBlank(billDoc, "Bill document");
		validateMutableFields(departmentCode, docDate, dueDate, billAmount);
	}

	private static void validateMutableFields(
			String departmentCode,
			LocalDate docDate,
			LocalDate dueDate,
			BigDecimal billAmount) {
		requireNonBlank(departmentCode, "Department code");
		if (docDate == null || dueDate == null) {
			throw new IllegalArgumentException("Bill dates are required.");
		}
		if (billAmount == null || billAmount.signum() <= 0) {
			throw new IllegalArgumentException("Bill amount must be positive and fit NUMERIC(19,2).");
		}
		BigDecimal databaseAmount;
		try {
			databaseAmount = billAmount.setScale(2, RoundingMode.UNNECESSARY);
		}
		catch (ArithmeticException exception) {
			throw new IllegalArgumentException("Bill amount must be positive and fit NUMERIC(19,2).");
		}
		if (databaseAmount.precision() - databaseAmount.scale() > 17) {
			throw new IllegalArgumentException("Bill amount must be positive and fit NUMERIC(19,2).");
		}
	}

	private static void requireNonBlank(String value, String field) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(field + " must not be blank.");
		}
	}

	private static void requireId(long id) {
		if (id <= 0) {
			throw new IllegalArgumentException("Bill ID must be positive.");
		}
	}

	private static void requireExpectedUpdatedAt(Instant expectedUpdatedAt) {
		if (expectedUpdatedAt == null) {
			throw new IllegalArgumentException("Expected update timestamp is required.");
		}
	}

	private static void checkExpectedUpdatedAt(Bill bill, Instant expectedUpdatedAt) {
		if (!bill.updatedAt().equals(expectedUpdatedAt)) {
			throw new StaleBillException();
		}
	}

	private static String escapeLikeLiteral(String value) {
		return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
	}

	private static Bill mapBill(ResultSet resultSet, int rowNumber) throws SQLException {
		return new Bill(
				resultSet.getLong("id"),
				resultSet.getString("bill_doc"),
				resultSet.getString("department_code"),
				resultSet.getObject("doc_date", LocalDate.class),
				resultSet.getObject("due_date", LocalDate.class),
				resultSet.getBigDecimal("bill_amount"),
				resultSet.getString("remarks"),
				toInstant(resultSet, "archived_at"),
				toInstant(resultSet, "created_at"),
				toInstant(resultSet, "updated_at"));
	}

	private static Instant toInstant(ResultSet resultSet, String column) throws SQLException {
		OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private <T> T safely(String message, Supplier<T> operation) {
		try {
			return operation.get();
		}
		catch (DataAccessException exception) {
			throw new BillRepositoryException(message, exception);
		}
	}

	public record BillFilters(
			String search,
			String departmentCode,
			PaymentStatus paymentStatus,
			DueStatus dueStatus,
			boolean includeArchived) {

		public static BillFilters activeBills() {
			return new BillFilters(null, null, null, null, false);
		}
	}

	public record BillListItem(
			Bill bill,
			BigDecimal amountPaid,
			BigDecimal outstandingAmount,
			PaymentStatus paymentStatus,
			DueStatus dueStatus,
			long icd) {
	}

	public record DashboardSnapshot(
			long totalBills,
			BigDecimal totalBillAmount,
			BigDecimal totalAmountPaid,
			BigDecimal outstandingAmount,
			long upcomingCount,
			long dueTodayCount,
			long overdueCount,
			List<DashboardBill> priorityBills) {
		public DashboardSnapshot {
			priorityBills = List.copyOf(priorityBills);
		}
	}

	public record DashboardBill(
			long id,
			String billDoc,
			String departmentCode,
			LocalDate dueDate,
			BigDecimal billAmount,
			BigDecimal amountPaid,
			BigDecimal outstandingAmount,
			PaymentStatus paymentStatus,
			DueStatus dueStatus,
			long icd) {
	}

	private record DashboardRow(
			long totalBills,
			BigDecimal totalBillAmount,
			BigDecimal totalAmountPaid,
			BigDecimal outstandingAmount,
			long upcomingCount,
			long dueTodayCount,
			long overdueCount,
			Long priorityBillId,
			String billDoc,
			String departmentCode,
			LocalDate dueDate,
			BigDecimal billAmount,
			BigDecimal amountPaid,
			BigDecimal priorityOutstandingAmount,
			String paymentStatus,
			String dueStatus,
			Long icd) {
	}

	public record BillPage(List<BillListItem> bills, int pageNumber, int pageSize, long totalElements) {
		public BillPage {
			bills = List.copyOf(bills);
		}

		public long totalPages() {
			return totalElements == 0 ? 0 : (totalElements + pageSize - 1) / pageSize;
		}
	}

	private record Query(String sql, String statusWhere, Map<String, Object> parameters) {
	}

	public static class BillRepositoryException extends RuntimeException {

		private BillRepositoryException(String message) {
			super(message);
		}

		private BillRepositoryException(String message, Throwable cause) {
			super(message, cause);
		}
	}
	public static final class BillDocumentConflictException extends BillRepositoryException {
		private BillDocumentConflictException() {
			super("A bill with this document already exists.");
		}
	}

	public static final class BillNotFoundException extends BillRepositoryException {
		public BillNotFoundException() {
			super("Bill does not exist.");
		}
	}

	public static final class StaleBillException extends BillRepositoryException {
		private StaleBillException() {
			super("Bill has changed; reload it before retrying.");
		}
	}

	public static final class BillArchivedException extends BillRepositoryException {
		private BillArchivedException() {
			super("Archived bills cannot be updated.");
		}
	}

	public static final class BillNotArchivedException extends BillRepositoryException {
		private BillNotArchivedException() {
			super("Bill is not archived.");
		}
	}

	public static final class BillHasPaymentsException extends BillRepositoryException {
		private BillHasPaymentsException() {
			super("Bills with recorded payments cannot be archived.");
		}
	}

	public static final class BillAmountBelowPaymentsException extends BillRepositoryException {
		private BillAmountBelowPaymentsException() {
			super("Bill amount cannot be less than recorded payments.");
		}
	}
}
