package com.raymond.payment_tracker.dto;

import java.time.Instant;
import java.util.Map;

import com.raymond.payment_tracker.enums.ExcelImportStatus;

public record ExcelImportSummaryResponse(
		long id,
		String departmentCode,
		String originalFilename,
		ExcelImportStatus status,
		int totalRows,
		Instant createdAt,
		Instant completedAt,
		Map<String, Long> rowCounts) {

	public ExcelImportSummaryResponse {
		rowCounts = Map.copyOf(rowCounts);
	}
}
