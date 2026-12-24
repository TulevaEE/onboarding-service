CREATE TABLE investment_job_run (
    id             bigserial   NOT NULL,
    job_name       text        NOT NULL,
    trigger_source text        NOT NULL,
    job_trigger_id bigint,
    started_at     timestamptz NOT NULL,
    finished_at    timestamptz NOT NULL,
    outcome        text        NOT NULL,
    error_summary  text,
    CONSTRAINT investment_job_run_pkey PRIMARY KEY (id),
    CONSTRAINT investment_job_run_job_trigger_id_fkey
        FOREIGN KEY (job_trigger_id) REFERENCES investment_job_trigger (id),
    CONSTRAINT investment_job_run_trigger_source_check
        CHECK ((trigger_source = 'SCHEDULE' AND job_trigger_id IS NULL)
            OR (trigger_source = 'MANUAL' AND job_trigger_id IS NOT NULL)),
    CONSTRAINT investment_job_run_outcome_check CHECK (outcome IN ('SUCCEEDED', 'FAILED'))
);

CREATE INDEX investment_job_run_job_name_started_at_idx ON investment_job_run (job_name, started_at);

CREATE INDEX investment_job_run_job_trigger_id_idx ON investment_job_run (job_trigger_id);
