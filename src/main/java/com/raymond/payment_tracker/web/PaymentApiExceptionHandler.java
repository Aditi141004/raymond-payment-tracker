package com.raymond.payment_tracker.web;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.validation.ConstraintViolationException;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;

import com.raymond.payment_tracker.dto.ApiErrorResponse;
import com.raymond.payment_tracker.repository.BillAuditRepository;
import com.raymond.payment_tracker.repository.BillRepository;
import com.raymond.payment_tracker.repository.PaymentAuditRepository;
import com.raymond.payment_tracker.repository.PaymentRepository;
import com.raymond.payment_tracker.service.PaymentManagementService;

@RestControllerAdvice(assignableTypes = PaymentApiController.class)
public class PaymentApiExceptionHandler {

	@ExceptionHandler({
			PaymentRepository.PaymentNotFoundException.class,
			BillRepository.BillNotFoundException.class
	})
	ResponseEntity<ApiErrorResponse> notFound() {
		return error(HttpStatus.NOT_FOUND, "payment_or_bill_not_found", "Payment or bill was not found.");
	}

	@ExceptionHandler({
			PaymentManagementService.PaymentIdempotencyConflictException.class,
			PaymentManagementService.PaymentForArchivedBillException.class,
			PaymentManagementService.PaymentForSettledBillException.class,
			PaymentManagementService.PaymentExceedsOutstandingException.class,
			PaymentRepository.PaymentAlreadyVoidedException.class
	})
	ResponseEntity<ApiErrorResponse> conflict() {
		return error(HttpStatus.CONFLICT, "payment_conflict",
				"The payment could not be changed in its current state.");
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ApiErrorResponse> invalidFields(MethodArgumentNotValidException exception) {
		Map<String, String> fieldErrors = new LinkedHashMap<>();
		exception.getBindingResult().getFieldErrors().forEach(fieldError ->
				fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage()));
		return error(HttpStatus.BAD_REQUEST, "validation_failed", "Request validation failed.", fieldErrors);
	}

	@ExceptionHandler({
			IllegalArgumentException.class,
			ConstraintViolationException.class,
			HttpMessageNotReadableException.class,
			MissingServletRequestParameterException.class,
			MissingRequestHeaderException.class,
			MethodArgumentTypeMismatchException.class
	})
	ResponseEntity<ApiErrorResponse> badRequest() {
		return error(HttpStatus.BAD_REQUEST, "invalid_request",
				"Request parameters or body are invalid or contain unsupported fields.");
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	ResponseEntity<ApiErrorResponse> unsupportedMediaType() {
		return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_media_type",
				"Use a supported JSON request content type.");
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	ResponseEntity<ApiErrorResponse> methodNotAllowed() {
		return error(HttpStatus.METHOD_NOT_ALLOWED, "method_not_allowed", "The HTTP method is not supported.");
	}

	@ExceptionHandler(AccessDeniedException.class)
	ResponseEntity<ApiErrorResponse> forbidden() {
		return error(HttpStatus.FORBIDDEN, "forbidden", "You are not authorized to perform this action.");
	}

	@ExceptionHandler(PaymentRepository.PaymentRepositoryException.class)
	ResponseEntity<ApiErrorResponse> repositoryFailure() {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "payment_storage_error",
				"Unable to process the payment request.");
	}

	@ExceptionHandler({PaymentAuditRepository.PaymentAuditPersistenceException.class,
			BillAuditRepository.AuditPersistenceException.class})
	ResponseEntity<ApiErrorResponse> auditFailure() {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "audit_storage_error",
				"Unable to process the payment request.");
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiErrorResponse> unexpectedFailure() {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "An unexpected error occurred.");
	}

	private static ResponseEntity<ApiErrorResponse> error(
			HttpStatus status,
			String code,
			String message) {
		return error(status, code, message, Map.of());
	}

	private static ResponseEntity<ApiErrorResponse> error(
			HttpStatus status,
			String code,
			String message,
			Map<String, String> fieldErrors) {
		return ResponseEntity.status(status)
				.cacheControl(CacheControl.noStore())
				.header(HttpHeaders.PRAGMA, "no-cache")
				.body(new ApiErrorResponse(code, message, fieldErrors));
	}
}
