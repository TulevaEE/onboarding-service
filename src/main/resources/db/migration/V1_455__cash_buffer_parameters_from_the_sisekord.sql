UPDATE investment_parameter_source s
SET source_type = 'SISEKORD', source_document = 'Sisekord 4', source_point = NULL
WHERE s.parameter_name IN (
    'CASH_BUFFER_OUTFLOW_PERCENTILE',
    'CASH_BUFFER_INFLOW_PERCENTILE',
    'CASH_BUFFER_INFLOW_CREDIT',
    'CASH_BUFFER_SETTLEMENT_HORIZON_DAYS',
    'CASH_BUFFER_DRIFT_THRESHOLD',
    'CASH_BUFFER_DRIFT_CONSECUTIVE_RUNS')
  AND s.source_type = 'UNKNOWN'
  AND NOT EXISTS (SELECT 1 FROM investment_parameter_source_change c
                  WHERE c.parameter_name = s.parameter_name);
