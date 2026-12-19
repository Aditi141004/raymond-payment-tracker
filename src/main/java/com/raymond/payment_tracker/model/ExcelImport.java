package com.raymond.payment_tracker.model;

import java.time.Instant;

import com.raymond.payment_tracker.enums.ExcelImportStatus;

public record ExcelImport(
		Long id,
		String departmentCode,
		String originalFilename,
		String fileHash,
		ExcelImportStatus status,
		int totalRows,
		Long uploadedBy,
		Instant createdAt,
		Instant completedAt) {
}
