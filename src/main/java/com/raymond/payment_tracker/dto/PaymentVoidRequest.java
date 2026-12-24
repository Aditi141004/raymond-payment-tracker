package com.raymond.payment_tracker.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.JsonNode;

public record PaymentVoidRequest(
		@NotBlank @Size(max = 2000) String reason) {

	@JsonAnySetter
	public void rejectUnknownProperty(String property, JsonNode value) {
		throw new IllegalArgumentException("Request contains an unsupported field.");
	}
}
