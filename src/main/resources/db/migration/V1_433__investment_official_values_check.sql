CREATE TABLE investment_official_values_check (
    id               bigserial   NOT NULL,
    document         text        NOT NULL,
    commit_sha       varchar(40) NOT NULL,
    version          text,
    effective_from   date,
    pr               text,
    protokoll        text,
    kind             text        NOT NULL,
    verdict          text        NOT NULL,
    reasons          jsonb       NOT NULL,
    differences      jsonb       NOT NULL,
    document_rows    jsonb       NOT NULL,
    actor            text        NOT NULL,
    statement_key_id text        NOT NULL,
    statement_id     text        NOT NULL,
    received_at      timestamptz NOT NULL,
    CONSTRAINT investment_official_values_check_pkey PRIMARY KEY (id),
    CONSTRAINT investment_official_values_check_kind_check
        CHECK (kind IN ('POSITION_LIMIT', 'FUND_LIMIT', 'MODEL_PORTFOLIO')),
    CONSTRAINT investment_official_values_check_verdict_check
        CHECK (verdict IN ('APPLICABLE', 'INVALID')),
    CONSTRAINT investment_official_values_check_version_check
        CHECK (verdict = 'INVALID' OR (version IS NOT NULL AND effective_from IS NOT NULL))
);

CREATE INDEX investment_official_values_check_document_idx
    ON investment_official_values_check (document, version);
