CREATE TABLE investment_register_correction (
    id                    bigserial   NOT NULL,
    correction_kind       text        NOT NULL,
    order_id              bigint      NOT NULL,
    execution_id          bigint,
    previous_date         date,
    corrected_date        date,
    reason                text        NOT NULL,
    proposed_by           text        NOT NULL,
    proposed_by_name      text        NOT NULL,
    proposed_at           timestamptz NOT NULL,
    approved_by           text        NOT NULL,
    approved_by_name      text        NOT NULL,
    approved_at           timestamptz NOT NULL,
    dashboard_proposal_id text        NOT NULL,
    operator_statement_id text        NOT NULL,
    created_at            timestamptz NOT NULL,
    CONSTRAINT investment_register_correction_pkey PRIMARY KEY (id),
    CONSTRAINT investment_register_correction_order_id_fkey
        FOREIGN KEY (order_id) REFERENCES investment_transaction_order (id),
    CONSTRAINT investment_register_correction_execution_id_fkey
        FOREIGN KEY (execution_id) REFERENCES investment_transaction_execution (id),
    CONSTRAINT investment_register_correction_dashboard_proposal_key
        UNIQUE (dashboard_proposal_id),
    CONSTRAINT investment_register_correction_kind_check
        CHECK (correction_kind IN
               ('MISSING_EXECUTION', 'EXPECTED_SETTLEMENT_DATE', 'ACTUAL_SETTLEMENT_DATE')),
    CONSTRAINT investment_register_correction_execution_check
        CHECK ((correction_kind = 'ACTUAL_SETTLEMENT_DATE') = (execution_id IS NULL)),
    CONSTRAINT investment_register_correction_date_check
        CHECK ((correction_kind = 'MISSING_EXECUTION')
                   = (corrected_date IS NULL AND previous_date IS NULL)),
    CONSTRAINT investment_register_correction_two_people_check
        CHECK (LOWER(proposed_by) <> LOWER(approved_by))
);

CREATE INDEX investment_register_correction_order_id_idx
    ON investment_register_correction (order_id);

CREATE INDEX investment_register_correction_execution_id_idx
    ON investment_register_correction (execution_id);

CREATE OR REPLACE VIEW v_settlement_delays AS
WITH latest_expected AS (
    SELECT c.execution_id, c.corrected_date
    FROM investment_register_correction c
    WHERE c.correction_kind = 'EXPECTED_SETTLEMENT_DATE'
      AND c.id = (SELECT MAX(l.id)
                  FROM investment_register_correction l
                  WHERE l.correction_kind = 'EXPECTED_SETTLEMENT_DATE'
                    AND l.execution_id = c.execution_id)
),
latest_actual AS (
    SELECT c.order_id, c.corrected_date
    FROM investment_register_correction c
    WHERE c.correction_kind = 'ACTUAL_SETTLEMENT_DATE'
      AND c.id = (SELECT MAX(l.id)
                  FROM investment_register_correction l
                  WHERE l.correction_kind = 'ACTUAL_SETTLEMENT_DATE'
                    AND l.order_id = c.order_id)
),
seb_plan AS (
    SELECT
        e.order_id,
        MIN(COALESCE(x.corrected_date, e.scheduled_settlement_date)) AS first_reported_settlement_date
    FROM investment_transaction_execution e
    LEFT JOIN latest_expected x ON x.execution_id = e.id
    WHERE COALESCE(x.corrected_date, e.scheduled_settlement_date) IS NOT NULL
    GROUP BY e.order_id
),
benchmarked AS (
    SELECT
        o.id AS order_id,
        o.order_uuid AS order_uuid,
        o.fund_code AS fund_code,
        o.instrument_isin AS instrument_isin,
        o.instrument_type AS instrument_type,
        o.transaction_type AS transaction_type,
        o.order_status AS order_status,
        o.expected_settlement_date AS expected_settlement_date,
        p.first_reported_settlement_date AS first_reported_settlement_date,
        CASE
            WHEN o.instrument_type = 'FUND'
                THEN COALESCE(p.first_reported_settlement_date, o.expected_settlement_date)
            ELSE o.expected_settlement_date
        END AS benchmark_settlement_date,
        COALESCE(a.corrected_date, s.report_date) AS actual_settlement_date,
        s.settled_at AS settled_at
    FROM investment_transaction_order o
    JOIN transaction_settlement s ON s.order_id = o.id
    LEFT JOIN seb_plan p ON p.order_id = o.id
    LEFT JOIN latest_actual a ON a.order_id = o.id
)
SELECT
    b.order_id,
    b.order_uuid,
    b.fund_code,
    b.instrument_isin,
    b.instrument_type,
    b.transaction_type,
    b.order_status,
    b.expected_settlement_date,
    b.first_reported_settlement_date,
    b.benchmark_settlement_date,
    b.actual_settlement_date,
    b.settled_at,
    CASE
        WHEN b.benchmark_settlement_date IS NULL THEN NULL
        WHEN b.actual_settlement_date <= b.benchmark_settlement_date THEN TRUE
        ELSE FALSE
    END AS settled_on_time
FROM benchmarked b;
