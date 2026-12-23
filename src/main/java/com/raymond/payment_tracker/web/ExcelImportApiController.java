package com.raymond.payment_tracker.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.raymond.payment_tracker.dto.ExcelImportDetailsResponse;
import com.raymond.payment_tracker.dto.ExcelImportHistoryResponse;
import com.raymond.payment_tracker.dto.ExcelImportInspectionResponse;
import com.raymond.payment_tracker.service.ExcelImportService;

@RestController
@RequestMapping("/api/excel-imports")
@PreAuthorize("hasRole('USER')")
public class ExcelImportApiController {

	private final ExcelImportService excelImportService;

	public ExcelImportApiController(ExcelImportService excelImportService) {
		this.excelImportService = excelImportService;
	}

	@PostMapping(path = "/inspect", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ExcelImportInspectionResponse inspect(@RequestPart("file") MultipartFile file) {
		return excelImportService.inspect(file);
	}

	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<ExcelImportDetailsResponse> stage(
			@RequestPart("file") MultipartFile file,
			@RequestParam String departmentCode,
			@RequestParam(required = false) String worksheetName,
			@RequestParam(required = false) Integer headerRow,
			@RequestParam(required = false) Integer billDocColumn,
			@RequestParam(required = false) Integer docDateColumn,
			@RequestParam(required = false) Integer dueDateColumn,
			@RequestParam(required = false) Integer billAmountColumn,
			Authentication authentication) {
		return ResponseEntity.status(HttpStatus.CREATED).body(excelImportService.stage(
				file,
				departmentCode,
				worksheetName,
				headerRow,
				billDocColumn,
				docDateColumn,
				dueDateColumn,
				billAmountColumn,
				authentication));
	}

	@GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	public ExcelImportHistoryResponse history(
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size) {
		return excelImportService.history(page, size);
	}

	@GetMapping(path = "/{importId}", produces = MediaType.APPLICATION_JSON_VALUE)
	public ExcelImportDetailsResponse details(
			@PathVariable long importId,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		return excelImportService.details(importId, page, size);
	}

	@PostMapping(path = "/{importId}/confirm")
	public ExcelImportDetailsResponse confirm(
			@PathVariable long importId,
			@RequestParam(defaultValue = "false") boolean acknowledgeIssues,
			Authentication authentication) {
		return excelImportService.confirm(importId, acknowledgeIssues, authentication);
	}

	@PostMapping(path = "/{importId}/cancel")
	public ExcelImportDetailsResponse cancel(@PathVariable long importId) {
		return excelImportService.cancel(importId);
	}
}
