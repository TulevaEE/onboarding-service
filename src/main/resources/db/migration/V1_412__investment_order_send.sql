CREATE TABLE investment_order_send (
    id                        bigserial   NOT NULL,
    trade_date                date        NOT NULL,
    package_number            integer     NOT NULL,
    files_made_at             timestamptz NOT NULL,
    fingerprint               varchar(64),
    sent_by                   text        NOT NULL,
    sender_name               text        NOT NULL,
    first_confirmed_by        text,
    dashboard_package_id      text,
    dashboard_package_version bigint,
    operator_statement_id     text,
    created_at                timestamptz NOT NULL,
    CONSTRAINT investment_order_send_pkey PRIMARY KEY (id),
    CONSTRAINT investment_order_send_package_number_check CHECK (package_number >= 1),
    CONSTRAINT investment_order_send_dashboard_package_key
        UNIQUE (dashboard_package_id, dashboard_package_version),
    CONSTRAINT investment_order_send_dashboard_check
        CHECK ((dashboard_package_id IS NULL
                    AND dashboard_package_version IS NULL
                    AND first_confirmed_by IS NULL
                    AND operator_statement_id IS NULL)
            OR (dashboard_package_id IS NOT NULL
                    AND dashboard_package_version IS NOT NULL
                    AND fingerprint IS NOT NULL
                    AND first_confirmed_by IS NOT NULL
                    AND operator_statement_id IS NOT NULL))
);

CREATE INDEX investment_order_send_trade_date_idx ON investment_order_send (trade_date);

CREATE TABLE investment_order_send_batch (
    order_send_id bigint NOT NULL,
    batch_id      bigint NOT NULL,
    CONSTRAINT investment_order_send_batch_pkey PRIMARY KEY (order_send_id, batch_id),
    CONSTRAINT investment_order_send_batch_order_send_id_fkey
        FOREIGN KEY (order_send_id) REFERENCES investment_order_send (id),
    CONSTRAINT investment_order_send_batch_batch_id_fkey
        FOREIGN KEY (batch_id) REFERENCES investment_transaction_batch (id)
);

CREATE INDEX investment_order_send_batch_batch_id_idx ON investment_order_send_batch (batch_id);

CREATE TABLE investment_order_email (
    id            bigserial   NOT NULL,
    order_send_id bigint      NOT NULL,
    email_kind    text        NOT NULL,
    text_override text,
    status        text        NOT NULL,
    status_at     timestamptz NOT NULL,
    status_by     text        NOT NULL,
    attempt       integer     NOT NULL,
    note          text,
    problem       text,
    version       bigint      NOT NULL,
    CONSTRAINT investment_order_email_pkey PRIMARY KEY (id),
    CONSTRAINT investment_order_email_order_send_id_fkey
        FOREIGN KEY (order_send_id) REFERENCES investment_order_send (id),
    CONSTRAINT investment_order_email_kind_key UNIQUE (order_send_id, email_kind),
    CONSTRAINT investment_order_email_kind_check
        CHECK (email_kind IN ('FT', 'SEB_ETF', 'SEB_FUND', 'UUID')),
    CONSTRAINT investment_order_email_status_check
        CHECK (status IN ('SENDING', 'SENT', 'FAILED', 'UNKNOWN', 'MANUAL')),
    CONSTRAINT investment_order_email_manual_note_check
        CHECK (status <> 'MANUAL' OR note IS NOT NULL),
    CONSTRAINT investment_order_email_attempt_check CHECK (attempt >= 1)
);

CREATE TABLE investment_order_email_recipient (
    id                  bigserial NOT NULL,
    order_email_id      bigint    NOT NULL,
    attempt             integer   NOT NULL,
    address             text      NOT NULL,
    recipient_type      text      NOT NULL,
    mandrill_message_id text,
    mandrill_status     text,
    reject_reason       text,
    bounced_at          timestamptz,
    bounce_event        text,
    deferred_at         timestamptz,
    CONSTRAINT investment_order_email_recipient_pkey PRIMARY KEY (id),
    CONSTRAINT investment_order_email_recipient_order_email_id_fkey
        FOREIGN KEY (order_email_id) REFERENCES investment_order_email (id),
    CONSTRAINT investment_order_email_recipient_type_check
        CHECK (recipient_type IN ('TO', 'CC'))
);

CREATE INDEX investment_order_email_recipient_order_email_id_idx
    ON investment_order_email_recipient (order_email_id);

CREATE INDEX investment_order_email_recipient_mandrill_message_id_idx
    ON investment_order_email_recipient (mandrill_message_id);
