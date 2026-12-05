CREATE TABLE investment_unit_reconciliation_threshold_versioned (
    id             bigserial      NOT NULL,
    fund_code      varchar(20)    NOT NULL,
    effective_date date           NOT NULL,
    warning_units  numeric(20, 8) NOT NULL,
    fail_units     numeric(20, 8),
    created_at     timestamptz    NOT NULL DEFAULT now(),

    CONSTRAINT investment_unit_reconciliation_threshold_versioned_pkey PRIMARY KEY (id)
);

INSERT INTO investment_unit_reconciliation_threshold_versioned
    (fund_code, effective_date, warning_units, fail_units, created_at)
SELECT fund_code, DATE '2000-01-01', warning_units, fail_units, created_at
FROM investment_unit_reconciliation_threshold;

DROP TABLE investment_unit_reconciliation_threshold;

ALTER TABLE investment_unit_reconciliation_threshold_versioned
    RENAME TO investment_unit_reconciliation_threshold;

ALTER TABLE investment_unit_reconciliation_threshold
    RENAME CONSTRAINT investment_unit_reconciliation_threshold_versioned_pkey
        TO investment_unit_reconciliation_threshold_pkey;

CREATE INDEX investment_unit_reconciliation_threshold_lookup_idx
    ON investment_unit_reconciliation_threshold (fund_code, effective_date);
