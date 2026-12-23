package com.raymond.payment_tracker.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.validation.ConstraintViolationException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.raymond.payment_tracker.config.ExcelImportProperties;
import com.raymond.payment_tracker.dto.BillCreateRequest;
import com.raymond.payment_tracker.dto.ExcelImportDetailsResponse;
import com.raymond.payment_tracker.dto.ExcelImportHistoryResponse;
import com.raymond.payment_tracker.dto.ExcelImportInspectionResponse;
import com.raymond.payment_tracker.dto.ExcelImportRowResponse;
import com.raymond.payment_tracker.dto.ExcelImportSummaryResponse;
import com.raymond.payment_tracker.enums.ExcelImportRowStatus;
import com.raymond.payment_tracker.enums.ExcelImportStatus;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.BillAuditRepository;
import com.raymond.payment_tracker.repository.BillAuditRepository.AuditEvent;
import com.raymond.payment_tracker.repository.ExcelImportRepository;
import com.raymond.payment_tracker.repository.ExcelImportRepository.BillToInsert;
import com.raymond.payment_tracker.repository.ExcelImportRepository.StagedRow;
import com.raymond.payment_tracker.repository.UserRepository;

@Service
@PreAuthorize("hasRole('USER')")
public class ExcelImportService {

	private static final int DEFAULT_PAGE_SIZE = 25;

	private final ExcelWorkbookParser workbookParser;
	private final ExcelImportRepository importRepository;
	private final UserRepository userRepository;
	private final BillAuditRepository auditRepository;
	private final BillManagementService billManagementService;
	private final ExcelImportProperties properties;
	private final ObjectMapper objectMapper;

	public ExcelImportService(
			ExcelWorkbookParser workbookParser,
			ExcelImportRepository importRepository,
			UserRepository userRepository,
			BillAuditRepository auditRepository,
			BillManagementService billManagementService,
			ExcelImportProperties properties,
			ObjectMapper objectMapper) {
		this.workbookParser = workbookParser;
		this.importRepository = importRepository;
		this.userRepository = userRepository;
		this.auditRepository = auditRepository;
		this.billManagementService = billManagementService;
		this.properties = properties;
		this.objectMapper = objectMapper;
	}

	public ExcelImportInspectionResponse inspect(MultipartFile file) {
		return workbookParser.inspect(file);
	}

	public ExcelImportDetailsResponse stage(
			MultipartFile file,
			String departmentCode,
			String worksheetName,
			Integer headerRow,
			Integer billDocColumn,
			Integer docDateColumn,
			Integer dueDateColumn,
			Integer billAmountColumn,
			Authentication authentication) {
		requireDepartmentCode(departmentCode);
		User actor = requireActor(authentication);
		ExcelWorkbookParser.ParsedWorkbook parsed = workbookParser.parse(
				file,
				worksheetName,
				headerRow,
				billDocColumn,
				docDateColumn,
				dueDateColumn,
				billAmountColumn);
		List<StagedRow> rows = validateAndClassify(parsed.rows(), departmentCode);
		String mappingJson;
		try {
			mappingJson = objectMapper.writeValueAsString(parsed.mapping());
		}
		catch (JacksonException exception) {
			throw new ExcelImportRepository.ExcelImportStorageException(exception);
		}
		var stagedImport = importRepository.createStaged(
				departmentCode,
				parsed.originalFilename(),
				parsed.fileHash(),
				actor.id(),
				parsed.worksheetName(),
				parsed.headerRow(),
				mappingJson,
				rows);
		return importRepository.findDetails(stagedImport.id(), 0, pageSize(DEFAULT_PAGE_SIZE));
	}

	@Transactional(readOnly = true)
	public ExcelImportHistoryResponse history(int page, int size) {
		validatePagination(page, size);
		return importRepository.findHistory(page, size);
	}

	@Transactional(readOnly = true)
	public ExcelImportDetailsResponse details(long importId, int page, int size) {
		validatePagination(page, size);
		return importRepository.findDetails(importId, page, size);
	}

	@Transactional
	public ExcelImportDetailsResponse confirm(long importId, boolean acknowledgeIssues, Authentication authentication) {
		User actor = requireActor(authentication);
		var current = importRepository.lockImport(importId);
		if (current.status() == ExcelImportStatus.COMPLETED) {
			return importRepository.findDetails(importId, 0, pageSize(DEFAULT_PAGE_SIZE));
		}
		if (current.status() != ExcelImportStatus.STAGED) {
			throw new ExcelImportRepository.InvalidImportStateException();
		}

		importRepository.markProcessing(importId);
		importRepository.lockMatchingBills(importId);
		importRepository.revalidateExistingBills(importId);
		requireAcknowledgementIfNeeded(importId, acknowledgeIssues);

		List<BillToInsert> inserted = importRepository.insertNewBills(importId);
		importRepository.markInsertedRows(importId, inserted);
		importRepository.lockMatchingBills(importId);
		importRepository.revalidateExistingBills(importId);
		requireAcknowledgementIfNeeded(importId, acknowledgeIssues);
		auditRepository.recordBatch(inserted.stream()
				.map(bill -> importAuditEvent(importId, actor.username(), bill))
				.toList());
		importRepository.completeImport(importId);
		return importRepository.findDetails(importId, 0, pageSize(DEFAULT_PAGE_SIZE));
	}

	@Transactional
	public ExcelImportDetailsResponse cancel(long importId) {
		importRepository.cancel(importId);
		return importRepository.findDetails(importId, 0, pageSize(DEFAULT_PAGE_SIZE));
	}

	private List<StagedRow> validateAndClassify(
			List<ExcelWorkbookParser.ParsedRow> parsedRows,
			String departmentCode) {
		Set<String> billDocuments = new LinkedHashSet<>();
		List<StagedRow> stagedRows = new ArrayList<>(parsedRows.size());
		for (ExcelWorkbookParser.ParsedRow row : parsedRows) {
			String errorCode = row.errorCode();
			String errorMessage = row.errorMessage();
			ExcelImportRowStatus status;
			if (errorCode != null) {
				status = ExcelImportRowStatus.INVALID;
			}
			else {
				try {
					billManagementService.validateForImport(new BillCreateRequest(
							row.billDoc(),
							departmentCode,
							row.docDate(),
							row.dueDate(),
							row.amount(),
							null));
					if (!billDocuments.add(row.billDoc())) {
						status = ExcelImportRowStatus.DUPLICATE;
						errorCode = "DUPLICATE_IN_WORKBOOK";
						errorMessage = "The Bill Doc appears more than once in this workbook.";
					}
					else {
						status = ExcelImportRowStatus.STAGED;
					}
				}
				catch (ConstraintViolationException | IllegalArgumentException exception) {
					status = ExcelImportRowStatus.INVALID;
					errorCode = "INVALID_ROW_DATA";
					errorMessage = "Required bill values are missing or invalid.";
				}
			}
			stagedRows.add(new StagedRow(
					row.rowNumber(),
					row.billDoc(),
					row.docDate(),
					row.dueDate(),
					row.amount(),
					status,
					errorCode,
					errorMessage));
		}
		return List.copyOf(stagedRows);
	}

	private void requireAcknowledgementIfNeeded(long importId, boolean acknowledgeIssues) {
		if (!acknowledgeIssues && importRepository.countIssues(importId) > 0) {
			throw new AcknowledgementRequiredException();
		}
	}

	private static AuditEvent importAuditEvent(long importId, String username, BillToInsert bill) {
		Map<String, Object> after = new LinkedHashMap<>();
		after.put("billDoc", bill.billDoc());
		after.put("departmentCode", bill.departmentCode());
		after.put("docDate", bill.docDate());
		after.put("dueDate", bill.dueDate());
		after.put("billAmount", bill.amount());
		after.put("source", "EXCEL_IMPORT");
		after.put("importId", importId);
		return new AuditEvent(bill.id(), username, "CREATE", Map.of("after", after));
	}

	private User requireActor(Authentication authentication) {
		if (authentication == null || !authentication.isAuthenticated()
				|| authentication.getName() == null || authentication.getName().isBlank()) {
			throw new IllegalStateException("An authenticated actor is required.");
		}
		User actor = userRepository.findByUsername(authentication.getName())
				.orElseThrow(() -> new IllegalStateException("An authenticated actor is required."));
		if (!actor.enabled()) {
			throw new IllegalStateException("An enabled actor is required.");
		}
		return actor;
	}

	private static void requireDepartmentCode(String departmentCode) {
		if (departmentCode == null || departmentCode.isBlank() || departmentCode.length() > 100) {
			throw new IllegalArgumentException("A valid department code is required.");
		}
	}

	private int pageSize(int requestedSize) {
		return Math.min(requestedSize, properties.getMaxPreviewPageSize());
	}

	private void validatePagination(int page, int size) {
		if (page < 0 || size < 1 || size > properties.getMaxPreviewPageSize()
				|| (long) page * size > 100_000) {
			throw new IllegalArgumentException("Invalid import pagination.");
		}
	}

	public static class AcknowledgementRequiredException extends RuntimeException {
		public AcknowledgementRequiredException() {
			super("Acknowledge the ineligible rows before confirming this import.");
		}
	}
}
