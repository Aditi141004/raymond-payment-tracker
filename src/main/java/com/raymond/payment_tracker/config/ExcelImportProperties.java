package com.raymond.payment_tracker.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.excel-import")
public class ExcelImportProperties {

	private long maxFileSizeBytes = 10_485_760;
	private long maxExpandedEntrySizeBytes = 52_428_800;
	private long maxExpandedWorkbookSizeBytes = 104_857_600;
	private long maxArchiveEntries = 200;
	private int maxWorksheets = 20;
	private int maxRowsPerWorksheet = 10_000;
	private int maxColumnsPerWorksheet = 100;
	private long maxCellsPerWorkbook = 250_000;
	private int maxPreviewPageSize = 100;
	private int headerScanRows = 20;
	private int maxCellTextLength = 500;
	private double minimumInflateRatio = 0.01;
	private Map<String, List<String>> headerAliases = new LinkedHashMap<>();

	public long getMaxFileSizeBytes() {
		return maxFileSizeBytes;
	}

	public void setMaxFileSizeBytes(long maxFileSizeBytes) {
		this.maxFileSizeBytes = maxFileSizeBytes;
	}

	public long getMaxExpandedEntrySizeBytes() {
		return maxExpandedEntrySizeBytes;
	}

	public void setMaxExpandedEntrySizeBytes(long maxExpandedEntrySizeBytes) {
		this.maxExpandedEntrySizeBytes = maxExpandedEntrySizeBytes;
	}

	public long getMaxArchiveEntries() {
		return maxArchiveEntries;
	}

	public long getMaxExpandedWorkbookSizeBytes() {
		return maxExpandedWorkbookSizeBytes;
	}

	public void setMaxExpandedWorkbookSizeBytes(long maxExpandedWorkbookSizeBytes) {
		this.maxExpandedWorkbookSizeBytes = maxExpandedWorkbookSizeBytes;
	}

	public void setMaxArchiveEntries(long maxArchiveEntries) {
		this.maxArchiveEntries = maxArchiveEntries;
	}

	public int getMaxWorksheets() {
		return maxWorksheets;
	}

	public void setMaxWorksheets(int maxWorksheets) {
		this.maxWorksheets = maxWorksheets;
	}

	public int getMaxRowsPerWorksheet() {
		return maxRowsPerWorksheet;
	}

	public void setMaxRowsPerWorksheet(int maxRowsPerWorksheet) {
		this.maxRowsPerWorksheet = maxRowsPerWorksheet;
	}

	public int getMaxColumnsPerWorksheet() {
		return maxColumnsPerWorksheet;
	}

	public void setMaxColumnsPerWorksheet(int maxColumnsPerWorksheet) {
		this.maxColumnsPerWorksheet = maxColumnsPerWorksheet;
	}

	public long getMaxCellsPerWorkbook() {
		return maxCellsPerWorkbook;
	}

	public void setMaxCellsPerWorkbook(long maxCellsPerWorkbook) {
		this.maxCellsPerWorkbook = maxCellsPerWorkbook;
	}

	public int getMaxPreviewPageSize() {
		return maxPreviewPageSize;
	}

	public void setMaxPreviewPageSize(int maxPreviewPageSize) {
		this.maxPreviewPageSize = maxPreviewPageSize;
	}

	public int getHeaderScanRows() {
		return headerScanRows;
	}

	public void setHeaderScanRows(int headerScanRows) {
		this.headerScanRows = headerScanRows;
	}

	public int getMaxCellTextLength() {
		return maxCellTextLength;
	}

	public void setMaxCellTextLength(int maxCellTextLength) {
		this.maxCellTextLength = maxCellTextLength;
	}

	public double getMinimumInflateRatio() {
		return minimumInflateRatio;
	}

	public void setMinimumInflateRatio(double minimumInflateRatio) {
		this.minimumInflateRatio = minimumInflateRatio;
	}

	public Map<String, List<String>> getHeaderAliases() {
		return headerAliases;
	}

	public void setHeaderAliases(Map<String, List<String>> headerAliases) {
		this.headerAliases = headerAliases == null ? new LinkedHashMap<>() : headerAliases;
	}

	public List<String> aliasesFor(String field) {
		return List.copyOf(new ArrayList<>(headerAliases.getOrDefault(field, List.of())));
	}
}
