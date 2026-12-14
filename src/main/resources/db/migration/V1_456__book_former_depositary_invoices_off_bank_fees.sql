INSERT INTO ledger.account (name, purpose, account_type, asset_type)
SELECT DISTINCT REPLACE(bank_fee.name, 'BANK_FEE:', 'FORMER_DEPOSITARY_FEE:'),
                bank_fee.purpose,
                bank_fee.account_type,
                bank_fee.asset_type
FROM ledger.entry e
JOIN ledger.account bank_fee ON bank_fee.id = e.account_id
JOIN ledger.transaction t ON t.id = e.transaction_id
WHERE bank_fee.name LIKE 'BANK_FEE:%'
  AND bank_fee.owner_party_id IS NULL
  AND t.external_reference IN (
    '5a8b4f18-386b-350a-9755-249c4ce3eb88',
    '35afda41-7728-38e4-89af-5430df4ae64b',
    'e25cede6-4e5b-30b8-a558-c7fc6e6c00de',
    'f0db5af0-5b24-357f-b567-53a0fbfda48f',
    'da765135-a69d-302a-82b9-54a860b6a4d5',
    'c4b3799a-5f9b-370c-af12-ae0db845ad38')
  AND NOT EXISTS (
    SELECT 1 FROM ledger.account existing
    WHERE existing.name = REPLACE(bank_fee.name, 'BANK_FEE:', 'FORMER_DEPOSITARY_FEE:')
      AND existing.owner_party_id IS NULL);

UPDATE ledger.entry
SET account_id = (
  SELECT former_depositary_fee.id
  FROM ledger.account bank_fee
  JOIN ledger.account former_depositary_fee
    ON former_depositary_fee.name = REPLACE(bank_fee.name, 'BANK_FEE:', 'FORMER_DEPOSITARY_FEE:')
   AND former_depositary_fee.owner_party_id IS NULL
  WHERE bank_fee.id = ledger.entry.account_id)
WHERE account_id IN (
    SELECT id FROM ledger.account WHERE name LIKE 'BANK_FEE:%' AND owner_party_id IS NULL)
  AND transaction_id IN (
    SELECT id FROM ledger.transaction
    WHERE external_reference IN (
      '5a8b4f18-386b-350a-9755-249c4ce3eb88',
      '35afda41-7728-38e4-89af-5430df4ae64b',
      'e25cede6-4e5b-30b8-a558-c7fc6e6c00de',
      'f0db5af0-5b24-357f-b567-53a0fbfda48f',
      'da765135-a69d-302a-82b9-54a860b6a4d5',
      'c4b3799a-5f9b-370c-af12-ae0db845ad38'));
