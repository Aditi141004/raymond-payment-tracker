CREATE TABLE excel_import_rows (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    import_id BIGINT NOT NULL,
    row_number INTEGER NOT NULL,
    source_bill_doc TEXT,
    bill_id BIGINT,
    processing_status VARCHAR(30) NOT NULL DEFAULT 'STAGED',
    error_code TEXT,
    error_message TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_excel_import_rows PRIMARY KEY (id),
    CONSTRAINT fk_excel_import_rows_import FOREIGN KEY (import_id)
        REFERENCES excel_imports (id) ON DELETE RESTRICT,
    CONSTRAINT fk_excel_import_rows_bill FOREIGN KEY (bill_id)
        REFERENCES bills (id) ON DELETE RESTRICT,
    CONSTRAINT uq_excel_import_rows_import_row UNIQUE (import_id, row_number),
    CONSTRAINT chk_excel_import_rows_row_number_positive CHECK (row_number > 0),
    CONSTRAINT chk_excel_import_rows_processing_status
        CHECK (processing_status IN ('STAGED', 'INSERTED', 'UNCHANGED', 'DUPLICATE', 'INVALID', 'CONFLICT'))
);

CREATE INDEX idx_excel_import_rows_bill_id
    ON excel_import_rows (bill_id);
