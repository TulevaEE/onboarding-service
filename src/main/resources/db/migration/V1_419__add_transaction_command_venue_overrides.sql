ALTER TABLE investment_transaction_command ADD COLUMN venue_overrides jsonb NOT NULL DEFAULT '[]';
