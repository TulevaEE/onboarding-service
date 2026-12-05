CREATE TABLE investment_parameter_source_change (
    id                    bigserial   NOT NULL,
    parameter_name        varchar(64) NOT NULL,
    previous_source_type  varchar(32) NOT NULL,
    source_type           varchar(32) NOT NULL,
    source_document       text        NOT NULL,
    source_point          text,
    dashboard_proposal_id text        NOT NULL,
    proposed_by           text        NOT NULL,
    proposer_name         text        NOT NULL,
    proposed_at           timestamptz NOT NULL,
    requested_by          text        NOT NULL,
    operator_statement_id text        NOT NULL,
    created_at            timestamptz NOT NULL,

    CONSTRAINT investment_parameter_source_change_pkey PRIMARY KEY (id),
    CONSTRAINT investment_parameter_source_change_parameter_name_fkey
        FOREIGN KEY (parameter_name) REFERENCES investment_parameter_source (parameter_name),
    CONSTRAINT investment_parameter_source_change_dashboard_proposal_id_key
        UNIQUE (dashboard_proposal_id),
    CONSTRAINT investment_parameter_source_change_operator_statement_id_key
        UNIQUE (operator_statement_id),
    CONSTRAINT investment_parameter_source_change_previous_type_check
        CHECK (previous_source_type IN ('SISEKORD', 'FUND_TERMS', 'PROSPECTUS',
            'PORTFOLIO_MANAGER_DECISION', 'OPERATIONAL_RULES', 'UNKNOWN')),
    CONSTRAINT investment_parameter_source_change_type_check
        CHECK (source_type IN ('SISEKORD', 'FUND_TERMS', 'PROSPECTUS',
            'PORTFOLIO_MANAGER_DECISION', 'OPERATIONAL_RULES'))
);

CREATE INDEX investment_parameter_source_change_parameter_name_idx
    ON investment_parameter_source_change (parameter_name);

CREATE TABLE investment_parameter_source_change_approval (
    source_change_id bigint      NOT NULL,
    approval_number  integer     NOT NULL,
    approved_by      text        NOT NULL,
    approver_name    text        NOT NULL,
    approved_at      timestamptz NOT NULL,

    CONSTRAINT investment_parameter_source_change_approval_pkey
        PRIMARY KEY (source_change_id, approval_number),
    CONSTRAINT investment_parameter_source_change_approval_change_fkey
        FOREIGN KEY (source_change_id) REFERENCES investment_parameter_source_change (id),
    CONSTRAINT investment_parameter_source_change_approval_number_check
        CHECK (approval_number >= 1)
);

CREATE VIEW v_investment_parameter_source AS
SELECT c.parameter_name, c.source_type, c.source_document, c.source_point,
       c.id AS source_change_id
FROM investment_parameter_source_change c
WHERE c.id = (SELECT max(l.id) FROM investment_parameter_source_change l
              WHERE l.parameter_name = c.parameter_name)
UNION ALL
SELECT s.parameter_name, s.source_type, s.source_document, s.source_point,
       CAST(NULL AS bigint) AS source_change_id
FROM investment_parameter_source s
WHERE NOT EXISTS (SELECT 1 FROM investment_parameter_source_change c
                  WHERE c.parameter_name = s.parameter_name);
