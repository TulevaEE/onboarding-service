CREATE TABLE admin_spent_operator_statement
(
  jti      TEXT        NOT NULL,
  spent_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT admin_spent_operator_statement_pk PRIMARY KEY (jti)
);
