package com.raymond.payment_tracker.dto;

import java.util.List;

public record PaymentPageResponse(
		List<PaymentResponse> items,
		int pageNumber,
		int pageSize,
		long totalElements,
		long totalPages) {

	public PaymentPageResponse {
		items = List.copyOf(items);
	}
}
