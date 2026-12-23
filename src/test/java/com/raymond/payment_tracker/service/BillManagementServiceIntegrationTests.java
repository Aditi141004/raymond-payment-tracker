package com.raymond.payment_tracker.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;

import jakarta.validation.ConstraintViolationException;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.dto.BillCreateRequest;
import com.raymond.payment_tracker.dto.BillResponse;
import com.raymond.payment_tracker.dto.BillRestoreRequest;
import com.raymond.payment_tracker.dto.BillUpdateRequest;
import com.raymond.payment_tracker.enums.DueStatus;
import com.raymond.payment_tracker.enums.PaymentStatus;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.BillAuditRepository;
import com.raymond.payment_tracker.repository.BillRepository;
import com.raymond.payment_tracker.repository.UserRepository;

@IntegrationTest
@WithMockUser(username = "bill-service-test", roles = "USER")
class BillManagementServiceIntegrationTests {

	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

	@Autowired
	private BillManagementService billService;

	@Autowired
	private BillRepository billRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PasswordEncoder passwordEncoder;

	private String documentPrefix;
	private User testUser;
	private Authentication actor;

	@BeforeEach
	void createActor() {
		documentPrefix = "bill-service-test-" + UUID.randomUUID() + "-";
		String username = "bill-service-user-" + UUID.randomUUID();
		testUser = userRepository.create(username, passwordEncoder.encode("synthetic-bill-service-password"));
		actor = new UsernamePasswordAuthenticationToken(
				username, "", List.of(new SimpleGrantedAuthority("ROLE_USER")));
	}

	@AfterEach
	void cleanDatabase() {
		String pattern = documentPrefix + "%";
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
	void validatesRequestsAndAuditsCreateUpdateArchiveAndRestore() {
		LocalDate today = billService.businessDate();
		BillCreateRequest invalidRequest = new BillCreateRequest(
				" ", "0007", today, today, new BigDecimal("10.00"), null);
		assertThrows(ConstraintViolationException.class, () -> billService.create(invalidRequest, actor));
		assertEquals(0, auditCount());

		BillCreateRequest request = createRequest("000041", "100.00", today.plusDays(4));
		BillResponse created = billService.create(request, actor);
		assertEquals(request.billDoc(), created.billDoc());
		assertEquals(PaymentStatus.UNPAID, created.paymentStatus());
		assertEquals(request.docDate(), created.docDate());
		assertEquals(1, auditCount());
		assertEquals(testUser.username(), auditActor(created.id()));

		BillUpdateRequest update = new BillUpdateRequest(
				"0008", today, today.plusDays(5), new BigDecimal("125.00"), "updated", created.updatedAt());
		BillResponse updated = billService.update(created.id(), update, actor);
		assertEquals(request.billDoc(), updated.billDoc());
		assertEquals(new BigDecimal("125.00"), updated.billAmount());
		assertEquals(2, auditCount());
		assertThrows(BillRepository.StaleBillException.class,
				() -> billService.update(created.id(), update, actor));
		assertEquals(2, auditCount());

		BillResponse archived = billService.archive(created.id(), updated.updatedAt(), actor);
		assertTrue(archived.archivedAt() != null);
		BillResponse restored = billService.restore(
				created.id(), new BillRestoreRequest(archived.updatedAt()), actor);
		assertNull(restored.archivedAt());
		assertEquals(4, auditCount());
		assertEquals(List.of("CREATE", "UPDATE", "ARCHIVE", "RESTORE"), auditActions(created.id()));
	}

	@Test
	void calculatesAsiaKolkataICDBoundariesAndSuppressesICDForSettledBills() {
		LocalDate today = LocalDate.now(BUSINESS_ZONE);
		int[] dayOffsets = {-15, -14, -8, -7, -4, -3, -1, 0, 1};
		for (int dayOffset : dayOffsets) {
			BillResponse response = billService.create(
					createRequest("icd-" + dayOffset, "25.00", today.minusDays(dayOffset)), actor);
			assertEquals((long) dayOffset, response.icd());
			assertEquals(
					dayOffset < 0 ? DueStatus.UPCOMING
							: dayOffset == 0 ? DueStatus.DUE_TODAY : DueStatus.OVERDUE,
					response.dueStatus());
		}

		BillResponse paid = billService.create(
				createRequest("settled", "25.00", today.minusDays(1)), actor);
		jdbcTemplate.update(
				"INSERT INTO payments (bill_id, amount, payment_date, recorded_by) "
						+ "VALUES (?, ?, ?, ?)",
				paid.id(), new BigDecimal("25.00"), today, testUser.id());
		BillResponse settled = billService.get(paid.id());
		assertEquals(PaymentStatus.PAID, settled.paymentStatus());
		assertEquals(DueStatus.SETTLED, settled.dueStatus());
		assertNull(settled.icd());
	}

	@Test
	void auditFailureRollsBackTheFinancialMutation() {
		LocalDate today = billService.businessDate();
		BillResponse created = billService.create(
				createRequest("audit-rollback", "100.00", today.plusDays(2)), actor);
		Authentication invalidAuditActor = new UsernamePasswordAuthenticationToken(
				"x".repeat(101), "", List.of(new SimpleGrantedAuthority("ROLE_USER")));
		BillUpdateRequest update = new BillUpdateRequest(
				"0008", today, today.plusDays(3), new BigDecimal("125.00"), "should roll back",
				created.updatedAt());

		assertThrows(BillAuditRepository.AuditPersistenceException.class,
				() -> billService.update(created.id(), update, invalidAuditActor));
		assertEquals(new BigDecimal("100.00"), billRepository.findById(created.id()).orElseThrow().billAmount());
		assertEquals(created.updatedAt(), billRepository.findById(created.id()).orElseThrow().updatedAt());
		assertEquals(1, auditCount());
	}

	private BillCreateRequest createRequest(String billDoc, String amount, LocalDate dueDate) {
		LocalDate today = billService.businessDate();
		return new BillCreateRequest(
				documentPrefix + billDoc,
				"0007",
				today,
				dueDate,
				new BigDecimal(amount),
				"synthetic service test");
	}

	private long auditCount() {
		return jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bill_audit_events WHERE bill_id IN "
						+ "(SELECT id FROM bills WHERE bill_doc LIKE ?)",
				Long.class, documentPrefix + "%");
	}

	private String auditActor(long billId) {
		return jdbcTemplate.queryForObject(
				"SELECT actor_username FROM bill_audit_events WHERE bill_id = ? AND action = 'CREATE'",
				String.class, billId);
	}

	private List<String> auditActions(long billId) {
		return jdbcTemplate.queryForList(
				"SELECT action FROM bill_audit_events WHERE bill_id = ? ORDER BY id",
				String.class, billId);
	}
}
