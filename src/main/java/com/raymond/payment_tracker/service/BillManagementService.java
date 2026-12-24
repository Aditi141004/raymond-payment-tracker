package com.raymond.payment_tracker.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.raymond.payment_tracker.dto.BillCreateRequest;
import com.raymond.payment_tracker.dto.BillPageResponse;
import com.raymond.payment_tracker.dto.BillResponse;
import com.raymond.payment_tracker.dto.BillRestoreRequest;
import com.raymond.payment_tracker.dto.BillUpdateRequest;
import com.raymond.payment_tracker.enums.DueStatus;
import com.raymond.payment_tracker.enums.PaymentStatus;
import com.raymond.payment_tracker.model.Bill;
import com.raymond.payment_tracker.repository.BillAuditRepository;
import com.raymond.payment_tracker.repository.BillRepository;
import com.raymond.payment_tracker.repository.BillRepository.BillFilters;
import com.raymond.payment_tracker.repository.BillRepository.BillListItem;

@Service
@PreAuthorize("hasRole('USER')")
public class BillManagementService {

	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

	private final BillRepository billRepository;
	private final BillAuditRepository auditRepository;
	private final Clock billManagementClock;
	private final Validator validator;

	public BillManagementService(
			BillRepository billRepository,
			BillAuditRepository auditRepository,
			@Qualifier("billManagementClock") Clock billManagementClock,
			Validator validator) {
		this.billRepository = billRepository;
		this.auditRepository = auditRepository;
		this.billManagementClock = billManagementClock;
		this.validator = validator;
	}

	@Transactional(readOnly = true)
	public BillPageResponse list(
			int pageNumber,
			int pageSize,
			String search,
			String departmentCode,
			PaymentStatus paymentStatus,
			DueStatus dueStatus,
			String sortColumn,
			String sortDirection,
			boolean includeArchived) {
		LocalDate businessDate = businessDate();
		BillFilters filters = new BillFilters(
				search, departmentCode, paymentStatus, dueStatus, includeArchived);
		BillRepository.BillPage page = billRepository.findPage(
				pageNumber, pageSize, filters, sortColumn, sortDirection, businessDate);
		return new BillPageResponse(
				page.bills().stream().map(this::toResponse).toList(),
				page.pageNumber(),
				page.pageSize(),
				page.totalElements(),
				page.totalPages());
	}

	@Transactional(readOnly = true)
	public BillResponse get(long id) {
		return billRepository.findListItemById(id, businessDate())
				.map(this::toResponse)
				.orElseThrow(BillRepository.BillNotFoundException::new);
	}

	@Transactional(readOnly = true)
	public List<String> departments() {
		return billRepository.findDistinctDepartmentCodes();
	}

	@Transactional
	public BillResponse create(BillCreateRequest request, Authentication authentication) {
		validateRequest(request);
		String actor = actor(authentication);
		Bill bill = billRepository.create(
				request.billDoc(),
				request.departmentCode(),
				request.docDate(),
				request.dueDate(),
				request.billAmount(),
				request.remarks());
		auditRepository.record(bill.id(), actor, "CREATE", Map.of("after", snapshot(bill)));
		return get(bill.id());
	}

	public void validateForImport(BillCreateRequest request) {
		validateRequest(request);
	}

	@Transactional
	public BillResponse update(long id, BillUpdateRequest request, Authentication authentication) {
		validateRequest(request);
		String actor = actor(authentication);
		Bill before = billRepository.findById(id)
				.orElseThrow(BillRepository.BillNotFoundException::new);
		Bill updated = billRepository.update(
				id,
				request.expectedUpdatedAt(),
				request.departmentCode(),
				request.docDate(),
				request.dueDate(),
				request.billAmount(),
				request.remarks());
		auditRepository.record(id, actor, "UPDATE", changeSet(before, updated));
		return get(id);
	}

	@Transactional
	public BillResponse archive(long id, java.time.Instant expectedUpdatedAt, Authentication authentication) {
		String actor = actor(authentication);
		Bill before = billRepository.findById(id)
				.orElseThrow(BillRepository.BillNotFoundException::new);
		Bill archived = billRepository.archive(id, expectedUpdatedAt);
		auditRepository.record(id, actor, "ARCHIVE", changeSet(before, archived));
		return get(id);
	}

	@Transactional
	public BillResponse restore(long id, BillRestoreRequest request, Authentication authentication) {
		validateRequest(request);
		String actor = actor(authentication);
		Bill before = billRepository.findById(id)
				.orElseThrow(BillRepository.BillNotFoundException::new);
		Bill restored = billRepository.restore(id, request.expectedUpdatedAt());
		auditRepository.record(id, actor, "RESTORE", changeSet(before, restored));
		return get(id);
	}

	public LocalDate businessDate() {
		return LocalDate.now(billManagementClock.withZone(BUSINESS_ZONE));
	}

	private BillResponse toResponse(BillListItem item) {
		Bill bill = item.bill();
		Long icd = item.paymentStatus() == PaymentStatus.PAID ? null : item.icd();
		return new BillResponse(
				bill.id(),
				bill.billDoc(),
				bill.departmentCode(),
				bill.docDate(),
				bill.dueDate(),
				bill.billAmount(),
				bill.remarks(),
				item.amountPaid().setScale(2),
				item.outstandingAmount().setScale(2),
				item.paymentStatus(),
				item.dueStatus(),
				icd,
				bill.archivedAt(),
				bill.createdAt(),
				bill.updatedAt());
	}

	private Map<String, Object> changeSet(Bill before, Bill after) {
		return Map.of("before", snapshot(before), "after", snapshot(after));
	}

	private Map<String, Object> snapshot(Bill bill) {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("billDoc", bill.billDoc());
		values.put("departmentCode", bill.departmentCode());
		values.put("docDate", bill.docDate());
		values.put("dueDate", bill.dueDate());
		values.put("billAmount", bill.billAmount());
		values.put("remarks", bill.remarks());
		values.put("archivedAt", bill.archivedAt());
		return values;
	}

	private String actor(Authentication authentication) {
		if (authentication == null || !authentication.isAuthenticated()
				|| authentication.getName() == null || authentication.getName().isBlank()) {
			throw new IllegalStateException("An authenticated actor is required.");
		}
		return authentication.getName();
	}

	private void validateRequest(Object request) {
		if (request == null) {
			throw new IllegalArgumentException("A request body is required.");
		}
		var violations = validator.validate(request);
		if (!violations.isEmpty()) {
			throw new ConstraintViolationException(violations);
		}
	}
}
