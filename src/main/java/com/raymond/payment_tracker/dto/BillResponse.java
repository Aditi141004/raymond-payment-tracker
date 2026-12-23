package com.raymond.payment_tracker.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

import com.raymond.payment_tracker.enums.DueStatus;
import com.raymond.payment_tracker.enums.PaymentStatus;

public record BillResponse(
		Long id,
		String billDoc,
		String departmentCode,
		LocalDate docDate,
		LocalDate dueDate,
		@JsonSerialize(using = ToStringSerializer.class) BigDecimal billAmount,
		String remarks,
		@JsonSerialize(using = ToStringSerializer.class) BigDecimal amountPaid,
		@JsonSerialize(using = ToStringSerializer.class) BigDecimal outstandingAmount,
		PaymentStatus paymentStatus,
		DueStatus dueStatus,
		Long icd,
		Instant archivedAt,
		Instant createdAt,
		Instant updatedAt) {
}
