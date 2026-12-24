package com.raymond.payment_tracker.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.raymond.payment_tracker.dto.PaymentCreateRequest;
import com.raymond.payment_tracker.dto.PaymentPageResponse;
import com.raymond.payment_tracker.dto.PaymentResponse;
import com.raymond.payment_tracker.dto.PaymentVoidRequest;
import com.raymond.payment_tracker.model.Bill;
import com.raymond.payment_tracker.model.Payment;
import com.raymond.payment_tracker.model.User;
import com.raymond.payment_tracker.repository.BillRepository;
import com.raymond.payment_tracker.repository.PaymentAuditRepository;
import com.raymond.payment_tracker.repository.PaymentRepository;
import com.raymond.payment_tracker.repository.PaymentRepository.PaymentItem;
import com.raymond.payment_tracker.repository.UserRepository;

@Service
@PreAuthorize("hasRole('USER')")
public class PaymentManagementService {

	private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
	private static final int DEFAULT_PAGE_SIZE = 25;
	private static final int MAX_PAGE_SIZE = 100;

	private final PaymentRepository paymentRepository;
	private final BillRepository billRepository;
	private final UserRepository userRepository;
	private final PaymentAuditRepository auditRepository;
	private final Clock paymentManagementClock;
	private final Validator validator;

	public PaymentManagementService(
			PaymentRepository paymentRepository,
			BillRepository billRepository,
			UserRepository userRepository,
			PaymentAuditRepository auditRepository,
			@Qualifier("billManagementClock") Clock paymentManagementClock,
			Validator validator) {
		this.paymentRepository = paymentRepository;
		this.billRepository = billRepository;
		this.userRepository = userRepository;
		this.auditRepository = auditRepository;
		this.paymentManagementClock = paymentManagementClock;
		this.validator = validator;
	}

	@Transactional(readOnly = true)
	public PaymentPageResponse list(int page, int size, Long billId, boolean includeVoided) {
		validatePagination(page, size);
		var result = paymentRepository.findPage(page, size, billId, includeVoided);
		return new PaymentPageResponse(
				result.items().stream().map(this::toResponse).toList(),
				result.pageNumber(),
				result.pageSize(),
				result.totalElements(),
				result.totalPages());
	}

	@Transactional(readOnly = true)
	public PaymentResponse get(long id) {
		return paymentRepository.findItemById(id)
				.map(this::toResponse)
				.orElseThrow(PaymentRepository.PaymentNotFoundException::new);
	}

	@Transactional(readOnly = true)
	public PaymentPageResponse forBill(long billId, int page, int size, boolean includeVoided) {
		if (billId <= 0) {
			throw new IllegalArgumentException("Bill ID must be positive.");
		}
		billRepository.findById(billId).orElseThrow(BillRepository.BillNotFoundException::new);
		return list(page, size, billId, includeVoided);
	}

	@Transactional
	public PaymentResponse record(
			PaymentCreateRequest request,
			String idempotencyKey,
			Authentication authentication) {
		validateRequest(request);
		validateIdempotencyKey(idempotencyKey);
		User actor = requireActor(authentication);
		String fingerprint = requestFingerprint(request);

		paymentRepository.lockIdempotencyKey(actor.id(), idempotencyKey);
		var existing = paymentRepository.findByIdempotencyKey(actor.id(), idempotencyKey);
		if (existing.isPresent()) {
			if (!existing.get().requestFingerprint().equals(fingerprint)) {
				throw new PaymentIdempotencyConflictException();
			}
			return get(existing.get().payment().id());
		}

		Bill bill = billRepository.lockForPayment(request.billId());
		if (bill.archivedAt() != null) {
			throw new PaymentForArchivedBillException();
		}
		LocalDate today = businessDate();
		if (request.paymentDate().isAfter(today) || request.paymentDate().isBefore(bill.docDate())) {
			throw new IllegalArgumentException("Payment date must be on or after the bill date and not in the future.");
		}

		BigDecimal amountPaid = paymentRepository.effectiveAmountPaid(bill.id());
		BigDecimal outstanding = bill.billAmount().subtract(amountPaid);
		if (outstanding.signum() <= 0) {
			throw new PaymentForSettledBillException();
		}
		BigDecimal amount = request.amount() == null ? outstanding : validateAmount(request.amount());
		if (amount.compareTo(outstanding) > 0) {
			throw new PaymentExceedsOutstandingException();
		}

		Payment payment = paymentRepository.create(
				bill.id(),
				amount.setScale(2, RoundingMode.UNNECESSARY),
				request.paymentDate(),
				request.referenceNumber(),
				request.remarks(),
				actor.id(),
				idempotencyKey,
				fingerprint);
		billRepository.touchAfterPayment(bill.id());
		auditRepository.record(
				payment.id(),
				bill.id(),
				actor.id(),
				"RECORD",
				Map.of("after", paymentSnapshot(payment)));
		return get(payment.id());
	}

	@Transactional
	public PaymentResponse voidPayment(long id, PaymentVoidRequest request, Authentication authentication) {
		validateRequest(request);
		User actor = requireActor(authentication);
		Payment initial = paymentRepository.findById(id)
				.orElseThrow(PaymentRepository.PaymentNotFoundException::new);
		Bill bill = billRepository.lockForPayment(initial.billId());
		if (bill.archivedAt() != null) {
			throw new PaymentForArchivedBillException();
		}
		Payment before = paymentRepository.lockById(id);
		if (before.voidedAt() != null) {
			throw new PaymentRepository.PaymentAlreadyVoidedException();
		}
		Payment voided = paymentRepository.voidPayment(id, actor.id(), request.reason());
		billRepository.touchAfterPayment(bill.id());
		Map<String, Object> changes = new LinkedHashMap<>();
		changes.put("before", paymentSnapshot(before));
		changes.put("voidReason", voided.voidReason());
		changes.put("voidedAt", voided.voidedAt());
		auditRepository.record(voided.id(), bill.id(), actor.id(), "VOID", changes);
		return get(voided.id());
	}

	private PaymentResponse toResponse(PaymentItem item) {
		Payment payment = item.payment();
		return new PaymentResponse(
				payment.id(),
				payment.billId(),
				item.billDoc(),
				item.departmentCode(),
				payment.amount(),
				payment.paymentDate(),
				payment.referenceNumber(),
				payment.remarks(),
				payment.recordedBy(),
				payment.createdAt(),
				payment.updatedAt(),
				payment.voidedAt(),
				payment.voidedBy(),
				payment.voidReason());
	}

	private static Map<String, Object> paymentSnapshot(Payment payment) {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("billId", payment.billId());
		values.put("amount", payment.amount().toPlainString());
		values.put("paymentDate", payment.paymentDate());
		values.put("referenceNumber", payment.referenceNumber());
		values.put("remarks", payment.remarks());
		values.put("recordedBy", payment.recordedBy());
		return values;
	}

	private User requireActor(Authentication authentication) {
		if (authentication == null || !authentication.isAuthenticated()
				|| authentication.getName() == null || authentication.getName().isBlank()) {
			throw new IllegalStateException("An authenticated actor is required.");
		}
		return userRepository.findByUsername(authentication.getName())
				.filter(User::enabled)
				.orElseThrow(() -> new IllegalStateException("An enabled authenticated account is required."));
	}

	private BigDecimal validateAmount(BigDecimal amount) {
		if (amount.signum() <= 0 || amount.scale() > 2) {
			throw new IllegalArgumentException("Payment amount must be positive with at most two decimal places.");
		}
		BigDecimal databaseAmount;
		try {
			databaseAmount = amount.setScale(2, RoundingMode.UNNECESSARY);
		}
		catch (ArithmeticException exception) {
			throw new IllegalArgumentException(
					"Payment amount must be positive with at most two decimal places.", exception);
		}
		if (databaseAmount.precision() - databaseAmount.scale() > 17) {
			throw new IllegalArgumentException("Payment amount does not fit NUMERIC(19,2).");
		}
		return databaseAmount;
	}

	private String requestFingerprint(PaymentCreateRequest request) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			updateDigest(digest, Long.toString(request.billId()));
			updateDigest(digest, request.amount() == null ? null : request.amount().toPlainString());
			updateDigest(digest, request.paymentDate().toString());
			updateDigest(digest, request.referenceNumber());
			updateDigest(digest, request.remarks());
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("Payment request fingerprinting is unavailable.", exception);
		}
	}

	private static void updateDigest(MessageDigest digest, String value) {
		if (value == null) {
			digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(-1).array());
			return;
		}
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
		digest.update(bytes);
	}

	private static void validateIdempotencyKey(String key) {
		if (key == null || key.isBlank() || key.length() > 100 || !key.equals(key.trim())) {
			throw new IllegalArgumentException("A valid Idempotency-Key header is required.");
		}
	}

	private static void validatePagination(int page, int size) {
		if (page < 0 || size < 1 || size > MAX_PAGE_SIZE || (long) page * size > 100_000) {
			throw new IllegalArgumentException("Invalid payment pagination.");
		}
	}

	private LocalDate businessDate() {
		return LocalDate.now(paymentManagementClock.withZone(BUSINESS_ZONE));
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

	public static final class PaymentIdempotencyConflictException extends RuntimeException {
		public PaymentIdempotencyConflictException() {
			super("Idempotency key was already used for a different payment request.");
		}
	}

	public static final class PaymentForArchivedBillException extends RuntimeException {
		public PaymentForArchivedBillException() {
			super("Archived bills cannot receive payments.");
		}
	}

	public static final class PaymentForSettledBillException extends RuntimeException {
		public PaymentForSettledBillException() {
			super("Settled bills cannot receive payments.");
		}
	}

	public static final class PaymentExceedsOutstandingException extends RuntimeException {
		public PaymentExceedsOutstandingException() {
			super("Payment amount exceeds the bill's outstanding balance.");
		}
	}
}
