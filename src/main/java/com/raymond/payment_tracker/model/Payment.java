package com.raymond.payment_tracker.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record Payment(
		Long id,
		Long billId,
		BigDecimal amount,
		LocalDate paymentDate,
		String referenceNumber,
		String remarks,
		Long recordedBy,
		Instant createdAt,
		Instant updatedAt,
		Instant voidedAt,
		Long voidedBy,
		String voidReason) {
}
