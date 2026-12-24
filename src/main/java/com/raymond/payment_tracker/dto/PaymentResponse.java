package com.raymond.payment_tracker.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

public record PaymentResponse(
		Long id,
		Long billId,
		String billDoc,
		String departmentCode,
		@JsonSerialize(using = ToStringSerializer.class) BigDecimal amount,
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
