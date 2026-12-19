package com.raymond.payment_tracker.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record Bill(
		Long id,
		String billDoc,
		String departmentCode,
		LocalDate docDate,
		LocalDate dueDate,
		BigDecimal billAmount,
		String remarks,
		Instant archivedAt,
		Instant createdAt,
		Instant updatedAt) {
}
