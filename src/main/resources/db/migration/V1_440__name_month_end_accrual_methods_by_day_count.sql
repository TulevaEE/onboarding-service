ALTER TABLE investment_provider_agreement_version
    DROP CONSTRAINT chk_provider_agreement_version_accrual_method;

ALTER TABLE investment_instrument_fee_accrual
    DROP CONSTRAINT chk_instrument_fee_accrual_method;

UPDATE investment_provider_agreement_version
SET accrual_method = 'MONTH_END_HOLDING_30_360'
WHERE accrual_method = 'MONTH_END_HOLDING';

UPDATE investment_provider_agreement_version
SET accrual_method = 'MONTH_END_HOLDING_ACT_365'
WHERE accrual_method = 'QUARTER_AVERAGE_MONTH_END';

UPDATE investment_instrument_fee_accrual
SET accrual_method = 'MONTH_END_HOLDING_30_360'
WHERE accrual_method = 'MONTH_END_HOLDING';

UPDATE investment_instrument_fee_accrual
SET accrual_method = 'MONTH_END_HOLDING_ACT_365'
WHERE accrual_method = 'QUARTER_AVERAGE_MONTH_END';

ALTER TABLE investment_provider_agreement_version
    ADD CONSTRAINT chk_provider_agreement_version_accrual_method
        CHECK (accrual_method IN ('DAILY_HOLDING', 'MONTH_END_HOLDING_30_360',
                                  'MONTH_END_HOLDING_ACT_365'));

ALTER TABLE investment_instrument_fee_accrual
    ADD CONSTRAINT chk_instrument_fee_accrual_method
        CHECK (accrual_method IN ('DAILY_HOLDING', 'MONTH_END_HOLDING_30_360',
                                  'MONTH_END_HOLDING_ACT_365'));
