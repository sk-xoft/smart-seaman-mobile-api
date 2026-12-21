-- Apply once to databases using the Java payment ledger.
ALTER TABLE m_payment_transaction
    ADD COLUMN input_fingerprint VARCHAR(64) NULL,
    ADD COLUMN creation_state VARCHAR(24) NULL,
    ADD COLUMN sent_at DATETIME NULL,
    ADD COLUMN last_checked_at DATETIME NULL,
    ADD COLUMN lease_owner CHAR(36) NULL,
    ADD COLUMN lease_until DATETIME NULL,
    ADD COLUMN input_json JSON NULL,
    ADD COLUMN review_required BOOLEAN NOT NULL DEFAULT FALSE,
    DROP INDEX uq_payment_idempotency_key,
    ADD UNIQUE KEY uq_payment_idempotency_key (request_id, idempotency_key);
