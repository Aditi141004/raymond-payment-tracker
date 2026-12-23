package com.raymond.payment_tracker.dto;

import java.util.List;

public record DepartmentCodesResponse(List<String> departments) {

	public DepartmentCodesResponse {
		departments = List.copyOf(departments);
	}
}
