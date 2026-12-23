package com.raymond.payment_tracker.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.UserRepository;

@IntegrationTest
class BillApiIntegrationTests {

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

	private String username;
	private String documentPrefix;
	private User testUser;

	@BeforeEach
	void createDatabaseUser() {
		username = "bill-api-user-" + UUID.randomUUID();
		documentPrefix = "api-bill-" + UUID.randomUUID() + "-";
		testUser = userRepository.create(username, passwordEncoder.encode("synthetic-bill-api-password"));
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
	void unauthenticatedAndInsufficientlyPrivilegedRequestsReturnJsonWithoutCaching() throws Exception {
		mockMvc.perform(get("/api/bills").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.code").value("unauthorized"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL,
						org.hamcrest.Matchers.containsString("no-store")));

		mockMvc.perform(get("/api/bills").with(user("insufficient").roles("ADMIN")))
				.andExpect(status().isForbidden())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.code").value("forbidden"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL,
						org.hamcrest.Matchers.containsString("no-store")));
	}

	@Test
	void billsPageRendersTheProtectedManagementInterface() throws Exception {
		mockMvc.perform(get("/bills").with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Create bill")))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Bill results")))
				.andExpect(content().string(org.hamcrest.Matchers.containsString("/js/bills.js")));
	}

	@Test
	void crudFilteringDepartmentsAuditAndSoftDeleteUseCsrfAndSafeJsonResponses() throws Exception {
		String billDoc = documentPrefix + "000045";
		LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
		String createBody = """
				{
				  "billDoc": "%s",
				  "departmentCode": "0007",
				  "docDate": "%s",
				  "dueDate": "%s",
				  "billAmount": 250.50,
				  "remarks": "synthetic API integration fixture"
				}
				""".formatted(billDoc, today, today.plusDays(15));

		MvcResult createResult = mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content(createBody))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.billDoc").value(billDoc))
				.andExpect(jsonPath("$.departmentCode").value("0007"))
				.andExpect(jsonPath("$.billAmount").value("250.50"))
				.andExpect(jsonPath("$.paymentStatus").value("UNPAID"))
				.andExpect(jsonPath("$.dueStatus").value("UPCOMING"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL,
						org.hamcrest.Matchers.containsString("no-store")))
				.andReturn();
		JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
		long billId = created.get("id").asLong();
		String originalUpdatedAt = created.get("updatedAt").asText();

		mockMvc.perform(get("/api/bills/{id}", billId)
						.with(databaseUser())
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.billDoc").value(billDoc))
				.andExpect(jsonPath("$.icd").value(org.hamcrest.Matchers.lessThan(0)));
		mockMvc.perform(get("/api/bills")
						.with(databaseUser())
						.param("search", billDoc)
						.param("departmentCode", "0007")
						.param("paymentStatus", "UNPAID")
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.items[0].billDoc").value(billDoc));
		mockMvc.perform(get("/api/bills/departments")
						.with(databaseUser())
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.departments").isArray());

		mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content(createBody))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("bill_conflict"));

		String updateBody = """
				{
				  "departmentCode": "0008",
				  "docDate": "%s",
				  "dueDate": "%s",
				  "billAmount": 300.00,
				  "remarks": "updated synthetic API fixture",
				  "expectedUpdatedAt": "%s"
				}
				""".formatted(today, today.plusDays(40), originalUpdatedAt);
		MvcResult updateResult = mockMvc.perform(patch("/api/bills/{id}", billId)
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content(updateBody))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.billDoc").value(billDoc))
				.andExpect(jsonPath("$.departmentCode").value("0008"))
				.andExpect(jsonPath("$.billAmount").value("300.00"))
				.andReturn();
		JsonNode updated = objectMapper.readTree(updateResult.getResponse().getContentAsString());

		mockMvc.perform(patch("/api/bills/{id}", billId)
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content(updateBody))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("bill_conflict"));

		MvcResult archivedResult = mockMvc.perform(delete("/api/bills/{id}", billId)
						.with(databaseUser())
						.with(csrf())
						.param("updatedAt", updated.get("updatedAt").asText())
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.archivedAt").isNotEmpty())
				.andReturn();
		JsonNode archived = objectMapper.readTree(archivedResult.getResponse().getContentAsString());
		mockMvc.perform(get("/api/bills")
						.with(databaseUser())
						.param("search", billDoc))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(0));
		mockMvc.perform(get("/api/bills")
						.with(databaseUser())
						.param("search", billDoc)
						.param("includeArchived", "true"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1));
		mockMvc.perform(post("/api/bills/{id}/restore", billId)
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content("{\"expectedUpdatedAt\":\"%s\"}".formatted(archived.get("updatedAt").asText())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.archivedAt").value(org.hamcrest.Matchers.nullValue()));
		mockMvc.perform(get("/api/bills")
						.with(databaseUser())
						.param("search", billDoc))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1));

		assertEquals(4, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bill_audit_events WHERE bill_id = ?", Long.class, billId));
		assertEquals(username, jdbcTemplate.queryForObject(
				"SELECT actor_username FROM bill_audit_events WHERE bill_id = ? AND action = 'CREATE'",
				String.class, billId));
	}

	@Test
	void rejectsUnknownFieldsValidationMissingCsrfAndOversizedBodies() throws Exception {
		String baseBody = """
				{
				  "billDoc": "%s",
				  "departmentCode": "0007",
				  "docDate": "2026-12-23",
				  "dueDate": "2027-01-15",
				  "billAmount": 10.00
				}
				""".formatted(documentPrefix + "unknown");
		mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content(baseBody.replace("\"billDoc\":", "\"id\": 7, \"billDoc\":")))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("invalid_request"));

		mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"billDoc\":\"" + documentPrefix + "invalid\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("validation_failed"));

		mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content(baseBody.replace("\"billAmount\": 10.00", "\"billAmount\": 0.00")))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("validation_failed"));

		mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.contentType(MediaType.APPLICATION_JSON)
						.content(baseBody))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("forbidden"))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL,
						org.hamcrest.Matchers.containsString("no-store")));

		String oversizedBody = "x".repeat(16 * 1024 + 1);
		mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content(oversizedBody))
				.andExpect(status().isPayloadTooLarge())
				.andExpect(jsonPath("$.code").value("request_too_large"));

		assertEquals(0, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bills WHERE bill_doc LIKE ?", Long.class, documentPrefix + "%"));
	}

	@Test
	void paymentRowsRejectArchiveAndAmountReductionWithoutPartialAuditWrites() throws Exception {
		LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
		String billDoc = documentPrefix + "paid";
		String createBody = """
				{
				  "billDoc": "%s",
				  "departmentCode": "0007",
				  "docDate": "%s",
				  "dueDate": "%s",
				  "billAmount": 100.00
				}
				""".formatted(billDoc, today, today.plusDays(10));
		MvcResult createdResult = mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content(createBody))
				.andExpect(status().isCreated())
				.andReturn();
		JsonNode created = objectMapper.readTree(createdResult.getResponse().getContentAsString());
		long billId = created.get("id").asLong();
		String updatedAt = created.get("updatedAt").asText();
		jdbcTemplate.update(
				"INSERT INTO payments (bill_id, amount, payment_date, recorded_by) VALUES (?, ?, ?, ?)",
				billId, new BigDecimal("75.00"), today, testUser.id());

		String reductionBody = """
				{
				  "departmentCode": "0007",
				  "docDate": "%s",
				  "dueDate": "%s",
				  "billAmount": 60.00,
				  "remarks": null,
				  "expectedUpdatedAt": "%s"
				}
				""".formatted(today, today.plusDays(10), updatedAt);
		mockMvc.perform(patch("/api/bills/{id}", billId)
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content(reductionBody))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("bill_conflict"));
		mockMvc.perform(delete("/api/bills/{id}", billId)
						.with(databaseUser())
						.with(csrf())
						.param("updatedAt", updatedAt))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("bill_conflict"));

		assertEquals(new BigDecimal("100.00"), jdbcTemplate.queryForObject(
				"SELECT bill_amount FROM bills WHERE id = ?", BigDecimal.class, billId));
		assertEquals(0, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bills WHERE id = ? AND archived_at IS NOT NULL",
				Long.class, billId));
		assertEquals(1, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bill_audit_events WHERE bill_id = ?", Long.class, billId));
	}

	@Test
	void returnsLargeFinancialValuesAsExactDecimalStrings() throws Exception {
		LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
		String billDoc = documentPrefix + "precision";
		String createBody = """
				{
				  "billDoc": "%s",
				  "departmentCode": "0007",
				  "docDate": "%s",
				  "dueDate": "%s",
				  "billAmount": 99999999999999999.99
				}
				""".formatted(billDoc, today, today.plusDays(10));
		MvcResult createdResult = mockMvc.perform(post("/api/bills")
						.with(databaseUser())
						.with(csrf())
						.contentType(MediaType.APPLICATION_JSON)
						.accept(MediaType.APPLICATION_JSON)
						.content(createBody))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.billAmount").value("99999999999999999.99"))
				.andReturn();
		long billId = objectMapper.readTree(createdResult.getResponse().getContentAsString())
				.get("id").asLong();
		jdbcTemplate.update(
				"INSERT INTO payments (bill_id, amount, payment_date, recorded_by) VALUES (?, ?, ?, ?)",
				billId, new BigDecimal("0.01"), today, testUser.id());

		mockMvc.perform(get("/api/bills/{id}", billId)
						.with(databaseUser())
						.accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.billAmount").value("99999999999999999.99"))
				.andExpect(jsonPath("$.amountPaid").value("0.01"))
				.andExpect(jsonPath("$.outstandingAmount").value("99999999999999999.98"));
	}

	@Test
	void rejectsInvalidFilterValuesAndPaginationWithSafeClientErrors() throws Exception {
		mockMvc.perform(get("/api/bills")
						.with(databaseUser())
						.param("paymentStatus", "UNKNOWN"))
				.andExpect(status().isBadRequest())
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL,
						org.hamcrest.Matchers.containsString("no-store")));
		mockMvc.perform(get("/api/bills")
						.with(databaseUser())
						.param("page", "-1"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/bills")
						.with(databaseUser())
						.param("sortColumn", "bill_amount;DROP TABLE bills"))
				.andExpect(status().isBadRequest());
	}

	private RequestPostProcessor databaseUser() {
		return user(userDetailsService.loadUserByUsername(username));
	}
}
