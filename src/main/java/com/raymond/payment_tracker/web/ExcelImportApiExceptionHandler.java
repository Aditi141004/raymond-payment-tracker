package com.raymond.payment_tracker.web;

import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.raymond.payment_tracker.dto.ApiErrorResponse;
import com.raymond.payment_tracker.repository.ExcelImportRepository;
import com.raymond.payment_tracker.service.ExcelImportService;
import com.raymond.payment_tracker.service.ExcelWorkbookParser;

@RestControllerAdvice(assignableTypes = ExcelImportApiController.class)
public class ExcelImportApiExceptionHandler {

	@ExceptionHandler(ExcelImportRepository.ImportNotFoundException.class)
	ResponseEntity<ApiErrorResponse> notFound() {
		return error(HttpStatus.NOT_FOUND, "import_not_found", "Import was not found.");
	}

	@ExceptionHandler({
			ExcelImportRepository.DuplicateWorkbookException.class,
			ExcelImportRepository.InvalidImportStateException.class,
			ExcelImportService.AcknowledgementRequiredException.class
	})
	ResponseEntity<ApiErrorResponse> conflict() {
		return error(HttpStatus.CONFLICT, "import_conflict",
				"Resolve or acknowledge the ineligible rows before continuing.");
	}

	@ExceptionHandler(ExcelWorkbookParser.MappingRequiredException.class)
	ResponseEntity<ApiErrorResponse> mappingRequired() {
		return error(HttpStatus.BAD_REQUEST, "mapping_required",
				"Choose a worksheet, header row, and valid column mapping.");
	}

	@ExceptionHandler(ExcelWorkbookParser.InvalidWorkbookException.class)
	ResponseEntity<ApiErrorResponse> invalidWorkbook() {
		return error(HttpStatus.BAD_REQUEST, "invalid_workbook",
				"The workbook is invalid, unsupported, or exceeds configured processing limits.");
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<ApiErrorResponse> uploadTooLarge() {
		return error(HttpStatus.PAYLOAD_TOO_LARGE, "upload_too_large",
				"The workbook exceeds the configured upload limit.");
	}

	@ExceptionHandler(ExcelWorkbookParser.UploadTooLargeException.class)
	ResponseEntity<ApiErrorResponse> configuredUploadTooLarge() {
		return error(HttpStatus.PAYLOAD_TOO_LARGE, "upload_too_large",
				"The workbook exceeds the configured upload limit.");
	}

	@ExceptionHandler(MultipartException.class)
	ResponseEntity<ApiErrorResponse> invalidMultipart() {
		return error(HttpStatus.BAD_REQUEST, "invalid_upload", "The workbook upload could not be read.");
	}

	@ExceptionHandler({
			IllegalArgumentException.class,
			MissingServletRequestParameterException.class,
			MethodArgumentTypeMismatchException.class
	})
	ResponseEntity<ApiErrorResponse> invalidRequest() {
		return error(HttpStatus.BAD_REQUEST, "invalid_request", "Request parameters are invalid.");
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	ResponseEntity<ApiErrorResponse> unsupportedMediaType() {
		return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_media_type",
				"Use a supported multipart workbook upload.");
	}

	@ExceptionHandler(ExcelImportRepository.ExcelImportStorageException.class)
	ResponseEntity<ApiErrorResponse> storageFailure() {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "import_storage_error",
				"Unable to process the import.");
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiErrorResponse> unexpectedFailure() {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "An unexpected error occurred.");
	}

	private static ResponseEntity<ApiErrorResponse> error(HttpStatus status, String code, String message) {
		return ResponseEntity.status(status)
				.cacheControl(CacheControl.noStore())
				.header(HttpHeaders.PRAGMA, "no-cache")
				.body(new ApiErrorResponse(code, message, Map.of()));
	}
}
