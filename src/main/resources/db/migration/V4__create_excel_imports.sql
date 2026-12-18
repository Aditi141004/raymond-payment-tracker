CREATE TABLE excel_imports (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    department_code TEXT NOT NULL,
    original_filename TEXT NOT NULL,
    file_hash VARCHAR(64) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'STAGED',
    total_rows INTEGER NOT NULL,
    uploaded_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    CONSTRAINT pk_excel_imports PRIMARY KEY (id),
    CONSTRAINT fk_excel_imports_uploaded_by FOREIGN KEY (uploaded_by)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_excel_imports_department_code_not_blank
        CHECK (department_code ~ '[^[:space:]]'),
    CONSTRAINT chk_excel_imports_original_filename_not_blank
        CHECK (original_filename ~ '[^[:space:]]'),
    CONSTRAINT chk_excel_imports_file_hash_sha256
        CHECK (file_hash ~ '^[0-9A-Fa-f]{64}$'),
    CONSTRAINT chk_excel_imports_status
        CHECK (status IN ('STAGED', 'PROCESSING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    CONSTRAINT chk_excel_imports_total_rows_non_negative CHECK (total_rows >= 0)
);

CREATE INDEX idx_excel_imports_latest_completed_by_department
    ON excel_imports (department_code, completed_at DESC, id DESC)
    WHERE status = 'COMPLETED';

CREATE INDEX idx_excel_imports_uploaded_by
    ON excel_imports (uploaded_by);
