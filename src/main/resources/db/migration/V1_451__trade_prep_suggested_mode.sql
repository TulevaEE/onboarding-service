ALTER TABLE investment_transaction_command ALTER COLUMN mode DROP NOT NULL;

ALTER TABLE investment_transaction_command ADD COLUMN suggested_mode text;
