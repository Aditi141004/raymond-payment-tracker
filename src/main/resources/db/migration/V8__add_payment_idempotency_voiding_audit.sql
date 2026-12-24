ALTER TABLE payments
    ADD COLUMN voided_at TIMESTAMPTZ,
    ADD COLUMN voided_by BIGINT,
    ADD COLUMN void_reason TEXT,
    ADD COLUMN idempotency_key VARCHAR(100),
    ADD COLUMN request_fingerprint CHAR(64),
    ADD CONSTRAINT fk_payments_voided_by FOREIGN KEY (voided_by)
        REFERENCES users (id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_payments_void_metadata
        CHECK (
            (voided_at IS NULL AND voided_by IS NULL AND void_reason IS NULL)
            OR (
                voided_at IS NOT NULL
                AND voided_by IS NOT NULL
                AND void_reason IS NOT NULL
                AND btrim(void_reason) <> ''
            )
        ),
    ADD CONSTRAINT chk_payments_idempotency_metadata
        CHECK (
            (idempotency_key IS NULL AND request_fingerprint IS NULL)
            OR (
                idempotency_key IS NOT NULL
                AND btrim(idempotency_key) <> ''
                AND request_fingerprint IS NOT NULL
                AND request_fingerprint ~ '^[0-9a-f]{64}$'
            )
        );

CREATE UNIQUE INDEX ux_payments_recorded_by_idempotency_key
    ON payments (recorded_by, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE TABLE payment_audit_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    payment_id BIGINT NOT NULL,
    bill_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    action VARCHAR(20) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    changes JSONB NOT NULL,
    CONSTRAINT pk_payment_audit_events PRIMARY KEY (id),
    CONSTRAINT fk_payment_audit_events_payment FOREIGN KEY (payment_id)
        REFERENCES payments (id) ON DELETE RESTRICT,
    CONSTRAINT fk_payment_audit_events_bill FOREIGN KEY (bill_id)
        REFERENCES bills (id) ON DELETE RESTRICT,
    CONSTRAINT fk_payment_audit_events_actor FOREIGN KEY (actor_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_payment_audit_events_action
        CHECK (action IN ('RECORD', 'VOID'))
);

CREATE INDEX idx_payment_audit_events_payment_occurred
    ON payment_audit_events (payment_id, occurred_at DESC, id DESC);
