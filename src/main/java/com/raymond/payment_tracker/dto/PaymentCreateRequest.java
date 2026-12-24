package com.raymond.payment_tracker.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMin;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.JsonNode;

public record PaymentCreateRequest(
		@Positive long billId,
		@DecimalMin(value = "0.01", inclusive = true)
		@Digits(integer = 17, fraction = 2) BigDecimal amount,
		@NotNull LocalDate paymentDate,
		@Size(max = 1000) String referenceNumber,
		@Size(max = 5000) String remarks) {

	@JsonAnySetter
	public void rejectUnknownProperty(String property, JsonNode value) {
		throw new IllegalArgumentException("Request contains an unsupported field.");
	}
}
