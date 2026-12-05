CREATE TABLE investment_parameter_source (
    parameter_name  varchar(64) NOT NULL,
    source_type     varchar(32) NOT NULL,
    source_document text,
    source_point    text,
    created_at      timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT investment_parameter_source_pkey PRIMARY KEY (parameter_name),
    CONSTRAINT investment_parameter_source_type_check CHECK (source_type IN (
        'SISEKORD', 'FUND_TERMS', 'PROSPECTUS', 'PORTFOLIO_MANAGER_DECISION',
        'OPERATIONAL_RULES', 'UNKNOWN')),
    CONSTRAINT investment_parameter_source_document_check CHECK (
        (source_type = 'UNKNOWN' AND source_document IS NULL AND source_point IS NULL)
        OR (source_type <> 'UNKNOWN' AND source_document IS NOT NULL))
);

INSERT INTO investment_parameter_source (parameter_name, source_type, source_document, source_point)
VALUES
    ('TD_RESIDUAL_TOLERANCE_ANNUAL', 'UNKNOWN', NULL, NULL),
    ('TRACKING_BREACH_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('BENCHMARK_MODEL_BREACH_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('TRACKING_MAX_DAILY_RETURN', 'UNKNOWN', NULL, NULL),
    ('NAV_FLOW_CONSISTENCY_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('NAV_IMPACT_VOLUME_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('REDEMPTION_PAYOUT_WARNING_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('REDEMPTION_LIQUIDITY_WARNING_SHARE_OF_AUM', 'UNKNOWN', NULL, NULL),
    ('ESCALATION_LOOKBACK_DAYS', 'UNKNOWN', NULL, NULL),
    ('ESCALATION_THRESHOLD_DAYS', 'SISEKORD', 'Sisekord 4', 'p 11.8'),
    ('ESCALATION_NET_TD_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('PEVA_RAVA_PAYMENT_LIMIT_BUFFER', 'UNKNOWN', NULL, NULL),
    ('PEVA_RAVA_PAYMENT_LIMIT_ROUNDING_STEP', 'UNKNOWN', NULL, NULL),
    ('PEVA_RAVA_TRADE_BUFFER_PERCENT', 'UNKNOWN', NULL, NULL),
    ('PEVA_RAVA_TRADE_ROUNDING_STEP', 'UNKNOWN', NULL, NULL),
    ('TRANSACTION_MATCHING_ETF_QUANTITY_TOLERANCE', 'UNKNOWN', NULL, NULL),
    ('TRANSACTION_MATCHING_FUND_BUY_AMOUNT_TOLERANCE', 'UNKNOWN', NULL, NULL),
    ('TRANSACTION_MATCHING_FUND_SELL_QUANTITY_TOLERANCE', 'UNKNOWN', NULL, NULL),
    ('TRANSACTION_MATCHING_NEAR_MISS_MULTIPLIER', 'UNKNOWN', NULL, NULL),
    ('TRANSACTION_MATCHING_EXECUTION_PRICE_CONSISTENCY_TOLERANCE', 'UNKNOWN', NULL, NULL),
    ('CASH_BUFFER_OUTFLOW_PERCENTILE', 'UNKNOWN', NULL, NULL),
    ('CASH_BUFFER_INFLOW_PERCENTILE', 'UNKNOWN', NULL, NULL),
    ('CASH_BUFFER_INFLOW_CREDIT', 'UNKNOWN', NULL, NULL),
    ('CASH_BUFFER_SETTLEMENT_HORIZON_DAYS', 'UNKNOWN', NULL, NULL),
    ('CASH_BUFFER_DRIFT_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('CASH_BUFFER_DRIFT_CONSECUTIVE_RUNS', 'UNKNOWN', NULL, NULL),
    ('REBATE_ADJUSTMENT_DEADLINE_WORKING_DAYS', 'UNKNOWN', NULL, NULL),
    ('SEB_FUND_CONFIRMATION_NAV_TOLERANCE', 'UNKNOWN', NULL, NULL),
    ('MODEL_REBALANCE_TOLERANCE', 'UNKNOWN', NULL, NULL),
    ('MODEL_REBALANCE_WARNING_CALENDAR_DAYS', 'UNKNOWN', NULL, NULL),
    ('MANAGEMENT_FEE_PAYMENT_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('ISSUE_REDEMPTION_PRICE_DEVIATION_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('FUND_VALUE_INTEGRITY_MAX_SOURCE_LAG_WORKING_DAYS', 'UNKNOWN', NULL, NULL),
    ('FUND_VALUE_INTEGRITY_CROSS_PROVIDER_TOLERANCE_PERCENT', 'UNKNOWN', NULL, NULL),
    ('FUND_VALUE_INTEGRITY_ROUNDED_PRICE_TOLERANCE_PERCENT', 'UNKNOWN', NULL, NULL),
    ('MANUAL_PRICE_DEVIATION_THRESHOLD', 'UNKNOWN', NULL, NULL),
    ('CASH_SOURCES_DIFFERENCE_SHARE_OF_NAV', 'UNKNOWN', NULL, NULL),
    ('UNIT_RECONCILIATION_THRESHOLD', 'UNKNOWN', NULL, NULL);

CREATE TABLE investment_parameter_change (
    id                      bigserial   NOT NULL,
    parameter_name          varchar(64) NOT NULL,
    fund_code               varchar(255),
    isin                    varchar(12),
    effective_date          date        NOT NULL,
    change_type             varchar(16) NOT NULL,
    reason                  text        NOT NULL,
    change_source_type      varchar(16) NOT NULL,
    change_source_reference text        NOT NULL,
    dashboard_proposal_id   text        NOT NULL,
    proposed_by             text        NOT NULL,
    proposer_name           text        NOT NULL,
    proposed_at             timestamptz NOT NULL,
    requested_by            text        NOT NULL,
    operator_statement_id   text        NOT NULL,
    created_at              timestamptz NOT NULL,

    CONSTRAINT investment_parameter_change_pkey PRIMARY KEY (id),
    CONSTRAINT investment_parameter_change_parameter_name_fkey
        FOREIGN KEY (parameter_name) REFERENCES investment_parameter_source (parameter_name),
    CONSTRAINT investment_parameter_change_dashboard_proposal_id_key
        UNIQUE (dashboard_proposal_id),
    CONSTRAINT investment_parameter_change_operator_statement_id_key
        UNIQUE (operator_statement_id),
    CONSTRAINT investment_parameter_change_type_check
        CHECK (change_type IN ('VERSION', 'WITHDRAWAL')),
    CONSTRAINT investment_parameter_change_source_type_check
        CHECK (change_source_type IN ('DECISION', 'CONTRACT', 'DOCUMENT'))
);

CREATE INDEX investment_parameter_change_parameter_name_idx
    ON investment_parameter_change (parameter_name);

CREATE TABLE investment_parameter_change_approval (
    change_id       bigint      NOT NULL,
    approval_number integer     NOT NULL,
    approved_by     text        NOT NULL,
    approver_name   text        NOT NULL,
    approved_at     timestamptz NOT NULL,

    CONSTRAINT investment_parameter_change_approval_pkey PRIMARY KEY (change_id, approval_number),
    CONSTRAINT investment_parameter_change_approval_change_id_fkey
        FOREIGN KEY (change_id) REFERENCES investment_parameter_change (id),
    CONSTRAINT investment_parameter_change_approval_number_check CHECK (approval_number >= 1)
);

ALTER TABLE investment_parameter ADD COLUMN change_id bigint;

ALTER TABLE investment_parameter ADD CONSTRAINT investment_parameter_change_id_fkey
    FOREIGN KEY (change_id) REFERENCES investment_parameter_change (id);

CREATE INDEX investment_parameter_change_id_idx ON investment_parameter (change_id);

ALTER TABLE investment_parameter ALTER COLUMN numeric_value DROP NOT NULL;

ALTER TABLE investment_unit_reconciliation_threshold ADD COLUMN change_id bigint;

ALTER TABLE investment_unit_reconciliation_threshold
    ADD CONSTRAINT investment_unit_reconciliation_threshold_change_id_fkey
        FOREIGN KEY (change_id) REFERENCES investment_parameter_change (id);

CREATE INDEX investment_unit_reconciliation_threshold_change_id_idx
    ON investment_unit_reconciliation_threshold (change_id);
