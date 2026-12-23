package com.raymond.payment_tracker.dto;

import java.util.List;

public record ExcelImportHistoryResponse(
		List<ExcelImportSummaryResponse> imports,
		int page,
		int size,
		long totalElements,
		long totalPages) {

	public ExcelImportHistoryResponse {
		imports = List.copyOf(imports);
	}
}
