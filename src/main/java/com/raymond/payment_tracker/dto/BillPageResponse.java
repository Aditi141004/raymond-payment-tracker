package com.raymond.payment_tracker.dto;

import java.util.List;

public record BillPageResponse(
		List<BillResponse> items,
		int pageNumber,
		int pageSize,
		long totalElements,
		long totalPages) {

	public BillPageResponse {
		items = List.copyOf(items);
	}
}
