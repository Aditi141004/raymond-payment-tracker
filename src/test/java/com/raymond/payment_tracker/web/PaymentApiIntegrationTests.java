package com.raymond.payment_tracker.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.dto.BillCreateRequest;
import com.raymond.payment_tracker.dto.BillResponse;
import com.raymond.payment_tracker.dto.PaymentCreateRequest;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.UserRepository;
import com.raymond.payment_tracker.service.BillManagementService;
import com.raymond.payment_tracker.service.DashboardService;
import com.raymond.payment_tracker.service.PaymentManagementService;

@IntegrationTest
class PaymentApiIntegrationTests {

	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private UserDetailsService userDetailsService;

	@Autowired
	private BillManagementService billManagementService;

	@Autowired
	private PaymentManagementService paymentManagementService;

	@Autowired
	private DashboardService dashboardService;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private String username;
	private String documentPrefix;
	private User testUser;
	private UsernamePasswordAuthenticationToken actor;

	@BeforeEach
	void createSyntheticActor() {
		username = "payment-api-user-" + UUID.randomUUID();
		documentPrefix = "api-payment-" + UUID.randomUUID() + "-";
		testUser = userRepository.create(username, passwordEncoder.encode("synthetic-payment-password"));
		actor = new UsernamePasswordAuthenticationToken(
				username, "", List.of(new SimpleGrantedAuthority("ROLE_USER")));
	}

	@AfterEach
	void cleanDatabase() {
		String pattern = documentPrefix + "%";
		jdbcTemplate.update(
				"DELETE FROM payment_audit_events WHERE bill_id IN "
						+ "(SELECT id FROM bills WHERE bill_doc LIKE ?)",
				pattern);
		jdbcTemplate.update(
				"DELETE FROM bill_audit_events WHERE bill_id IN "
						+ "(SELECT id FROM bills WHERE bill_doc LIKE ?)",
				pattern);
		jdbcTemplate.update(
				"DELETE FROM payments WHERE bill_id IN (SELECT id FROM bills WHERE bill_doc LIKE ?)",
				pattern);
		jdbcTemplate.update("DELETE FROM bills WHERE bill_doc LIKE ?", pattern);
		if (testUser != null) {
			jdbcTemplate.update("DELETE FROM users WHERE id = ?", testUser.id());
		}
	}

	@Test
	void recordsFullAndPartialPaymentsWithExactAmountsAndPersistentIdempotency() throws Exception {
		LocalDate today = today();
		BillResponse fullBill = createBill("full", "100.00");
		String fullBody = paymentBody(fullBill.id(), null, today);
		MvcResult first = mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "full-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content(fullBody))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.amount").value("100.00"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL,
						org.hamcrest.Matchers.containsString("no-store")))
				.andReturn();
		JsonNode created = objectMapper.readTree(first.getResponse().getContentAsString());
		long paymentId = created.get("id").asLong();
		mockMvc.perform(get("/api/payments/{id}", paymentId).with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.billId").value(fullBill.id()))
				.andExpect(jsonPath("$.amount").value("100.00"));
		mockMvc.perform(get("/api/bills/{id}", fullBill.id()).with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.paymentStatus").value("PAID"))
				.andExpect(jsonPath("$.dueStatus").value("SETTLED"))
				.andExpect(jsonPath("$.icd").value(org.hamcrest.Matchers.nullValue()));
		OffsetDateTime fullBillUpdatedAt = jdbcTemplate.queryForObject(
				"SELECT updated_at FROM bills WHERE id = ?", OffsetDateTime.class, fullBill.id());
		assertTrue(fullBillUpdatedAt.toInstant().isAfter(fullBill.updatedAt()));

		String retryKey = "partial-" + UUID.randomUUID();
		BillResponse partialBill = createBill("partial", "300.00");
		String partialBody = paymentBody(partialBill.id(), "125.30", today);
		MvcResult partialFirst = mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", retryKey)
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content(partialBody))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.amount").value("125.30"))
				.andReturn();
		long partialPaymentId = objectMapper.readTree(partialFirst.getResponse().getContentAsString())
				.get("id").asLong();

		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", retryKey)
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content(partialBody))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value(partialPaymentId))
				.andExpect(jsonPath("$.amount").value("125.30"));

		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", retryKey)
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(partialBill.id(), "100.00", today)))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("payment_conflict"));

		mockMvc.perform(get("/api/bills/{id}", partialBill.id()).with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.amountPaid").value("125.30"))
				.andExpect(jsonPath("$.outstandingAmount").value("174.70"))
				.andExpect(jsonPath("$.paymentStatus").value("PARTIALLY_PAID"));
		assertEquals(testUser.id(), jdbcTemplate.queryForObject(
				"SELECT recorded_by FROM payments WHERE id = ?", Long.class, partialPaymentId));
		assertEquals(1, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM payment_audit_events WHERE payment_id = ? AND action = 'RECORD'",
				Long.class, partialPaymentId));
		assertNotEquals(paymentId, partialPaymentId);
	}

	@Test
	void rejectsOverpaymentInvalidPrecisionFutureDatesAndIneligibleBills() throws Exception {
		LocalDate today = today();
		BillResponse bill = createBill("limits", "10.00");
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "precision-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), "1.001", today)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("validation_failed"));
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "over-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), "10.01", today)))
				.andExpect(status().isConflict());
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "future-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), "1.00", today.plusDays(1))))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "before-bill-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), "1.00", today.minusDays(1))))
				.andExpect(status().isBadRequest());

		BillResponse archived = createBill("archived", "10.00");
		var archivedBill = asActor(() ->
				billManagementService.archive(archived.id(), archived.updatedAt(), actor));
		assertTrue(archivedBill.archivedAt() != null);
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "archived-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(archived.id(), "1.00", today)))
				.andExpect(status().isConflict());

		BillResponse settled = createBill("settled", "10.00");
		String key = "settled-" + UUID.randomUUID();
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", key)
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(settled.id(), null, today)))
				.andExpect(status().isCreated());
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "settled-extra-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(settled.id(), "0.01", today)))
				.andExpect(status().isConflict());
	}

	@Test
	void voidingRetainsHistoryAndRestoresDashboardAndBillLedgerTotals() throws Exception {
		BillResponse bill = createBill("void", "100.00");
		var before = asActor(dashboardService::loadDashboard);
		String key = "void-" + UUID.randomUUID();
		MvcResult result = mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", key)
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), "40.00", today())))
				.andExpect(status().isCreated())
				.andReturn();
		long paymentId = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
		var afterPayment = asActor(dashboardService::loadDashboard);
		assertEquals(before.totalAmountPaid().add(new BigDecimal("40.00")), afterPayment.totalAmountPaid());
		assertEquals(before.outstandingAmount().subtract(new BigDecimal("40.00")), afterPayment.outstandingAmount());

		mockMvc.perform(post("/api/payments/{id}/void", paymentId)
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content("{\"reason\":\"Duplicate entry in synthetic test\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.voidedAt").isNotEmpty())
				.andExpect(jsonPath("$.voidReason").value("Duplicate entry in synthetic test"));
		mockMvc.perform(post("/api/payments/{id}/void", paymentId)
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"reason\":\"Duplicate second void attempt\"}"))
				.andExpect(status().isConflict());
		mockMvc.perform(post("/api/payments/{id}/void", paymentId)
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"reason\":\"  \"}"))
				.andExpect(status().isBadRequest());

		MvcResult currentBillResult = mockMvc.perform(get("/api/bills/{id}", bill.id()).with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.amountPaid").value("0.00"))
				.andExpect(jsonPath("$.outstandingAmount").value("100.00"))
				.andExpect(jsonPath("$.paymentStatus").value("UNPAID"))
				.andReturn();
		String updatedAt = objectMapper.readTree(currentBillResult.getResponse().getContentAsString())
				.get("updatedAt").asText();
		mockMvc.perform(delete("/api/bills/{id}", bill.id())
						.with(databaseUser())
						.with(csrf())
						.param("updatedAt", updatedAt))
				.andExpect(status().isConflict());
		mockMvc.perform(get("/api/bills/{id}/payments", bill.id()).with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.items[0].voidedAt").isNotEmpty());
		mockMvc.perform(get("/api/bills/{id}/payments", bill.id())
						.with(databaseUser())
						.param("includeVoided", "false"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(0));
		var afterVoid = asActor(dashboardService::loadDashboard);
		assertEquals(before.totalAmountPaid(), afterVoid.totalAmountPaid());
		assertEquals(before.outstandingAmount(), afterVoid.outstandingAmount());
		assertEquals(2, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM payment_audit_events WHERE payment_id = ?", Long.class, paymentId));
		assertEquals(1, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM payments WHERE id = ?", Long.class, paymentId));
	}

	@Test
	void concurrentPaymentsCannotOverdrawAndConcurrentRetriesShareOnePayment() throws Exception {
		BillResponse bill = createBill("concurrent", "100.00");
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			String sharedKey = "same-key-" + UUID.randomUUID();
			PaymentCreateRequest sameRequest = new PaymentCreateRequest(
					bill.id(), new BigDecimal("10.00"), today(), null, null);
			Future<Long> firstRetry = executor.submit(() -> recordAfter(start, sameRequest, sharedKey));
			Future<Long> secondRetry = executor.submit(() -> recordAfter(start, sameRequest, sharedKey));
			start.countDown();
			long firstId = firstRetry.get();
			long secondId = secondRetry.get();
			assertEquals(firstId, secondId);
			assertEquals(1, jdbcTemplate.queryForObject(
					"SELECT COUNT(*) FROM payments WHERE bill_id = ?", Long.class, bill.id()));
		}
		finally {
			executor.shutdownNow();
		}

		CountDownLatch competingStart = new CountDownLatch(1);
		ExecutorService competingExecutor = Executors.newFixedThreadPool(2);
		try {
			PaymentCreateRequest sixty = new PaymentCreateRequest(
					bill.id(), new BigDecimal("60.00"), today(), null, null);
			List<Future<?>> futures = new ArrayList<>();
			futures.add(competingExecutor.submit(() -> recordAfter(
					competingStart, sixty, "compete-a-" + UUID.randomUUID())));
			futures.add(competingExecutor.submit(() -> recordAfter(
					competingStart, sixty, "compete-b-" + UUID.randomUUID())));
			competingStart.countDown();
			int successful = 0;
			int rejected = 0;
			for (Future<?> future : futures) {
				try {
					future.get();
					successful++;
				}
				catch (ExecutionException exception) {
					assertInstanceOf(
							PaymentManagementService.PaymentExceedsOutstandingException.class,
							exception.getCause());
					rejected++;
				}
			}
			assertEquals(1, successful);
			assertEquals(1, rejected);
			assertEquals(new BigDecimal("70.00"), jdbcTemplate.queryForObject(
					"SELECT SUM(amount) FROM payments WHERE bill_id = ? AND voided_at IS NULL",
					BigDecimal.class,
					bill.id()));
		}
		finally {
			competingExecutor.shutdownNow();
		}
	}

	@Test
	void paymentAndAuditWritesRollbackTogether() {
		BillResponse bill = createBill("rollback", "50.00");
		String key = "rollback-" + UUID.randomUUID();
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		assertThrows(IllegalStateException.class, () -> asActor(() -> transaction.execute(status -> {
			paymentManagementService.record(
					new PaymentCreateRequest(bill.id(), new BigDecimal("25.00"), today(), null, null),
					key,
					actor);
			throw new IllegalStateException("rollback test");
		})));
		assertEquals(0, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM payments WHERE bill_id = ?", Long.class, bill.id()));
		assertEquals(0, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM payment_audit_events WHERE bill_id = ?", Long.class, bill.id()));
		assertEquals(bill.updatedAt(),
				asActor(() -> billManagementService.get(bill.id())).updatedAt());
	}

	@Test
	void paymentEndpointsRequireRoleCsrfAndRenderProtectedPage() throws Exception {
		mockMvc.perform(get("/api/payments").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("unauthorized"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL,
						org.hamcrest.Matchers.containsString("no-store")));
		mockMvc.perform(get("/api/payments")
						.with(user("payment-admin").roles("ADMIN"))
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("forbidden"));
		mockMvc.perform(get("/api/payments")
						.with(databaseUser())
						.param("size", "101"))
				.andExpect(status().isBadRequest());

		BillResponse bill = createBill("csrf", "10.00");
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.header("Idempotency-Key", "actor-field-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), null, today())
								.replace("\"paymentDate\":", "\"recordedBy\": 999, \"paymentDate\":")))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), null, today())))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/payments")
						.with(databaseUser())
						.header("Idempotency-Key", "csrf-" + UUID.randomUUID())
						.contentType(MediaType.APPLICATION_JSON)
						.content(paymentBody(bill.id(), null, today())))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("forbidden"));
		mockMvc.perform(get("/payments").with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Payment history")))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("/js/payments.js")));
	}

	private long recordAfter(
			CountDownLatch start,
			PaymentCreateRequest request,
			String idempotencyKey) throws Exception {
		start.await();
		return asActor(() -> paymentManagementService.record(request, idempotencyKey, actor)).id();
	}

	private BillResponse createBill(String suffix, String amount) {
		LocalDate today = today();
		return asActor(() -> billManagementService.create(
					new BillCreateRequest(
							documentPrefix + suffix,
							"0007",
							today,
							today.plusDays(10),
							new BigDecimal(amount),
							"synthetic payment integration fixture"),
					actor));
	}

	private <T> T asActor(Supplier<T> operation) {
		SecurityContext previous = SecurityContextHolder.getContext();
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(actor);
		SecurityContextHolder.setContext(context);
		try {
			return operation.get();
		}
		finally {
			SecurityContextHolder.setContext(previous);
		}
	}

	private LocalDate today() {
		return LocalDate.now(BUSINESS_ZONE);
	}

	private String paymentBody(long billId, String amount, LocalDate date) {
		String amountField = amount == null ? "" : "\"amount\": " + amount + ",";
		return """
				{
				  "billId": %d,
				  %s
				  "paymentDate": "%s",
				  "referenceNumber": "synthetic-reference",
				  "remarks": "synthetic payment test"
				}
				""".formatted(billId, amountField, date);
	}

	private RequestPostProcessor databaseUser() {
		return user(userDetailsService.loadUserByUsername(username));
	}
}
