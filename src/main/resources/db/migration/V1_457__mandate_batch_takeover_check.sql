CREATE TABLE mandate_batch_takeover_check (
    id bigserial NOT NULL,
    mandate_batch_id bigint NOT NULL,
    user_id bigint NOT NULL,
    signed_at timestamptz NOT NULL,
    evaluated_at timestamptz NOT NULL,
    request_origin jsonb,
    locale text NOT NULL,
    signals jsonb NOT NULL,
    verdict text NOT NULL,
    max_withdrawal_percentage integer,
    payout_iban_sightings jsonb,
    latest_contact_change_at timestamptz,
    failed_checks jsonb NOT NULL,
    check_durations_ms jsonb NOT NULL,
    CONSTRAINT mandate_batch_takeover_check_pkey PRIMARY KEY (id),
    CONSTRAINT uq_mandate_batch_takeover_check_mandate_batch UNIQUE (mandate_batch_id),
    CONSTRAINT fk_mandate_batch_takeover_check_mandate_batch
        FOREIGN KEY (mandate_batch_id) REFERENCES mandate_batch (id),
    CONSTRAINT fk_mandate_batch_takeover_check_user
        FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_mandate_batch_takeover_check_user_id ON mandate_batch_takeover_check (user_id);
