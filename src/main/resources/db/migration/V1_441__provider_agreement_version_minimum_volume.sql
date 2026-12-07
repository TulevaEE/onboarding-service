ALTER TABLE investment_provider_agreement_version ADD COLUMN minimum_volume numeric(19, 2);

ALTER TABLE investment_provider_agreement_version ADD COLUMN minimum_volume_currency varchar(3);

ALTER TABLE investment_provider_agreement_version
    ADD CONSTRAINT chk_provider_agreement_version_minimum_volume
        CHECK ((minimum_volume IS NULL AND minimum_volume_currency IS NULL)
            OR (minimum_volume IS NOT NULL AND minimum_volume > 0
                AND minimum_volume_currency IS NOT NULL
                AND minimum_volume_currency IN ('EUR', 'USD')));
