package com.raymond.payment_tracker.dto;

import java.util.Map;

public record ApiErrorResponse(String code, String message, Map<String, String> fieldErrors) {

	public ApiErrorResponse {
		fieldErrors = fieldErrors == null ? Map.of() : Map.copyOf(fieldErrors);
	}
}
