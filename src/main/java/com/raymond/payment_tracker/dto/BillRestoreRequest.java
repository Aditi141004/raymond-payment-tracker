package com.raymond.payment_tracker.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.JsonNode;

import jakarta.validation.constraints.NotNull;

public record BillRestoreRequest(@NotNull Instant expectedUpdatedAt) {

	@JsonAnySetter
	public void rejectUnknownProperty(String property, JsonNode value) {
		throw new IllegalArgumentException("Request contains an unsupported field.");
	}
}
