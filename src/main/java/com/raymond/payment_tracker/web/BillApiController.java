package com.raymond.payment_tracker.web;

import java.time.Instant;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.raymond.payment_tracker.dto.BillCreateRequest;
import com.raymond.payment_tracker.dto.BillPageResponse;
import com.raymond.payment_tracker.dto.BillResponse;
import com.raymond.payment_tracker.dto.BillRestoreRequest;
import com.raymond.payment_tracker.dto.BillUpdateRequest;
import com.raymond.payment_tracker.dto.DepartmentCodesResponse;
import com.raymond.payment_tracker.enums.DueStatus;
import com.raymond.payment_tracker.enums.PaymentStatus;
import com.raymond.payment_tracker.service.BillManagementService;

@RestController
@PreAuthorize("hasRole('USER')")
public class BillApiController {

	private final BillManagementService billManagementService;

	public BillApiController(BillManagementService billManagementService) {
		this.billManagementService = billManagementService;
	}

	@GetMapping(value = "/api/bills", produces = MediaType.APPLICATION_JSON_VALUE)
	public BillPageResponse list(
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size,
			@RequestParam(required = false) String search,
			@RequestParam(required = false) String departmentCode,
			@RequestParam(required = false) PaymentStatus paymentStatus,
			@RequestParam(required = false) DueStatus dueStatus,
			@RequestParam(defaultValue = "createdAt") String sortColumn,
			@RequestParam(defaultValue = "DESC") String sortDirection,
			@RequestParam(defaultValue = "false") boolean includeArchived) {
		return billManagementService.list(
				page,
				size,
				search,
				departmentCode,
				paymentStatus,
				dueStatus,
				sortColumn,
				sortDirection,
				includeArchived);
	}

	@PostMapping(value = "/api/bills", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<BillResponse> create(
			@Valid @RequestBody BillCreateRequest request,
			Authentication authentication) {
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(billManagementService.create(request, authentication));
	}

	@GetMapping(value = "/api/bills/departments", produces = MediaType.APPLICATION_JSON_VALUE)
	public DepartmentCodesResponse departments() {
		return new DepartmentCodesResponse(billManagementService.departments());
	}

	@GetMapping(value = "/api/bills/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
	public BillResponse get(@PathVariable long id) {
		return billManagementService.get(id);
	}

	@PatchMapping(value = "/api/bills/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
	public BillResponse update(
			@PathVariable long id,
			@Valid @RequestBody BillUpdateRequest request,
			Authentication authentication) {
		return billManagementService.update(id, request, authentication);
	}

	@DeleteMapping(value = "/api/bills/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
	public BillResponse archive(
			@PathVariable long id,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant updatedAt,
			Authentication authentication) {
		return billManagementService.archive(id, updatedAt, authentication);
	}

	@PostMapping(value = "/api/bills/{id}/restore", consumes = MediaType.APPLICATION_JSON_VALUE)
	public BillResponse restore(
			@PathVariable long id,
			@Valid @RequestBody BillRestoreRequest request,
			Authentication authentication) {
		return billManagementService.restore(id, request, authentication);
	}
}
