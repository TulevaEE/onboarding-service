ALTER TABLE investment_job_trigger ADD COLUMN reason text;

ALTER TABLE investment_job_trigger ADD COLUMN requested_by text;

ALTER TABLE investment_job_trigger ADD COLUMN operator_statement_id text;

ALTER TABLE investment_job_trigger
    ADD CONSTRAINT investment_job_trigger_requester_check
        CHECK ((requested_by IS NULL AND reason IS NULL AND operator_statement_id IS NULL)
            OR (requested_by IS NOT NULL AND reason IS NOT NULL));
