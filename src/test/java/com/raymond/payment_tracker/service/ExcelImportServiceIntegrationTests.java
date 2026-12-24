package com.raymond.payment_tracker.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.raymond.payment_tracker.config.IntegrationTest;
import com.raymond.payment_tracker.dto.ExcelImportDetailsResponse;
import com.raymond.payment_tracker.enums.ExcelImportRowStatus;
import com.raymond.payment_tracker.enums.ExcelImportStatus;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.BillAuditRepository;
import com.raymond.payment_tracker.repository.ExcelImportRepository;
import com.raymond.payment_tracker.repository.UserRepository;

@IntegrationTest
class ExcelImportServiceIntegrationTests {

	private static final String DEPARTMENT_CODE = "0007";
	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
	private static final String[] HEADER_LABELS = { "Bill Doc", "Document Date", "Due Date", "Bill Amount" };
	@Autowired
	private ExcelImportService importService;

	@Autowired
	private BillManagementService billManagementService;

	@Autowired
	private DashboardService dashboardService;

	@Autowired
	private ExcelImportRepository importRepository;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private UserDetailsService userDetailsService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private MockMvc mockMvc;

	private User testUser;
	private Authentication actor;
	private String username;
	private String firstBillDoc;
	private String secondBillDoc;
	private LocalDate today;

	@BeforeEach
	void createSyntheticActor() {
		username = "excel-import-user-" + UUID.randomUUID();
		String suffix = UUID.randomUUID().toString();
		firstBillDoc = "000041-" + suffix;
		secondBillDoc = "000042-" + suffix;
		today = LocalDate.now(BUSINESS_ZONE);
		testUser = userRepository.create(username, passwordEncoder.encode("synthetic-excel-import-password"));
		actor = new UsernamePasswordAuthenticationToken(
				username, "", List.of(new SimpleGrantedAuthority("ROLE_USER")));
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		SecurityContextHolder.getContext().setAuthentication(actor);
	}

	@AfterEach
	void cleanDatabase() {
		if (testUser != null) {
			List<Long> importIds = jdbcTemplate.queryForList(
					"SELECT id FROM excel_imports WHERE uploaded_by = ?", Long.class, testUser.id());
			for (Long importId : importIds) {
				List<Long> billIds = jdbcTemplate.queryForList(
						"SELECT DISTINCT bill_id FROM excel_import_rows "
								+ "WHERE import_id = ? AND bill_id IS NOT NULL",
						Long.class,
						importId);
				for (Long billId : billIds) {
					jdbcTemplate.update("DELETE FROM bill_audit_events WHERE bill_id = ?", billId);
					jdbcTemplate.update("DELETE FROM payments WHERE bill_id = ?", billId);
				}
			}
			for (Long importId : importIds) {
				jdbcTemplate.update("DELETE FROM excel_import_rows WHERE import_id = ?", importId);
			}
			for (String billDoc : List.of(firstBillDoc, secondBillDoc)) {
				jdbcTemplate.update(
						"DELETE FROM bill_audit_events WHERE bill_id IN (SELECT id FROM bills WHERE bill_doc = ?)",
						billDoc);
				jdbcTemplate.update(
						"DELETE FROM payments WHERE bill_id IN (SELECT id FROM bills WHERE bill_doc = ?)",
						billDoc);
				jdbcTemplate.update("DELETE FROM bills WHERE bill_doc = ?", billDoc);
			}
			for (Long importId : importIds) {
				jdbcTemplate.update("DELETE FROM excel_imports WHERE id = ?", importId);
			}
			jdbcTemplate.update("DELETE FROM users WHERE id = ?", testUser.id());
		}
		SecurityContextHolder.clearContext();
	}

	@Test
	void stagesThenAtomicallyImportsMappedRowsWithExactValuesAndAuditEvents() throws Exception {
		var beforeDashboard = dashboardService.loadDashboard();
		byte[] workbook = standardWorkbook(false, false);
		ExcelImportDetailsResponse staged = stage(workbook);

		assertEquals(ExcelImportStatus.STAGED, staged.excelImport().status());
		assertEquals(2, staged.excelImport().totalRows());
		assertEquals(2L, staged.excelImport().rowCounts().get("STAGED"));
		assertEquals(firstBillDoc, staged.rows().get(0).sourceBillDoc());
		assertEquals(0, staged.rows().get(0).billAmount().compareTo(new BigDecimal("1234.50")));
		assertEquals(0, billCount(firstBillDoc, secondBillDoc));
		assertEquals(beforeDashboard.totalBills(), dashboardService.loadDashboard().totalBills());

		ExcelImportDetailsResponse completed = importService.confirm(staged.excelImport().id(), false, actor);
		assertEquals(ExcelImportStatus.COMPLETED, completed.excelImport().status());
		assertEquals(2L, completed.excelImport().rowCounts().get("INSERTED"));
		assertEquals(0, billAmount(firstBillDoc).compareTo(new BigDecimal("1234.50")));
		assertEquals(DEPARTMENT_CODE, jdbcTemplate.queryForObject(
				"SELECT department_code FROM bills WHERE bill_doc = ?", String.class, firstBillDoc));
		assertEquals(2, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bill_audit_events WHERE actor_username = ? "
						+ "AND changes #>> '{after,source}' = 'EXCEL_IMPORT'",
				Integer.class, username));
		var billPage = billManagementService.list(
				0, 25, firstBillDoc, null, null, null, "billDoc", "ASC", false);
		assertEquals(1, billPage.totalElements());
		var afterDashboard = dashboardService.loadDashboard();
		assertEquals(beforeDashboard.totalBills() + 2, afterDashboard.totalBills());
		assertEquals(beforeDashboard.totalBillAmount().add(new BigDecimal("1259.75")),
				afterDashboard.totalBillAmount());

		ExcelImportDetailsResponse repeated = importService.confirm(staged.excelImport().id(), false, actor);
		assertEquals(ExcelImportStatus.COMPLETED, repeated.excelImport().status());
		assertEquals(2, billCount(firstBillDoc, secondBillDoc));
	}

	@Test
	void reportsExistingConflictsAndInFileDuplicatesAndRequiresAcknowledgement() throws Exception {
		jdbcTemplate.update(
				"INSERT INTO bills (bill_doc, department_code, doc_date, due_date, bill_amount) "
						+ "VALUES (?, ?, ?, ?, ?)",
				firstBillDoc, DEPARTMENT_CODE, today, today.plusDays(2), new BigDecimal("999.00"));
		byte[] workbook = standardWorkbook(true, false);
		ExcelImportDetailsResponse staged = stage(workbook);

		assertEquals(ExcelImportRowStatus.CONFLICT, staged.rows().get(0).status());
		assertEquals(ExcelImportRowStatus.DUPLICATE, staged.rows().get(2).status());
		assertThrows(ExcelImportService.AcknowledgementRequiredException.class,
				() -> importService.confirm(staged.excelImport().id(), false, actor));
		assertEquals(0, billCount(secondBillDoc));

		ExcelImportDetailsResponse completed = importService.confirm(staged.excelImport().id(), true, actor);
		assertEquals(ExcelImportStatus.COMPLETED, completed.excelImport().status());
		assertEquals(1L, completed.excelImport().rowCounts().get("INSERTED"));
		assertEquals(new BigDecimal("999.00"), billAmount(firstBillDoc));
		assertEquals(1, billCount(secondBillDoc));
	}

	@Test
	void rejectsRepeatedStagingButCancellationAllowsASeparateRetry() throws Exception {
		byte[] workbook = standardWorkbook(false, false);
		ExcelImportDetailsResponse staged = stage(workbook);
		assertThrows(ExcelImportRepository.DuplicateWorkbookException.class, () -> stage(workbook));

		ExcelImportDetailsResponse cancelled = importService.cancel(staged.excelImport().id());
		assertEquals(ExcelImportStatus.CANCELLED, cancelled.excelImport().status());
		ExcelImportDetailsResponse retried = stage(workbook);
		assertTrue(retried.excelImport().id() != staged.excelImport().id());
		assertEquals(0, billCount(firstBillDoc, secondBillDoc));
	}

	@Test
	void unchangedBillsAreSkippedWithoutOverwritingOrAuditingThemAgain() throws Exception {
		jdbcTemplate.update(
				"INSERT INTO bills (bill_doc, department_code, doc_date, due_date, bill_amount, remarks) "
						+ "VALUES (?, ?, ?, ?, ?, ?)",
				firstBillDoc,
				DEPARTMENT_CODE,
				today,
				today.plusDays(2),
				new BigDecimal("1234.50"),
				"preserve existing remarks");
		long existingBillId = jdbcTemplate.queryForObject(
				"SELECT id FROM bills WHERE bill_doc = ?", Long.class, firstBillDoc);
		ExcelImportDetailsResponse staged = stage(standardWorkbook(false, false));

		assertEquals(ExcelImportRowStatus.UNCHANGED, staged.rows().get(0).status());
		ExcelImportDetailsResponse completed = importService.confirm(staged.excelImport().id(), false, actor);
		assertEquals(1L, completed.excelImport().rowCounts().get("UNCHANGED"));
		assertEquals(existingBillId, jdbcTemplate.queryForObject(
				"SELECT id FROM bills WHERE bill_doc = ?", Long.class, firstBillDoc));
		assertEquals("preserve existing remarks", jdbcTemplate.queryForObject(
				"SELECT remarks FROM bills WHERE bill_doc = ?", String.class, firstBillDoc));
		assertEquals(0, jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bill_audit_events WHERE bill_id = ?", Integer.class, existingBillId));
		assertEquals(1, billCount(secondBillDoc));
	}

	@Test
	void supportsManualColumnMappingAndKeepsAmbiguousDatesAndFormulasIneligible() throws Exception {
		byte[] manualWorkbook = standardWorkbook(false, false, false);
		ExcelImportDetailsResponse manuallyMapped = importService.stage(
				multipartFile(manualWorkbook),
				DEPARTMENT_CODE,
				"Bills",
				1,
				0,
				1,
				2,
				3,
				actor);
		assertEquals(2L, manuallyMapped.excelImport().rowCounts().get("STAGED"));

		byte[] invalidWorkbook = standardWorkbook(false, true, true);
		ExcelImportDetailsResponse invalid = stage(invalidWorkbook);
		assertEquals(2L, invalid.excelImport().rowCounts().get("INVALID"));
		assertEquals(4, invalid.rows().size());
		assertEquals(0, billCount(firstBillDoc, secondBillDoc));
		assertThrows(ExcelImportService.AcknowledgementRequiredException.class,
				() -> importService.confirm(invalid.excelImport().id(), false, actor));
	}

	@Test
	void concurrentConfirmationIsIdempotentAndDoesNotDuplicateBillsOrAudits() throws Exception {
		ExcelImportDetailsResponse staged = stage(standardWorkbook(false, false));
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<ExcelImportDetailsResponse> first = executor
					.submit(() -> confirmAfterBarrier(staged.excelImport().id(), ready, start));
			Future<ExcelImportDetailsResponse> second = executor
					.submit(() -> confirmAfterBarrier(staged.excelImport().id(), ready, start));
			assertTrue(ready.await(5, TimeUnit.SECONDS));
			start.countDown();
			assertEquals(ExcelImportStatus.COMPLETED, first.get(20, TimeUnit.SECONDS).excelImport().status());
			assertEquals(ExcelImportStatus.COMPLETED, second.get(20, TimeUnit.SECONDS).excelImport().status());
			assertEquals(2, billCount(firstBillDoc, secondBillDoc));
			assertEquals(2, jdbcTemplate.queryForObject(
					"SELECT COUNT(*) FROM bill_audit_events WHERE actor_username = ? "
							+ "AND changes #>> '{after,source}' = 'EXCEL_IMPORT'",
					Integer.class, username));
		} finally {
			start.countDown();
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void auditFailureRollsBackInsertedBillsAndImportState() throws Exception {
		ExcelImportDetailsResponse staged = stage(standardWorkbook(false, false));
		jdbcTemplate.execute("ALTER TABLE bill_audit_events ADD CONSTRAINT "
				+ "chk_test_reject_excel_import_audit CHECK (changes #>> '{after,source}' <> 'EXCEL_IMPORT')");
		try {
			assertThrows(BillAuditRepository.AuditPersistenceException.class,
					() -> importService.confirm(staged.excelImport().id(), false, actor));
			assertEquals(0, billCount(firstBillDoc, secondBillDoc));
			assertEquals(ExcelImportStatus.STAGED, importRepository.lockImport(staged.excelImport().id()).status());
			assertEquals(2, jdbcTemplate.queryForObject(
					"SELECT COUNT(*) FROM excel_import_rows WHERE import_id = ? "
							+ "AND processing_status = 'STAGED'",
					Integer.class, staged.excelImport().id()));
		} finally {
			jdbcTemplate.execute("ALTER TABLE bill_audit_events "
					+ "DROP CONSTRAINT chk_test_reject_excel_import_audit");
		}
	}

	@Test
	void enforcesRoleCsrfNoStoreAndAcceptsMultipartLargerThanJsonLimit() throws Exception {
		SecurityContextHolder.clearContext();
		mockMvc.perform(get("/api/excel-imports"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("unauthorized"));
		mockMvc.perform(get("/api/excel-imports").with(user("not-a-user").roles("ADMIN")))
				.andExpect(status().isForbidden())
				.andExpect(header().string("Cache-Control",
						org.hamcrest.Matchers.containsString("no-store")));
		mockMvc.perform(multipart("/api/excel-imports/inspect")
						.file(multipartFile(standardWorkbook(false, false)))
						.with(databaseUser()))
				.andExpect(status().isForbidden());

		mockMvc.perform(multipart("/api/excel-imports")
						.file(multipartFile(standardWorkbook(false, false)))
						.param("departmentCode", DEPARTMENT_CODE)
						.param("worksheetName", "Bills")
						.param("headerRow", "1")
						.with(databaseUser())
						.with(csrf()))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.excelImport.status").value("STAGED"))
				.andExpect(jsonPath("$.rows[0].sourceBillDoc").value(firstBillDoc))
				.andExpect(jsonPath("$.rows[0].billAmount").value("1234.50"));

		byte[] largeWorkbook = standardWorkbookWithNoise();
		assertTrue(largeWorkbook.length > 16 * 1024);
		mockMvc.perform(multipart("/api/excel-imports/inspect")
						.file(multipartFile(largeWorkbook))
						.with(databaseUser())
						.with(csrf()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.worksheets[0].name").value("Bills"))
				.andExpect(header().string("Cache-Control",
						org.hamcrest.Matchers.containsString("no-store")));
		mockMvc.perform(get("/imports").with(databaseUser()))
				.andExpect(status().isOk())
				.andExpect(content().string(
						containsString("id=\"import-upload-dialog\"")))
				.andExpect(content().string(
						containsString("id=\"stage-workbook\"")));
	}

	@Test
	void inspectionSuggestsAliasesAndRejectsWorkbookOverConfiguredFileLimit() throws Exception {
		var inspection = importService.inspect(multipartFile(standardWorkbook(false, false)));
		assertEquals("Bills", inspection.worksheets().get(0).name());
		assertEquals(Integer.valueOf(0),
				inspection.worksheets().get(0).headerRows().get(0).suggestedMapping().billDocColumn());
		assertEquals(Integer.valueOf(3),
				inspection.worksheets().get(0).headerRows().get(0).suggestedMapping().billAmountColumn());

		byte[] oversized = new byte[10 * 1024 * 1024 + 1];
		assertThrows(ExcelWorkbookParser.UploadTooLargeException.class,
				() -> importService.inspect(multipartFile(oversized)));
	}

	private ExcelImportDetailsResponse stage(byte[] workbook) {
		return importService.stage(
				multipartFile(workbook),
				DEPARTMENT_CODE,
				"Bills",
				1,
				null,
				null,
				null,
				null,
				actor);
	}

	private ExcelImportDetailsResponse confirmAfterBarrier(
			long importId,
			CountDownLatch ready,
			CountDownLatch start) throws InterruptedException {
		SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
		SecurityContextHolder.getContext().setAuthentication(actor);
		ready.countDown();
		try {
			if (!start.await(5, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Concurrent confirmation test did not start.");
			}
			return importService.confirm(importId, false, actor);
		} finally {
			SecurityContextHolder.clearContext();
		}
	}

	private byte[] standardWorkbook(boolean includeDuplicate, boolean invalidRows) throws Exception {
		return standardWorkbook(includeDuplicate, invalidRows, true);
	}

	private byte[] standardWorkbook(boolean includeDuplicate, boolean invalidRows, boolean standardHeaders)
			throws Exception {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			Sheet sheet = workbook.createSheet("Bills");
			Row header = sheet.createRow(0);
			String[] labels = standardHeaders ? HEADER_LABELS
					: new String[] { "Field 1", "Field 2", "Field 3", "Field 4" };
			for (int index = 0; index < labels.length; index++) {
				header.createCell(index).setCellValue(labels[index]);
			}
			CellStyle dateStyle = workbook.createCellStyle();
			dateStyle.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));
			addTextRow(sheet.createRow(1), firstBillDoc, today, today.plusDays(2), "1234.50");
			Row numericDateRow = sheet.createRow(3);
			numericDateRow.createCell(0).setCellValue(secondBillDoc);
			numericDateRow.createCell(1).setCellValue(Date.from(today.atStartOfDay(ZoneOffset.UTC).toInstant()));
			numericDateRow.getCell(1).setCellStyle(dateStyle);
			numericDateRow.createCell(2).setCellValue(today.plusDays(1).format(
					java.time.format.DateTimeFormatter.ofPattern("d-MMM-uuuu", java.util.Locale.ENGLISH)));
			numericDateRow.createCell(3).setCellValue(25.25);
			if (includeDuplicate) {
				addTextRow(sheet.createRow(4), secondBillDoc, today, today.plusDays(1), "25.25");
			}
			if (invalidRows) {
				Row ambiguousDate = sheet.createRow(5);
				ambiguousDate.createCell(0).setCellValue("000043-" + UUID.randomUUID());
				ambiguousDate.createCell(1).setCellValue("01/02/2026");
				ambiguousDate.createCell(2).setCellValue(today.plusDays(1).toString());
				ambiguousDate.createCell(3).setCellValue("40.00");
				Row formula = sheet.createRow(6);
				formula.createCell(0).setCellValue("000044-" + UUID.randomUUID());
				formula.createCell(1).setCellValue(today.toString());
				formula.createCell(2).setCellValue(today.plusDays(1).toString());
				Cell formulaCell = formula.createCell(3);
				formulaCell.setCellFormula("10+2");
			}
			workbook.write(output);
			return output.toByteArray();
		}
	}

	private byte[] standardWorkbook(boolean includeDuplicate, boolean invalidRows, boolean standardHeaders, int unused)
			throws Exception {
		return standardWorkbook(includeDuplicate, invalidRows, standardHeaders);
	}

	private void addTextRow(Row row, String billDoc, LocalDate documentDate, LocalDate dueDate, String amount) {
		row.createCell(0).setCellValue(billDoc);
		row.createCell(1).setCellValue(documentDate.toString());
		row.createCell(2).setCellValue(dueDate.toString());
		row.createCell(3).setCellValue(amount);
	}

	private byte[] standardWorkbookWithNoise() throws Exception {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			Sheet sheet = workbook.createSheet("Bills");
			Row header = sheet.createRow(0);
			for (int index = 0; index < HEADER_LABELS.length; index++) {
				header.createCell(index).setCellValue(HEADER_LABELS[index]);
			}
			Random random = new Random(71);
			String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
			for (int rowIndex = 1; rowIndex <= 80; rowIndex++) {
				Row row = sheet.createRow(rowIndex);
				StringBuilder noise = new StringBuilder(400);
				for (int characterIndex = 0; characterIndex < 400; characterIndex++) {
					noise.append(alphabet.charAt(random.nextInt(alphabet.length())));
				}
				row.createCell(4).setCellValue(noise.toString());
			}
			workbook.write(output);
			return output.toByteArray();
		}
	}

	private MockMultipartFile multipartFile(byte[] bytes) {
		return new MockMultipartFile(
				"file",
				"synthetic.xlsx",
				"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
				bytes);
	}

	private int billCount(String... documents) {
		if (documents.length == 1) {
			return jdbcTemplate.queryForObject(
					"SELECT COUNT(*) FROM bills WHERE bill_doc = ?", Integer.class, documents[0]);
		}
		return jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM bills WHERE bill_doc IN (?, ?)",
				Integer.class,
				documents[0],
				documents[1]);
	}

	private BigDecimal billAmount(String document) {
		return jdbcTemplate.queryForObject(
				"SELECT bill_amount FROM bills WHERE bill_doc = ?", BigDecimal.class, document);
	}

	private RequestPostProcessor databaseUser() {
		return user(userDetailsService.loadUserByUsername(username));
	}

}
