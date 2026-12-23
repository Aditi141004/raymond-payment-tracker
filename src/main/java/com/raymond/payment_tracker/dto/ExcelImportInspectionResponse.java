package com.raymond.payment_tracker.dto;

import java.util.List;

public record ExcelImportInspectionResponse(List<WorksheetPreview> worksheets) {

	public ExcelImportInspectionResponse {
		worksheets = List.copyOf(worksheets);
	}

	public record WorksheetPreview(String name, List<HeaderPreview> headerRows) {
		public WorksheetPreview {
			headerRows = List.copyOf(headerRows);
		}
	}

	public record HeaderPreview(int rowNumber, List<String> columns, SuggestedMapping suggestedMapping) {
		public HeaderPreview {
			columns = List.copyOf(columns);
		}
	}

	public record SuggestedMapping(
			Integer billDocColumn,
			Integer docDateColumn,
			Integer dueDateColumn,
			Integer billAmountColumn) {
	}
}
