CREATE TABLE bills (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    bill_doc TEXT NOT NULL,
    department_code TEXT NOT NULL,
    doc_date DATE NOT NULL,
    due_date DATE NOT NULL,
    bill_amount NUMERIC(19, 2) NOT NULL,
    remarks TEXT,
    archived_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_bills PRIMARY KEY (id),
    CONSTRAINT uq_bills_bill_doc UNIQUE (bill_doc),
    CONSTRAINT chk_bills_bill_doc_not_blank CHECK (bill_doc ~ '[^[:space:]]'),
    CONSTRAINT chk_bills_department_code_not_blank CHECK (department_code ~ '[^[:space:]]'),
    CONSTRAINT chk_bills_bill_amount_positive_finite
        CHECK (bill_amount > 0 AND bill_amount < 'Infinity'::NUMERIC)
);

CREATE INDEX idx_bills_department_due_date
    ON bills (department_code, due_date);

CREATE INDEX idx_bills_due_date
    ON bills (due_date);
