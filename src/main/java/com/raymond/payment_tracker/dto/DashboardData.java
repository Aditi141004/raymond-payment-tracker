package com.raymond.payment_tracker.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.raymond.payment_tracker.enums.DueStatus;
import com.raymond.payment_tracker.enums.PaymentStatus;

public record DashboardData(
		long totalBills,
		BigDecimal totalBillAmount,
		String totalBillAmountDisplay,
		BigDecimal totalAmountPaid,
		String totalAmountPaidDisplay,
		BigDecimal outstandingAmount,
		String outstandingAmountDisplay,
		long upcomingCount,
		long dueTodayCount,
		long overdueCount,
		List<DashboardPriorityBill> priorityBills) {

	public DashboardData {
		priorityBills = List.copyOf(priorityBills);
	}

	public record DashboardPriorityBill(
			long id,
			String billDoc,
			String departmentCode,
			LocalDate dueDate,
			BigDecimal outstandingAmount,
			String outstandingAmountDisplay,
			PaymentStatus paymentStatus,
			DueStatus dueStatus,
			long icd) {
	}
}
