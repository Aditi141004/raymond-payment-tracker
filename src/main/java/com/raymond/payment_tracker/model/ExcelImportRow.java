package com.raymond.payment_tracker.model;

import java.time.Instant;

import com.raymond.payment_tracker.enums.ExcelImportRowStatus;

public record ExcelImportRow(
		Long id,
		Long importId,
		int rowNumber,
		String sourceBillDoc,
		Long billId,
		ExcelImportRowStatus processingStatus,
		String errorCode,
		String errorMessage,
		Instant createdAt) {
}
