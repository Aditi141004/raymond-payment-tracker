package com.raymond.payment_tracker.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import com.raymond.payment_tracker.config.ExcelImportProperties;
import com.raymond.payment_tracker.dto.ExcelImportInspectionResponse;
import com.raymond.payment_tracker.dto.ExcelImportInspectionResponse.HeaderPreview;
import com.raymond.payment_tracker.dto.ExcelImportInspectionResponse.SuggestedMapping;
import com.raymond.payment_tracker.dto.ExcelImportInspectionResponse.WorksheetPreview;

@Component
public class ExcelWorkbookParser {

	private static final Pattern TEXT_AMOUNT_PATTERN =
			Pattern.compile("(?:[0-9]+|[1-9][0-9]{0,2}(?:,[0-9]{3})+)(?:\\.[0-9]{1,2})?");
	private static final DateTimeFormatter ISO_DATE =
			DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
	private static final DateTimeFormatter DAY_FIRST_SLASH =
			DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
	private static final DateTimeFormatter DAY_FIRST_DASH =
			DateTimeFormatter.ofPattern("d-M-uuuu").withResolverStyle(ResolverStyle.STRICT);
	private static final DateTimeFormatter DAY_MONTH_NAME =
			DateTimeFormatter.ofPattern("d-MMM-uuuu", Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);

	private final ExcelImportProperties properties;
	private final ThreadLocal<DataFormatter> dataFormatter =
			ThreadLocal.withInitial(() -> new DataFormatter(Locale.ENGLISH));

	public ExcelWorkbookParser(ExcelImportProperties properties) {
		this.properties = properties;
		ZipSecureFile.setMaxEntrySize(properties.getMaxExpandedEntrySizeBytes());
		ZipSecureFile.setMaxFileCount(properties.getMaxArchiveEntries());
		ZipSecureFile.setMinInflateRatio(properties.getMinimumInflateRatio());
	}

	public ExcelImportInspectionResponse inspect(MultipartFile file) {
		UploadedFile uploadedFile = readFile(file);
		try (Workbook workbook = openWorkbook(uploadedFile.content())) {
			List<WorksheetPreview> worksheets = new ArrayList<>();
			for (Sheet sheet : workbook) {
				List<HeaderPreview> headers = new ArrayList<>();
				int rowsToScan = Math.min(properties.getHeaderScanRows(), sheet.getLastRowNum() + 1);
				for (int rowIndex = 0; rowIndex < rowsToScan; rowIndex++) {
					Row row = sheet.getRow(rowIndex);
					if (row == null || isBlankRow(row)) {
						continue;
					}
					List<String> columns = columnLabels(row);
					headers.add(new HeaderPreview(rowIndex + 1, columns, inferMapping(columns)));
				}
				worksheets.add(new WorksheetPreview(sheet.getSheetName(), headers));
			}
			return new ExcelImportInspectionResponse(worksheets);
		}
		catch (IOException | InvalidFormatException | EncryptedDocumentException | POIXMLException exception) {
			throw new InvalidWorkbookException();
		}
	}

	public ParsedWorkbook parse(
			MultipartFile file,
			String requestedWorksheet,
			Integer requestedHeaderRow,
			Integer billDocColumn,
			Integer docDateColumn,
			Integer dueDateColumn,
			Integer billAmountColumn) {
		UploadedFile uploadedFile = readFile(file);
		try (Workbook workbook = openWorkbook(uploadedFile.content())) {
			Sheet sheet = selectSheet(workbook, requestedWorksheet);
			HeaderSelection header = selectHeader(
					sheet, requestedHeaderRow, billDocColumn, docDateColumn, dueDateColumn, billAmountColumn);
			List<ParsedRow> parsedRows = parseRows(workbook, sheet, header);
			if (parsedRows.isEmpty()) {
				throw new InvalidWorkbookException("The selected worksheet contains no bill rows.");
			}
			return new ParsedWorkbook(
					uploadedFile.originalFilename(),
					uploadedFile.sha256(),
					sheet.getSheetName(),
					header.rowNumber(),
					header.mapping(),
					parsedRows);
		}
		catch (IOException | InvalidFormatException | EncryptedDocumentException | POIXMLException exception) {
			throw new InvalidWorkbookException();
		}
	}

	private UploadedFile readFile(MultipartFile file) {
		if (file == null || file.isEmpty()) {
			throw new InvalidWorkbookException("The workbook is empty.");
		}
		if (file.getSize() > properties.getMaxFileSizeBytes()) {
			throw new UploadTooLargeException();
		}
		String filename = safeFilename(file.getOriginalFilename());
		if (!filename.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
			throw new InvalidWorkbookException("Only .xlsx workbooks are supported.");
		}
		try {
			byte[] content = file.getBytes();
			if (content.length == 0) {
				throw new InvalidWorkbookException("The workbook is empty.");
			}
			if (content.length > properties.getMaxFileSizeBytes()) {
				throw new UploadTooLargeException();
			}
			validateArchiveLimits(content);
			return new UploadedFile(content, filename, sha256(content));
		}
		catch (IOException exception) {
			throw new InvalidWorkbookException();
		}
	}

	private void validateArchiveLimits(byte[] content) {
		long expandedBytes = 0;
		long entryCount = 0;
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
			ZipEntry entry;
			byte[] buffer = new byte[8192];
			while ((entry = zip.getNextEntry()) != null) {
				entryCount++;
				if (entryCount > properties.getMaxArchiveEntries()) {
					throw new InvalidWorkbookException("The workbook exceeds the archive-entry limit.");
				}
				long expandedEntryBytes = 0;
				int read;
				while ((read = zip.read(buffer)) != -1) {
					expandedEntryBytes += read;
					expandedBytes += read;
					if (expandedEntryBytes > properties.getMaxExpandedEntrySizeBytes()
							|| expandedBytes > properties.getMaxExpandedWorkbookSizeBytes()) {
						throw new InvalidWorkbookException("The workbook exceeds the decompression limit.");
					}
				}
				zip.closeEntry();
			}
		}
		catch (IOException exception) {
			throw new InvalidWorkbookException();
		}
		if (entryCount == 0) {
			throw new InvalidWorkbookException("The uploaded file is not a valid .xlsx archive.");
		}
	}

	private Workbook openWorkbook(byte[] content) throws IOException, InvalidFormatException {
		Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content));
		if (!(workbook instanceof XSSFWorkbook xssfWorkbook)
				|| !"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"
						.equals(xssfWorkbook.getPackagePart().getContentType())) {
			workbook.close();
			throw new InvalidWorkbookException("The uploaded file is not an .xlsx workbook.");
		}
		try {
			validateWorkbookLimits(workbook);
		}
		catch (InvalidWorkbookException exception) {
			workbook.close();
			throw exception;
		}
		return workbook;
	}

	private void validateWorkbookLimits(Workbook workbook) {
		if (workbook.getNumberOfSheets() == 0 || workbook.getNumberOfSheets() > properties.getMaxWorksheets()) {
			throw new InvalidWorkbookException("The workbook exceeds the worksheet limit.");
		}
		long cellCount = 0;
		for (Sheet sheet : workbook) {
			if (sheet.getLastRowNum() + 1 > properties.getMaxRowsPerWorksheet()) {
				throw new InvalidWorkbookException("A worksheet exceeds the row limit.");
			}
			for (Row row : sheet) {
				if (row.getLastCellNum() > properties.getMaxColumnsPerWorksheet()) {
					throw new InvalidWorkbookException("A worksheet exceeds the column limit.");
				}
				cellCount += row.getPhysicalNumberOfCells();
				if (cellCount > properties.getMaxCellsPerWorkbook()) {
					throw new InvalidWorkbookException("The workbook exceeds the cell-processing limit.");
				}
			}
		}
	}

	private Sheet selectSheet(Workbook workbook, String requestedWorksheet) {
		if (requestedWorksheet != null && !requestedWorksheet.isBlank()) {
			Sheet selected = workbook.getSheet(requestedWorksheet);
			if (selected == null) {
				throw new InvalidWorkbookException("The selected worksheet does not exist.");
			}
			return selected;
		}
		if (workbook.getNumberOfSheets() == 1) {
			return workbook.getSheetAt(0);
		}
		throw new MappingRequiredException("Select the worksheet containing bill data.");
	}

	private HeaderSelection selectHeader(
			Sheet sheet,
			Integer requestedHeaderRow,
			Integer billDocColumn,
			Integer docDateColumn,
			Integer dueDateColumn,
			Integer billAmountColumn) {
		boolean hasManualMapping = billDocColumn != null || docDateColumn != null
				|| dueDateColumn != null || billAmountColumn != null;
		if (hasManualMapping) {
			if (requestedHeaderRow == null || billDocColumn == null || docDateColumn == null
					|| dueDateColumn == null || billAmountColumn == null) {
				throw new MappingRequiredException("Choose a header row and all four column mappings.");
			}
			ColumnMapping mapping = new ColumnMapping(
					billDocColumn, docDateColumn, dueDateColumn, billAmountColumn);
			validateMapping(mapping);
			validateHeaderRow(sheet, requestedHeaderRow);
			return new HeaderSelection(requestedHeaderRow, mapping);
		}

		if (requestedHeaderRow != null) {
			validateHeaderRow(sheet, requestedHeaderRow);
			Row row = sheet.getRow(requestedHeaderRow - 1);
			ColumnMapping mapping = mappingFor(row);
			if (mapping == null) {
				throw new MappingRequiredException("Map the bill document, dates, and amount columns manually.");
			}
			return new HeaderSelection(requestedHeaderRow, mapping);
		}

		List<HeaderSelection> matches = new ArrayList<>();
		int rowsToScan = Math.min(properties.getHeaderScanRows(), sheet.getLastRowNum() + 1);
		for (int rowIndex = 0; rowIndex < rowsToScan; rowIndex++) {
			Row row = sheet.getRow(rowIndex);
			ColumnMapping mapping = row == null ? null : mappingFor(row);
			if (mapping != null) {
				matches.add(new HeaderSelection(rowIndex + 1, mapping));
			}
		}
		if (matches.size() != 1) {
			throw new MappingRequiredException("Choose a header row and verify the column mappings.");
		}
		return matches.get(0);
	}

	private List<ParsedRow> parseRows(Workbook workbook, Sheet sheet, HeaderSelection header) {
		List<ParsedRow> rows = new ArrayList<>();
		boolean uses1904DateSystem = ((XSSFWorkbook) workbook).isDate1904();
		for (int rowIndex = header.rowNumber(); rowIndex <= sheet.getLastRowNum(); rowIndex++) {
			Row row = sheet.getRow(rowIndex);
			if (row == null || isBlankRow(row)) {
				continue;
			}
			String billDoc = null;
			LocalDate docDate = null;
			LocalDate dueDate = null;
			BigDecimal amount = null;
			boolean invalid = false;
			try {
				billDoc = readBillDoc(row.getCell(header.mapping().billDocColumn()));
			}
			catch (InvalidCellException exception) {
				invalid = true;
			}
			try {
				docDate = readDate(row.getCell(header.mapping().docDateColumn()), uses1904DateSystem);
			}
			catch (InvalidCellException exception) {
				invalid = true;
			}
			try {
				dueDate = readDate(row.getCell(header.mapping().dueDateColumn()), uses1904DateSystem);
			}
			catch (InvalidCellException exception) {
				invalid = true;
			}
			try {
				amount = readAmount(row.getCell(header.mapping().billAmountColumn()));
			}
			catch (InvalidCellException exception) {
				invalid = true;
			}
			if (billDoc == null || docDate == null || dueDate == null || amount == null) {
				invalid = true;
			}
			rows.add(new ParsedRow(
					rowIndex + 1,
					billDoc,
					docDate,
					dueDate,
					amount,
					invalid ? "INVALID_ROW_DATA" : null,
					invalid ? "Required bill values are missing or invalid." : null));
		}
		return rows;
	}

	private String readBillDoc(Cell cell) {
		if (cell == null || cell.getCellType() == CellType.BLANK) {
			return null;
		}
		rejectFormula(cell);
		if (cell.getCellType() == CellType.NUMERIC) {
			String format = cell.getCellStyle().getDataFormatString();
			if (format == null || !format.matches("[#0?]+(?:[- /][#0?]+)*") || !format.contains("00")) {
				throw new InvalidCellException();
			}
		}
		String value = cell.getCellType() == CellType.STRING
				? cell.getStringCellValue().trim()
				: dataFormatter.get().formatCellValue(cell).trim();
		return value.isBlank() ? null : bounded(value);
	}

	private LocalDate readDate(Cell cell, boolean uses1904DateSystem) {
		if (cell == null || cell.getCellType() == CellType.BLANK) {
			return null;
		}
		rejectFormula(cell);
		if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
			if (!DateUtil.isValidExcelDate(cell.getNumericCellValue())) {
				throw new InvalidCellException();
			}
			return DateUtil.getLocalDateTime(cell.getNumericCellValue(), uses1904DateSystem).toLocalDate();
		}
		if (cell.getCellType() != CellType.STRING) {
			throw new InvalidCellException();
		}
		String value = cell.getStringCellValue().trim();
		if (value.isEmpty()) {
			return null;
		}
		if (value.length() > properties.getMaxCellTextLength()) {
			throw new InvalidCellException();
		}
		try {
			return LocalDate.parse(value, ISO_DATE);
		}
		catch (DateTimeParseException ignored) {
			try {
				rejectAmbiguousDayFirstDate(value, "/");
				return LocalDate.parse(value, DAY_FIRST_SLASH);
			}
			catch (DateTimeParseException ignoredSlash) {
				try {
					rejectAmbiguousDayFirstDate(value, "-");
					return LocalDate.parse(value, DAY_FIRST_DASH);
				}
				catch (DateTimeParseException ignoredDash) {
					try {
						return LocalDate.parse(value, DAY_MONTH_NAME);
					}
					catch (DateTimeParseException ignoredName) {
						throw new InvalidCellException();
					}
				}
			}
		}
	}

	private static void rejectAmbiguousDayFirstDate(String value, String separator) {
		String[] components = value.split(Pattern.quote(separator), -1);
		if (components.length == 3) {
			try {
				int day = Integer.parseInt(components[0]);
				int month = Integer.parseInt(components[1]);
				if (day <= 12 && month <= 12) {
					throw new InvalidCellException();
				}
			}
			catch (NumberFormatException ignored) {
				return;
			}
		}
	}

	private BigDecimal readAmount(Cell cell) {
		if (cell == null || cell.getCellType() == CellType.BLANK) {
			return null;
		}
		rejectFormula(cell);
		BigDecimal amount;
		if (cell.getCellType() == CellType.NUMERIC && !DateUtil.isCellDateFormatted(cell)) {
			amount = BigDecimal.valueOf(cell.getNumericCellValue());
		}
		else if (cell.getCellType() == CellType.STRING) {
			String value = cell.getStringCellValue().trim();
			if (value.length() > properties.getMaxCellTextLength()
					|| !TEXT_AMOUNT_PATTERN.matcher(value).matches()) {
				throw new InvalidCellException();
			}
			amount = new BigDecimal(value.replace(",", ""));
		}
		else {
			throw new InvalidCellException();
		}
		try {
			amount = amount.setScale(2, java.math.RoundingMode.UNNECESSARY);
		}
		catch (ArithmeticException exception) {
			throw new InvalidCellException();
		}
		if (amount.signum() <= 0 || amount.precision() - amount.scale() > 17) {
			throw new InvalidCellException();
		}
		return amount;
	}

	private List<String> columnLabels(Row row) {
		int count = Math.max(0, Math.min(row.getLastCellNum(), properties.getMaxColumnsPerWorksheet()));
		List<String> labels = new ArrayList<>(count);
		for (int columnIndex = 0; columnIndex < count; columnIndex++) {
			Cell cell = row.getCell(columnIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
			labels.add(previewCell(cell));
		}
		return labels;
	}

	private String previewCell(Cell cell) {
		if (cell == null || cell.getCellType() == CellType.BLANK) {
			return "";
		}
		if (cell.getCellType() == CellType.FORMULA) {
			return "[formula]";
		}
		String value = dataFormatter.get().formatCellValue(cell).trim();
		return value.length() > properties.getMaxCellTextLength()
				? value.substring(0, properties.getMaxCellTextLength())
				: value;
	}

	private String bounded(String value) {
		if (value.length() > properties.getMaxCellTextLength()) {
			throw new InvalidCellException();
		}
		return value;
	}

	private boolean isBlankRow(Row row) {
		for (Cell cell : row) {
			if (cell.getCellType() == CellType.FORMULA) {
				return false;
			}
			if (cell.getCellType() == CellType.STRING && !cell.getStringCellValue().isBlank()) {
				return false;
			}
			if (cell.getCellType() == CellType.NUMERIC || cell.getCellType() == CellType.BOOLEAN
					|| cell.getCellType() == CellType.ERROR) {
				return false;
			}
		}
		return true;
	}

	private void validateHeaderRow(Sheet sheet, int headerRow) {
		if (headerRow < 1 || headerRow > Math.min(properties.getHeaderScanRows(), sheet.getLastRowNum() + 1)
				|| sheet.getRow(headerRow - 1) == null) {
			throw new MappingRequiredException("The selected header row is outside the supported header range.");
		}
	}

	private ColumnMapping mappingFor(Row row) {
		List<Integer> billDocs = matchingColumns(row, "bill-doc");
		List<Integer> docDates = matchingColumns(row, "doc-date");
		List<Integer> dueDates = matchingColumns(row, "due-date");
		List<Integer> amounts = matchingColumns(row, "bill-amount");
		if (billDocs.size() != 1 || docDates.size() != 1 || dueDates.size() != 1 || amounts.size() != 1) {
			return null;
		}
		ColumnMapping mapping = new ColumnMapping(
				billDocs.get(0), docDates.get(0), dueDates.get(0), amounts.get(0));
		return mapping.hasDistinctColumns() ? mapping : null;
	}

	private SuggestedMapping inferMapping(List<String> labels) {
		return new SuggestedMapping(
				suggestedColumn(labels, "bill-doc"),
				suggestedColumn(labels, "doc-date"),
				suggestedColumn(labels, "due-date"),
				suggestedColumn(labels, "bill-amount"));
	}

	private Integer suggestedColumn(List<String> labels, String field) {
		List<Integer> matches = new ArrayList<>();
		for (int index = 0; index < labels.size(); index++) {
			if (matchesAlias(labels.get(index), field)) {
				matches.add(index);
			}
		}
		return matches.size() == 1 ? matches.get(0) : null;
	}

	private List<Integer> matchingColumns(Row row, String field) {
		List<Integer> matches = new ArrayList<>();
		for (int columnIndex = 0; columnIndex < row.getLastCellNum(); columnIndex++) {
			Cell cell = row.getCell(columnIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
			if (cell != null && matchesAlias(previewCell(cell), field)) {
				matches.add(columnIndex);
			}
		}
		return matches;
	}

	private boolean matchesAlias(String value, String field) {
		String normalized = normalizeHeader(value);
		for (String alias : properties.aliasesFor(field)) {
			if (normalized.equals(normalizeHeader(alias))) {
				return true;
			}
		}
		return false;
	}

	private static String normalizeHeader(String value) {
		return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
	}

	private void validateMapping(ColumnMapping mapping) {
		if (!mapping.hasDistinctColumns()
				|| mapping.billDocColumn() < 0
				|| mapping.docDateColumn() < 0
				|| mapping.dueDateColumn() < 0
				|| mapping.billAmountColumn() < 0
				|| mapping.billDocColumn() >= properties.getMaxColumnsPerWorksheet()
				|| mapping.docDateColumn() >= properties.getMaxColumnsPerWorksheet()
				|| mapping.dueDateColumn() >= properties.getMaxColumnsPerWorksheet()
				|| mapping.billAmountColumn() >= properties.getMaxColumnsPerWorksheet()) {
			throw new MappingRequiredException("Choose four different columns within the supported column range.");
		}
	}

	private static void rejectFormula(Cell cell) {
		if (cell.getCellType() == CellType.FORMULA) {
			throw new InvalidCellException();
		}
	}

	private static String safeFilename(String originalFilename) {
		if (originalFilename == null || originalFilename.isBlank()) {
			throw new InvalidWorkbookException("A workbook filename is required.");
		}
		String normalized = originalFilename.replace('\\', '/');
		String basename = normalized.substring(normalized.lastIndexOf('/') + 1)
				.replaceAll("[\\p{Cntrl}]", "");
		if (basename.isBlank() || basename.length() > 255) {
			throw new InvalidWorkbookException("The workbook filename is invalid.");
		}
		return basename;
	}

	private static String sha256(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is unavailable.", exception);
		}
	}

	public record ParsedWorkbook(
			String originalFilename,
			String fileHash,
			String worksheetName,
			int headerRow,
			ColumnMapping mapping,
			List<ParsedRow> rows) {
		public ParsedWorkbook {
			rows = List.copyOf(rows);
		}
	}

	public record ParsedRow(
			int rowNumber,
			String billDoc,
			LocalDate docDate,
			LocalDate dueDate,
			BigDecimal amount,
			String errorCode,
			String errorMessage) {
	}

	public record ColumnMapping(int billDocColumn, int docDateColumn, int dueDateColumn, int billAmountColumn) {
		boolean hasDistinctColumns() {
			return new java.util.HashSet<>(
					List.of(billDocColumn, docDateColumn, dueDateColumn, billAmountColumn)).size() == 4;
		}
	}

	private record UploadedFile(byte[] content, String originalFilename, String sha256) {
	}

	private record HeaderSelection(int rowNumber, ColumnMapping mapping) {
	}

	public static class InvalidWorkbookException extends RuntimeException {
		public InvalidWorkbookException() {
			this("The workbook could not be read or contains unsupported data.");
		}

		public InvalidWorkbookException(String message) {
			super(message);
		}
	}

	public static class MappingRequiredException extends RuntimeException {
		public MappingRequiredException(String message) {
			super(message);
		}
	}

	public static class UploadTooLargeException extends RuntimeException {
		public UploadTooLargeException() {
			super("The workbook exceeds the configured file-size limit.");
		}
	}

	private static final class InvalidCellException extends RuntimeException {
	}
}
