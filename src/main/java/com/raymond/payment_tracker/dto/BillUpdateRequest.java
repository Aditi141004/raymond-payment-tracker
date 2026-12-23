package com.raymond.payment_tracker.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.JsonNode;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record BillUpdateRequest(
		@NotBlank @Size(max = 100) String departmentCode,
		@NotNull LocalDate docDate,
		@NotNull LocalDate dueDate,
		@NotNull @DecimalMin(value = "0.00", inclusive = false) @Digits(integer = 17, fraction = 2)
		BigDecimal billAmount,
		@Size(max = 5000) String remarks,
		@NotNull Instant expectedUpdatedAt) {

	@JsonAnySetter
	public void rejectUnknownProperty(String property, JsonNode value) {
		throw new IllegalArgumentException("Request contains an unsupported field.");
	}
}
