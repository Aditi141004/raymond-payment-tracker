ALTER TABLE excel_imports
    ADD COLUMN worksheet_name TEXT,
    ADD COLUMN header_row INTEGER,
    ADD COLUMN column_mappings JSONB,
    ADD CONSTRAINT chk_excel_imports_worksheet_name_not_blank
        CHECK (worksheet_name IS NULL OR worksheet_name ~ '[^[:space:]]'),
    ADD CONSTRAINT chk_excel_imports_header_row_positive
        CHECK (header_row IS NULL OR header_row > 0);

ALTER TABLE excel_import_rows
    ADD COLUMN source_doc_date DATE,
    ADD COLUMN source_due_date DATE,
    ADD COLUMN source_bill_amount NUMERIC(19, 2),
    ADD CONSTRAINT chk_excel_import_rows_source_bill_doc_not_blank
        CHECK (source_bill_doc IS NULL OR source_bill_doc ~ '[^[:space:]]'),
    ADD CONSTRAINT chk_excel_import_rows_source_bill_amount_positive_finite
        CHECK (source_bill_amount IS NULL OR
            (source_bill_amount > 0 AND source_bill_amount < 'Infinity'::numeric)),
    ADD CONSTRAINT chk_excel_import_rows_staged_data_complete
        CHECK (processing_status NOT IN ('STAGED', 'INSERTED', 'UNCHANGED', 'CONFLICT')
            OR (source_bill_doc IS NOT NULL AND source_doc_date IS NOT NULL
                AND source_due_date IS NOT NULL AND source_bill_amount IS NOT NULL));

CREATE INDEX idx_excel_imports_active_file_deduplication
    ON excel_imports (department_code, file_hash)
    WHERE status IN ('STAGED', 'PROCESSING', 'COMPLETED');
