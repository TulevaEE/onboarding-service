CREATE TABLE investment_parameter_retirement (
    parameter_name varchar(64) NOT NULL,
    retired_on     date        NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT investment_parameter_retirement_pkey PRIMARY KEY (parameter_name)
);

INSERT INTO investment_parameter_retirement (parameter_name, retired_on)
VALUES ('FUND_VALUE_INTEGRITY_DEUTSCHE_BOERSE_ROUNDING_ALLOWANCE', DATE '2026-12-03'),
       ('R16_BUFFER_PERCENT', DATE '2026-12-04'),
       ('R16_ROUNDING_STEP', DATE '2026-12-04');
