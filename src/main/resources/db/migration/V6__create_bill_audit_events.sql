CREATE TABLE bill_audit_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    bill_id BIGINT NOT NULL,
    actor_username VARCHAR(100) NOT NULL,
    action VARCHAR(20) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    changes JSONB NOT NULL,
    CONSTRAINT pk_bill_audit_events PRIMARY KEY (id),
    CONSTRAINT fk_bill_audit_events_bill FOREIGN KEY (bill_id)
        REFERENCES bills (id) ON DELETE RESTRICT,
    CONSTRAINT chk_bill_audit_events_actor_not_blank
        CHECK (actor_username ~ '[^[:space:]]'),
    CONSTRAINT chk_bill_audit_events_action
        CHECK (action IN ('CREATE', 'UPDATE', 'ARCHIVE', 'RESTORE'))
);

CREATE INDEX idx_bill_audit_events_bill_occurred
    ON bill_audit_events (bill_id, occurred_at DESC, id DESC);
