package com.raymond.payment_tracker.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.dto.BillCreateRequest;
import com.raymond.payment_tracker.dto.BillRestoreRequest;
import com.raymond.payment_tracker.dto.BillUpdateRequest;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.UserRepository;
import com.raymond.payment_tracker.service.BillManagementService;
import com.raymond.payment_tracker.service.DashboardService;

@IntegrationTest
@WithMockUser(username = "dashboard-integration", roles = "USER")
class DashboardIntegrationTests {

	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private BillManagementService billManagementService;

	@Autowired
	private DashboardService dashboardService;

	private String documentPrefix;
	private User testUser;
	private UsernamePasswordAuthenticationToken actor;

	@BeforeEach
	void createSyntheticActor() {
		documentPrefix = "dashboard-test-" + UUID.randomUUID() + "-";
		String username = "dashboard-user-" + UUID.randomUUID();
		testUser = userRepository.create(username, passwordEncoder.encode("synthetic-dashboard-password"));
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
	void dashboardAggregatesAndPriorityListReflectCreateEditArchiveAndRestore() throws Exception {
		var before = dashboardService.loadDashboard();
		LocalDate today = LocalDate.now(BUSINESS_ZONE);
		var overdue = billManagementService.create(
				createRequest("overdue", "100.00", today.minusDays(2)), actor);
		var upcoming = billManagementService.create(
				createRequest("upcoming", "200.00", today.plusDays(2)), actor);
		var dueToday = billManagementService.create(
				createRequest("due-today", "25.00", today), actor);
		jdbcTemplate.update(
				"INSERT INTO payments (bill_id, amount, payment_date, recorded_by) VALUES (?, ?, ?, ?)",
				upcoming.id(), new BigDecimal("50.00"), today, testUser.id());

		var afterCreate = dashboardService.loadDashboard();
		assertEquals(before.totalBills() + 3, afterCreate.totalBills());
		assertEquals(before.totalBillAmount().add(new BigDecimal("325.00")), afterCreate.totalBillAmount());
		assertEquals(before.totalAmountPaid().add(new BigDecimal("50.00")), afterCreate.totalAmountPaid());
		assertEquals(before.outstandingAmount().add(new BigDecimal("275.00")), afterCreate.outstandingAmount());
		assertEquals(before.overdueCount() + 1, afterCreate.overdueCount());
		assertEquals(before.dueTodayCount() + 1, afterCreate.dueTodayCount());
		assertTrue(afterCreate.priorityBills().stream()
				.anyMatch(bill -> bill.billDoc().equals(overdue.billDoc())));
		assertTrue(afterCreate.priorityBills().stream()
				.anyMatch(bill -> bill.billDoc().equals(upcoming.billDoc())),
				() -> "Priority bills were: " + afterCreate.priorityBills());
		assertTrue(afterCreate.priorityBills().stream()
				.anyMatch(bill -> bill.billDoc().equals(dueToday.billDoc())));
		assertTrue(afterCreate.priorityBills().size() <= 5);

		BillUpdateRequest update = new BillUpdateRequest(
				"0008",
				today,
				today.minusDays(2),
				new BigDecimal("125.00"),
				"updated dashboard fixture",
				overdue.updatedAt());
		var edited = billManagementService.update(overdue.id(), update, actor);
		var afterEdit = dashboardService.loadDashboard();
		assertEquals(before.totalBillAmount().add(new BigDecimal("350.00")), afterEdit.totalBillAmount());
		assertEquals(before.outstandingAmount().add(new BigDecimal("300.00")), afterEdit.outstandingAmount());

		var archived = billManagementService.archive(overdue.id(), edited.updatedAt(), actor);
		var afterArchive = dashboardService.loadDashboard();
		assertEquals(before.totalBills() + 2, afterArchive.totalBills());
		assertEquals(before.totalBillAmount().add(new BigDecimal("225.00")), afterArchive.totalBillAmount());
		assertEquals(before.overdueCount(), afterArchive.overdueCount());
		assertFalse(afterArchive.priorityBills().stream()
				.anyMatch(bill -> bill.billDoc().equals(overdue.billDoc())));

		billManagementService.restore(
				overdue.id(),
				new BillRestoreRequest(archived.updatedAt()),
				actor);
		var afterRestore = dashboardService.loadDashboard();
		assertEquals(afterEdit.totalBills(), afterRestore.totalBills());
		assertEquals(afterEdit.totalBillAmount(), afterRestore.totalBillAmount());
		assertEquals(afterEdit.outstandingAmount(), afterRestore.outstandingAmount());

		mockMvc.perform(get("/dashboard")
						.with(user(testUser.username()).roles("USER")))
				.andExpect(status().isOk())
				.andExpect(content().string(org.hamcrest.Matchers.containsString(overdue.billDoc())))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Bills needing attention")))
				.andExpect(header().string("Cache-Control",
						org.hamcrest.Matchers.containsString("no-store")));
	}

	@Test
	void dashboardRequiresTheBillUserRole() throws Exception {
		mockMvc.perform(get("/dashboard").with(user("dashboard-admin").roles("ADMIN")))
				.andExpect(status().isForbidden());
	}

	private BillCreateRequest createRequest(String suffix, String amount, LocalDate dueDate) {
		LocalDate today = LocalDate.now(BUSINESS_ZONE);
		return new BillCreateRequest(
				documentPrefix + suffix,
				"0007",
				today,
				dueDate,
				new BigDecimal(amount),
				"synthetic dashboard integration fixture");
	}
}
