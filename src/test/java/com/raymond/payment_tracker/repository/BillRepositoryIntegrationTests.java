package com.raymond.payment_tracker.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.enums.DueStatus;
import com.raymond.payment_tracker.enums.PaymentStatus;
import com.raymond.payment_tracker.model.Bill;
import com.raymond.payment_tracker.model.User;

@IntegrationTest
class BillRepositoryIntegrationTests {

	private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 12, 23);

	@Autowired
	private BillRepository billRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private final List<Long> billIds = new ArrayList<>();
	private User testUser;
	private String scope;

	@BeforeEach
	void createTestUser() {
		scope = UUID.randomUUID().toString();
		testUser = userRepository.create(
				"bill-repository-test-" + UUID.randomUUID(),
				passwordEncoder.encode("synthetic-bill-repository-password"));
	}

	@AfterEach
	void cleanDatabase() {
		for (Long billId : billIds) {
			jdbcTemplate.update("DELETE FROM payments WHERE bill_id = ?", billId);
			jdbcTemplate.update("DELETE FROM bills WHERE id = ?", billId);
		}
		if (testUser != null) {
			jdbcTemplate.update("DELETE FROM users WHERE id = ?", testUser.id());
		}
		billIds.clear();
	}

	@Test
	void createsFindsUpdatesAndRejectsDuplicateDocumentsWithoutLosingLeadingZeros() {
		String billDoc = "000041-" + scope;
		String departmentCode = "0007-" + scope;
		Bill created = createBill(billDoc, departmentCode, "120.50", BUSINESS_DATE.plusDays(4));

		assertEquals(created, billRepository.findById(created.id()).orElseThrow());
		assertEquals(created, billRepository.findByBillDoc(billDoc).orElseThrow());
		assertTrue(billRepository.existsByBillDoc(billDoc));
		assertFalse(billRepository.existsByBillDoc("41"));
		assertThrows(BillRepository.BillDocumentConflictException.class,
				() -> billRepository.create(
						billDoc, "0008-" + scope, BUSINESS_DATE, BUSINESS_DATE, new BigDecimal("10.00"), null));

		Bill updated = billRepository.update(
				created.id(),
				created.updatedAt(),
				"0008-" + scope,
				created.docDate(),
				created.dueDate(),
				created.billAmount(),
				"updated remarks");

		assertEquals(billDoc, updated.billDoc());
		assertEquals("0008-" + scope, updated.departmentCode());
		assertEquals("updated remarks", updated.remarks());
		assertNotEquals(created.updatedAt(), updated.updatedAt());
		assertThrows(BillRepository.StaleBillException.class,
				() -> billRepository.update(
						created.id(), created.updatedAt(), departmentCode, created.docDate(), created.dueDate(),
						created.billAmount(), created.remarks()));
	}

	@Test
	void filtersSearchesPaginatesSortsAndAggregatesPaymentsInTheDatabase() {
		Bill unpaid = createBill("repo-" + scope + "-alpha", "0007-" + scope, "100.00", BUSINESS_DATE.plusDays(1));
		Bill partial = createBill("repo-" + scope + "-needle", "0008-" + scope, "100.00", BUSINESS_DATE.minusDays(1));
		Bill paid = createBill("repo-" + scope + "-literal-%_!", "0007-" + scope, "50.00", BUSINESS_DATE.minusDays(1));
		createBill("repo-" + scope + "-due-today", "0009-" + scope, "75.00", BUSINESS_DATE);
		insertPayment(partial.id(), "20.00");
		insertPayment(paid.id(), "50.00");

		BillRepository.BillFilters allActive =
				new BillRepository.BillFilters("repo-" + scope, null, null, null, false);
		BillRepository.BillPage firstPage = billRepository.findPage(
				0, 2, allActive, "billDoc", "ASC", BUSINESS_DATE);
		assertEquals(2, firstPage.bills().size());
		assertEquals(4, firstPage.totalElements());
		assertEquals(2, firstPage.totalPages());
		assertTrue(firstPage.bills().get(0).bill().billDoc()
				.compareTo(firstPage.bills().get(1).bill().billDoc()) < 0);

		BillRepository.BillFilters literalSearch =
				new BillRepository.BillFilters("repo-" + scope + "-literal-%_!", null, null, null, false);
		BillRepository.BillPage literalMatch = billRepository.findPage(
				0, 25, literalSearch, null, null, BUSINESS_DATE);
		assertEquals(1, literalMatch.totalElements());
		assertEquals(paid.id(), literalMatch.bills().get(0).bill().id());
		assertEquals(new BigDecimal("50.00"), literalMatch.bills().get(0).amountPaid());
		assertEquals(0, literalMatch.bills().get(0).outstandingAmount().compareTo(BigDecimal.ZERO));
		assertEquals(PaymentStatus.PAID, literalMatch.bills().get(0).paymentStatus());
		assertEquals(DueStatus.SETTLED, literalMatch.bills().get(0).dueStatus());
		assertEquals(1, literalMatch.bills().get(0).icd());

		BillRepository.BillFilters injectionLikeSearch =
				new BillRepository.BillFilters("repo-" + scope + "' OR 1=1 --", null, null, null, false);
		assertEquals(0, billRepository.findPage(
				0, 25, injectionLikeSearch, null, null, BUSINESS_DATE).totalElements());

		BillRepository.BillFilters byDepartment =
				new BillRepository.BillFilters(null, "0007-" + scope, null, null, false);
		assertEquals(1, billRepository.findDistinctDepartmentCodes()
				.stream().filter(("0007-" + scope)::equals).distinct().count());
		BillRepository.BillPage departmentResults = billRepository.findPage(
				0, 25, byDepartment, "billAmount", "DESC", BUSINESS_DATE);
		assertEquals(2, departmentResults.totalElements());
		assertEquals(unpaid.id(), departmentResults.bills().get(0).bill().id());
		assertEquals(paid.id(), departmentResults.bills().get(1).bill().id());

		BillRepository.BillFilters partialAndOverdue =
				new BillRepository.BillFilters(
						"repo-" + scope, null, PaymentStatus.PARTIALLY_PAID, DueStatus.OVERDUE, false);
		BillRepository.BillPage filtered = billRepository.findPage(
				0, 1, partialAndOverdue, "dueDate", "ASC", BUSINESS_DATE);
		assertEquals(1, filtered.totalElements());
		assertEquals(partial.id(), filtered.bills().get(0).bill().id());
		assertEquals(new BigDecimal("20.00"), filtered.bills().get(0).amountPaid());
		assertEquals(new BigDecimal("80.00"), filtered.bills().get(0).outstandingAmount());
		assertEquals(DueStatus.OVERDUE, filtered.bills().get(0).dueStatus());

		BillRepository.BillFilters unpaidUpcoming =
				new BillRepository.BillFilters(
						"repo-" + scope, null, PaymentStatus.UNPAID, DueStatus.UPCOMING, false);
		BillRepository.BillListItem upcoming = billRepository.findPage(
				0, 25, unpaidUpcoming, "id", "ASC", BUSINESS_DATE).bills().get(0);
		assertEquals(unpaid.id(), upcoming.bill().id());
		assertEquals(-1, upcoming.icd());

		BillRepository.BillFilters dueToday =
				new BillRepository.BillFilters(
						"repo-" + scope, null, PaymentStatus.UNPAID, DueStatus.DUE_TODAY, false);
		BillRepository.BillListItem dueTodayItem = billRepository.findPage(
				0, 25, dueToday, "id", "ASC", BUSINESS_DATE).bills().get(0);
		assertEquals(DueStatus.DUE_TODAY, dueTodayItem.dueStatus());
		assertEquals(0, dueTodayItem.icd());
	}

	@Test
	void defaultsPageSizeAndRejectsInvalidPaginationOrSortValues() {
		for (int index = 0; index < 26; index++) {
			createBill("repo-" + scope + "-page-" + index, "0001-" + scope, "1.00", BUSINESS_DATE);
		}

		BillRepository.BillPage page = billRepository.findPage(
				0, new BillRepository.BillFilters("repo-" + scope, null, null, null, false),
				null, null, BUSINESS_DATE);
		assertEquals(25, page.pageSize());
		assertEquals(25, page.bills().size());
		assertEquals(26, page.totalElements());

		assertThrows(IllegalArgumentException.class, () -> billRepository.findPage(
				-1, 25, BillRepository.BillFilters.activeBills(), null, null, BUSINESS_DATE));
		assertThrows(IllegalArgumentException.class, () -> billRepository.findPage(
				0, 101, BillRepository.BillFilters.activeBills(), null, null, BUSINESS_DATE));
		assertThrows(IllegalArgumentException.class, () -> billRepository.findPage(
				1001, 100, BillRepository.BillFilters.activeBills(), null, null, BUSINESS_DATE));
		assertThrows(IllegalArgumentException.class, () -> billRepository.findPage(
				0, 25, BillRepository.BillFilters.activeBills(), "bill_amount; DROP TABLE bills", "ASC",
				BUSINESS_DATE));
		assertThrows(IllegalArgumentException.class, () -> billRepository.findPage(
				0, 25, BillRepository.BillFilters.activeBills(), "billAmount", "DESC NULLS LAST", BUSINESS_DATE));
		assertThrows(IllegalArgumentException.class, () -> billRepository.findPage(
				0, 25, new BillRepository.BillFilters("x".repeat(101), null, null, null, false),
				null, null, BUSINESS_DATE));
	}

	@Test
	void archiveAndRestoreRequireCurrentVersionAndPreserveFinancialRecords() {
		Bill bill = createBill("repo-" + scope + "-archive", "archive-" + scope, "250.00", BUSINESS_DATE);

		Bill archived = billRepository.archive(bill.id(), bill.updatedAt());
		assertNotNull(archived.archivedAt());
		assertNotEquals(bill.updatedAt(), archived.updatedAt());
		assertTrue(billRepository.findPage(
				0, 25, new BillRepository.BillFilters("repo-" + scope, null, null, null, false),
				null, null, BUSINESS_DATE)
				.bills().stream().noneMatch(item -> item.bill().id().equals(bill.id())));
		assertEquals(1, billRepository.findPage(
				0, 25, new BillRepository.BillFilters("repo-" + scope, null, null, null, true),
				null, null, BUSINESS_DATE).totalElements());

		Bill restored = billRepository.restore(bill.id(), archived.updatedAt());
		assertNull(restored.archivedAt());
		assertNotEquals(archived.updatedAt(), restored.updatedAt());
		assertThrows(BillRepository.StaleBillException.class,
				() -> billRepository.archive(bill.id(), bill.updatedAt()));
	}

	@Test
	void paymentRowsPreventArchivingAndReducingTheBillBelowPayments() {
		Bill bill = createBill("repo-" + scope + "-paid", "0003-" + scope, "100.00", BUSINESS_DATE);
		insertPayment(bill.id(), "60.00");

		assertThrows(BillRepository.BillHasPaymentsException.class,
				() -> billRepository.archive(bill.id(), bill.updatedAt()));
		assertThrows(BillRepository.BillAmountBelowPaymentsException.class,
				() -> billRepository.update(
						bill.id(), bill.updatedAt(), bill.departmentCode(), bill.docDate(), bill.dueDate(),
						new BigDecimal("59.99"), bill.remarks()));

		Bill unchanged = billRepository.findById(bill.id()).orElseThrow();
		assertEquals(new BigDecimal("100.00"), unchanged.billAmount());
		assertNull(unchanged.archivedAt());
		assertEquals(bill.updatedAt(), unchanged.updatedAt());
	}

	@Test
	void concurrentUpdatesUsingOneVersionAllowOnlyOneMutation() throws Exception {
		Bill bill = createBill("repo-" + scope + "-concurrent", "0003-" + scope, "100.00", BUSINESS_DATE);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);

		try {
			Future<Boolean> first = executor.submit(() -> updateAfterBarrier(
					ready, start, bill, "0004"));
			Future<Boolean> second = executor.submit(() -> updateAfterBarrier(
					ready, start, bill, "0005"));
			assertTrue(ready.await(5, TimeUnit.SECONDS));
			start.countDown();

			assertNotEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
			Bill updated = billRepository.findById(bill.id()).orElseThrow();
			assertNotEquals(bill.updatedAt(), updated.updatedAt());
			assertTrue(List.of("0004", "0005").contains(updated.departmentCode()));
		}
		finally {
			start.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void concurrentCreatesWithOneBillDocumentAreProtectedByTheUniqueConstraint() throws Exception {
		String billDoc = "repo-" + scope + "-same-document";
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);

		try {
			Future<Bill> first = executor.submit(() ->
					createAfterBarrier(ready, start, billDoc, "0001-" + scope));
			Future<Bill> second = executor.submit(() ->
					createAfterBarrier(ready, start, billDoc, "0002-" + scope));
			assertTrue(ready.await(5, TimeUnit.SECONDS));
			start.countDown();

			Bill firstResult = first.get(15, TimeUnit.SECONDS);
			Bill secondResult = second.get(15, TimeUnit.SECONDS);
			assertNotEquals(firstResult == null, secondResult == null);
			billIds.add(firstResult == null ? secondResult.id() : firstResult.id());
			assertTrue(billRepository.existsByBillDoc(billDoc));
		}
		finally {
			start.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void amountReductionSerializesAgainstPaymentInsertionUsingTheBillLock() throws Exception {
		Bill bill = createBill("repo-" + scope + "-payment-race", "0003-" + scope, "100.00", BUSINESS_DATE);
		CountDownLatch paymentHasLock = new CountDownLatch(1);
		CountDownLatch allowPaymentCommit = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

		try {
			Future<?> payment = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
				jdbcTemplate.queryForObject(
						"SELECT id FROM bills WHERE id = ? FOR UPDATE", Long.class, bill.id());
				paymentHasLock.countDown();
				await(allowPaymentCommit);
				insertPayment(bill.id(), "80.00");
			}));
			assertTrue(paymentHasLock.await(5, TimeUnit.SECONDS));
			Future<Boolean> reduction = executor.submit(() -> {
				try {
					billRepository.update(
							bill.id(), bill.updatedAt(), bill.departmentCode(), bill.docDate(), bill.dueDate(),
							new BigDecimal("50.00"), bill.remarks());
					return false;
				}
				catch (BillRepository.BillAmountBelowPaymentsException expected) {
					return true;
				}
			});

			allowPaymentCommit.countDown();
			payment.get(15, TimeUnit.SECONDS);
			assertTrue(reduction.get(15, TimeUnit.SECONDS));
			assertEquals(new BigDecimal("100.00"), billRepository.findById(bill.id()).orElseThrow().billAmount());
		}
		finally {
			allowPaymentCommit.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	private boolean updateAfterBarrier(
			CountDownLatch ready,
			CountDownLatch start,
			Bill bill,
			String departmentCode) throws InterruptedException {
		ready.countDown();
		if (!start.await(5, TimeUnit.SECONDS)) {
			throw new IllegalStateException("Concurrent update test did not start.");
		}
		try {
			billRepository.update(
					bill.id(), bill.updatedAt(), departmentCode, bill.docDate(), bill.dueDate(),
					bill.billAmount(), bill.remarks());
			return true;
		}
		catch (BillRepository.StaleBillException expected) {
			return false;
		}
	}

	private Bill createAfterBarrier(
			CountDownLatch ready,
			CountDownLatch start,
			String billDoc,
			String departmentCode) throws InterruptedException {
		ready.countDown();
		if (!start.await(5, TimeUnit.SECONDS)) {
			throw new IllegalStateException("Concurrent insert test did not start.");
		}
		try {
			return billRepository.create(
					billDoc, departmentCode, BUSINESS_DATE, BUSINESS_DATE, new BigDecimal("10.00"), null);
		}
		catch (BillRepository.BillDocumentConflictException expected) {
			return null;
		}
	}

	private void await(CountDownLatch latch) {
		try {
			if (!latch.await(5, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Payment lock test did not continue.");
			}
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Payment lock test was interrupted.");
		}
	}

	private Bill createBill(String billDoc, String departmentCode, String amount, LocalDate dueDate) {
		Bill bill = billRepository.create(
				billDoc, departmentCode, BUSINESS_DATE, dueDate, new BigDecimal(amount), null);
		billIds.add(bill.id());
		return bill;
	}

	private void insertPayment(long billId, String amount) {
		jdbcTemplate.update(
				"INSERT INTO payments (bill_id, amount, payment_date, recorded_by) "
						+ "VALUES (?, ?, ?, ?)",
				billId, new BigDecimal(amount), BUSINESS_DATE, testUser.id());
	}

}
