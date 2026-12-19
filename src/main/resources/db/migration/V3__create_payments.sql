CREATE TABLE payments (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    bill_id BIGINT NOT NULL,
    amount NUMERIC(19, 2) NOT NULL,
    payment_date DATE NOT NULL,
    reference_number TEXT,
    remarks TEXT,
    recorded_by BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT fk_payments_bill FOREIGN KEY (bill_id)
        REFERENCES bills (id) ON DELETE RESTRICT,
    CONSTRAINT fk_payments_recorded_by FOREIGN KEY (recorded_by)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_payments_amount_positive_finite
        CHECK (amount > 0 AND amount < 'Infinity'::NUMERIC)
);

CREATE INDEX idx_payments_bill_id
    ON payments (bill_id);

CREATE INDEX idx_payments_payment_date
    ON payments (payment_date);

CREATE INDEX idx_payments_recorded_by
    ON payments (recorded_by);
