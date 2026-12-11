INSERT INTO investment_parameter_change (parameter_name, fund_code, isin, effective_date, change_type, reason, change_source_type, change_source_reference, dashboard_proposal_id, proposed_by, proposer_name, proposed_at, requested_by, operator_statement_id, created_at)
VALUES
  ('INSTRUMENT_TRADING_EXCEPTION', NULL, 'IE00BMDBMY19', DATE '2025-12-01', 'VERSION', 'Snapshot venue and fast sell', 'DECISION', 'Snapshot', 'snapshot-IE00BMDBMY19', 'snapshot', 'Snapshot', CURRENT_TIMESTAMP, 'snapshot', 'snapshot-IE00BMDBMY19', CURRENT_TIMESTAMP),
  ('INSTRUMENT_TRADING_EXCEPTION', NULL, 'LU1291102447', DATE '2025-12-01', 'VERSION', 'Snapshot venue and fast sell', 'DECISION', 'Snapshot', 'snapshot-LU1291102447', 'snapshot', 'Snapshot', CURRENT_TIMESTAMP, 'snapshot', 'snapshot-LU1291102447', CURRENT_TIMESTAMP),
  ('INSTRUMENT_TRADING_EXCEPTION', NULL, 'LU1291106356', DATE '2025-12-01', 'VERSION', 'Snapshot venue and fast sell', 'DECISION', 'Snapshot', 'snapshot-LU1291106356', 'snapshot', 'Snapshot', CURRENT_TIMESTAMP, 'snapshot', 'snapshot-LU1291106356', CURRENT_TIMESTAMP),
  ('INSTRUMENT_TRADING_EXCEPTION', NULL, 'LU0476289540', DATE '2025-12-01', 'VERSION', 'Snapshot fast sell', 'DECISION', 'Snapshot', 'snapshot-LU0476289540', 'snapshot', 'Snapshot', CURRENT_TIMESTAMP, 'snapshot', 'snapshot-LU0476289540', CURRENT_TIMESTAMP),
  ('INSTRUMENT_TRADING_EXCEPTION', NULL, 'LU1291099718', DATE '2025-12-01', 'VERSION', 'Snapshot fast sell', 'DECISION', 'Snapshot', 'snapshot-LU1291099718', 'snapshot', 'Snapshot', CURRENT_TIMESTAMP, 'snapshot', 'snapshot-LU1291099718', CURRENT_TIMESTAMP);

INSERT INTO investment_instrument_trading_exception (isin, effective_date, order_venue, fast_sell, change_id)
SELECT isin, effective_date, 'SEB', false, id FROM investment_parameter_change
WHERE parameter_name = 'INSTRUMENT_TRADING_EXCEPTION' AND isin IN ('IE00BMDBMY19', 'LU1291102447', 'LU1291106356');

INSERT INTO investment_instrument_trading_exception (isin, effective_date, order_venue, fast_sell, change_id)
SELECT isin, effective_date, NULL, false, id FROM investment_parameter_change
WHERE parameter_name = 'INSTRUMENT_TRADING_EXCEPTION' AND isin IN ('LU0476289540', 'LU1291099718');
