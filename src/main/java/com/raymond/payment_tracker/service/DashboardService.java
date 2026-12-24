package com.raymond.payment_tracker.service;

import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.raymond.payment_tracker.dto.DashboardData;
import com.raymond.payment_tracker.dto.DashboardData.DashboardPriorityBill;
import com.raymond.payment_tracker.repository.BillRepository;
import com.raymond.payment_tracker.repository.BillRepository.DashboardBill;
import com.raymond.payment_tracker.repository.BillRepository.DashboardSnapshot;
import com.raymond.payment_tracker.enums.DashboardDateBasis;

@Service
@PreAuthorize("hasRole('USER')")
public class DashboardService {

	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

	private final BillRepository billRepository;
	private final Clock billManagementClock;

	public DashboardService(
			BillRepository billRepository,
			@Qualifier("billManagementClock") Clock billManagementClock) {
		this.billRepository = billRepository;
		this.billManagementClock = billManagementClock;
	}

	@Transactional(readOnly = true)
	public DashboardData loadDashboard() {
		return loadDashboard(
				DashboardDateBasis.DOCUMENT_DATE,
				null,
				null);
	}

	@Transactional(readOnly = true)
	public DashboardData loadDashboard(
			DashboardDateBasis dateBasis,
			LocalDate from,
			LocalDate to) {

		DashboardSnapshot snapshot =
				billRepository.findDashboardSnapshot(
						businessDate(),
						dateBasis,
						from,
						to);
		List<DashboardPriorityBill> priorityBills = snapshot.priorityBills().stream()
				.map(this::toPriorityBill)
				.toList();
		return new DashboardData(
				snapshot.totalBills(),
				snapshot.totalBillAmount(),
				formatInr(snapshot.totalBillAmount()),
				snapshot.totalAmountPaid(),
				formatInr(snapshot.totalAmountPaid()),
				snapshot.outstandingAmount(),
				formatInr(snapshot.outstandingAmount()),
				snapshot.upcomingCount(),
				snapshot.dueTodayCount(),
				snapshot.overdueCount(),
				priorityBills);
	}

	private DashboardPriorityBill toPriorityBill(DashboardBill bill) {
		return new DashboardPriorityBill(
				bill.id(),
				bill.billDoc(),
				bill.departmentCode(),
				bill.dueDate(),
				bill.outstandingAmount(),
				formatInr(bill.outstandingAmount()),
				bill.paymentStatus(),
				bill.dueStatus(),
				bill.icd());
	}

	private LocalDate businessDate() {
		return LocalDate.now(billManagementClock.withZone(BUSINESS_ZONE));
	}

	private static String formatInr(java.math.BigDecimal amount) {
		NumberFormat formatter = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
		formatter.setMinimumFractionDigits(2);
		formatter.setMaximumFractionDigits(2);
		formatter.setRoundingMode(RoundingMode.UNNECESSARY);
		return "\u20B9" + formatter.format(amount);
	}
}
