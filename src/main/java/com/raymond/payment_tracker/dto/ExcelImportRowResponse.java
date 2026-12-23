package com.raymond.payment_tracker.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.raymond.payment_tracker.enums.ExcelImportRowStatus;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

public record ExcelImportRowResponse(
		int rowNumber,
		String sourceBillDoc,
		LocalDate docDate,
		LocalDate dueDate,
		@JsonSerialize(using = ToStringSerializer.class) BigDecimal billAmount,
		ExcelImportRowStatus status,
		String errorCode,
		String errorMessage,
		Long billId) {
}
