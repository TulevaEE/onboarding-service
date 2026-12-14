ALTER TABLE investment_position_limit ADD COLUMN official_values_check_id bigint;

ALTER TABLE investment_position_limit
    ADD CONSTRAINT investment_position_limit_official_values_check_id_fkey
        FOREIGN KEY (official_values_check_id) REFERENCES investment_official_values_check (id);

CREATE INDEX investment_position_limit_official_values_check_id_idx
    ON investment_position_limit (official_values_check_id);

ALTER TABLE investment_fund_limit ADD COLUMN official_values_check_id bigint;

ALTER TABLE investment_fund_limit
    ADD CONSTRAINT investment_fund_limit_official_values_check_id_fkey
        FOREIGN KEY (official_values_check_id) REFERENCES investment_official_values_check (id);

CREATE INDEX investment_fund_limit_official_values_check_id_idx
    ON investment_fund_limit (official_values_check_id);

ALTER TABLE investment_model_portfolio_allocation ADD COLUMN official_values_check_id bigint;

ALTER TABLE investment_model_portfolio_allocation
    ADD CONSTRAINT investment_model_portfolio_allocation_official_values_check_id_fkey
        FOREIGN KEY (official_values_check_id) REFERENCES investment_official_values_check (id);

CREATE INDEX investment_model_portfolio_allocation_official_values_check_id_idx
    ON investment_model_portfolio_allocation (official_values_check_id);

CREATE TABLE investment_official_values_application (
    id            bigserial   NOT NULL,
    check_id      bigint      NOT NULL,
    outcome       text        NOT NULL,
    reasons       jsonb       NOT NULL,
    differences   jsonb       NOT NULL,
    rows_inserted integer     NOT NULL,
    rows_linked   integer     NOT NULL,
    decided_at    timestamptz NOT NULL,

    CONSTRAINT investment_official_values_application_pkey PRIMARY KEY (id),
    CONSTRAINT investment_official_values_application_check_id_key UNIQUE (check_id),
    CONSTRAINT investment_official_values_application_check_id_fkey
        FOREIGN KEY (check_id) REFERENCES investment_official_values_check (id),
    CONSTRAINT investment_official_values_application_outcome_check
        CHECK (outcome IN ('APPLIED', 'REFUSED', 'SUPERSEDED')),
    CONSTRAINT investment_official_values_application_rows_check
        CHECK (rows_inserted >= 0 AND rows_linked >= 0)
);

INSERT INTO investment_parameter_source (parameter_name, source_type, source_document, source_point)
VALUES ('INSTRUMENT_TRADING_EXCEPTION', 'PORTFOLIO_MANAGER_DECISION', 'Investment Ops Dashboard', 'Parameetrid');

CREATE TABLE investment_instrument_trading_exception (
    id             bigserial   NOT NULL,
    isin           varchar(12) NOT NULL,
    effective_date date        NOT NULL,
    order_venue    text,
    fast_sell      boolean,
    change_id      bigint      NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT investment_instrument_trading_exception_pkey PRIMARY KEY (id),
    CONSTRAINT investment_instrument_trading_exception_change_id_fkey
        FOREIGN KEY (change_id) REFERENCES investment_parameter_change (id),
    CONSTRAINT investment_instrument_trading_exception_change_id_key UNIQUE (change_id),
    CONSTRAINT investment_instrument_trading_exception_order_venue_check
        CHECK (order_venue IN ('SEB', 'FT'))
);

CREATE INDEX investment_instrument_trading_exception_isin_idx
    ON investment_instrument_trading_exception (isin, effective_date);
