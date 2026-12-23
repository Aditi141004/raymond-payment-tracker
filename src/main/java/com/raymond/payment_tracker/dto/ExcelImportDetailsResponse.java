package com.raymond.payment_tracker.dto;

import java.util.List;

public record ExcelImportDetailsResponse(
		ExcelImportSummaryResponse excelImport,
		List<ExcelImportRowResponse> rows,
		int page,
		int size,
		long totalElements,
		long totalPages) {

	public ExcelImportDetailsResponse {
		rows = List.copyOf(rows);
	}
}
