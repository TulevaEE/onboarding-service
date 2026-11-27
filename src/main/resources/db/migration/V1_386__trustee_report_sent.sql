CREATE TABLE trustee_report_sent (
    report_date date           NOT NULL,
    sent_at     timestamptz    NOT NULL,
    row_count   int            NOT NULL,
    nav         numeric(20, 8) NOT NULL,

    CONSTRAINT trustee_report_sent_pkey PRIMARY KEY (report_date)
);
