CREATE TABLE investment_order_email_copy (
    id               bigserial   NOT NULL,
    gmail_id         text        NOT NULL,
    sent_at          timestamptz NOT NULL,
    from_address     text        NOT NULL,
    to_addresses     jsonb       NOT NULL,
    cc_addresses     jsonb       NOT NULL,
    subject          text        NOT NULL,
    attachments      jsonb       NOT NULL,
    list_unsubscribe boolean     NOT NULL,
    unsubscribe_link boolean     NOT NULL,
    imported_at      timestamptz NOT NULL,
    CONSTRAINT investment_order_email_copy_pkey PRIMARY KEY (id),
    CONSTRAINT investment_order_email_copy_gmail_id_key UNIQUE (gmail_id)
);

CREATE INDEX investment_order_email_copy_sent_at_idx ON investment_order_email_copy (sent_at);
