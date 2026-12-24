package com.raymond.payment_tracker.web;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.raymond.payment_tracker.dto.PaymentCreateRequest;
import com.raymond.payment_tracker.dto.PaymentPageResponse;
import com.raymond.payment_tracker.dto.PaymentResponse;
import com.raymond.payment_tracker.dto.PaymentVoidRequest;
import com.raymond.payment_tracker.service.PaymentManagementService;

@RestController
@PreAuthorize("hasRole('USER')")
public class PaymentApiController {

	private final PaymentManagementService paymentManagementService;

	public PaymentApiController(PaymentManagementService paymentManagementService) {
		this.paymentManagementService = paymentManagementService;
	}

	@GetMapping(value = "/api/payments", produces = MediaType.APPLICATION_JSON_VALUE)
	public PaymentPageResponse list(
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size,
			@RequestParam(required = false) Long billId,
			@RequestParam(defaultValue = "true") boolean includeVoided) {
		return paymentManagementService.list(page, size, billId, includeVoided);
	}

	@GetMapping(value = "/api/payments/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
	public PaymentResponse get(@PathVariable long id) {
		return paymentManagementService.get(id);
	}

	@GetMapping(value = "/api/bills/{billId}/payments", produces = MediaType.APPLICATION_JSON_VALUE)
	public PaymentPageResponse forBill(
			@PathVariable long billId,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size,
			@RequestParam(defaultValue = "true") boolean includeVoided) {
		return paymentManagementService.forBill(billId, page, size, includeVoided);
	}

	@PostMapping(value = "/api/payments", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<PaymentResponse> record(
			@Valid @RequestBody PaymentCreateRequest request,
			@RequestHeader("Idempotency-Key") String idempotencyKey,
			Authentication authentication) {
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(paymentManagementService.record(request, idempotencyKey, authentication));
	}

	@PostMapping(value = "/api/payments/{id}/void", consumes = MediaType.APPLICATION_JSON_VALUE)
	public PaymentResponse voidPayment(
			@PathVariable long id,
			@Valid @RequestBody PaymentVoidRequest request,
			Authentication authentication) {
		return paymentManagementService.voidPayment(id, request, authentication);
	}
}
