ALTER TABLE instrument_reference ADD COLUMN official_nav_source varchar(20);
ALTER TABLE instrument_reference ADD COLUMN official_nav_source_id text;
ALTER TABLE instrument_reference ADD COLUMN official_nav_currency varchar(3);

CREATE TABLE investment_official_nav (
    id         bigserial     NOT NULL,
    isin       varchar(12)   NOT NULL,
    nav_date   date          NOT NULL,
    nav        numeric(19,8) NOT NULL,
    currency   varchar(3)    NOT NULL,
    source     varchar(20)   NOT NULL,
    fetched_at timestamptz   NOT NULL,
    CONSTRAINT investment_official_nav_pkey PRIMARY KEY (id),
    CONSTRAINT investment_official_nav_isin_nav_date_key UNIQUE (isin, nav_date),
    CONSTRAINT investment_official_nav_isin_fkey
        FOREIGN KEY (isin) REFERENCES instrument_reference (isin)
);

UPDATE instrument_reference
SET official_nav_source = 'BNP_PARIBAS', official_nav_currency = 'EUR'
WHERE isin IN ('LU1291099718', 'LU1291102447', 'LU1291106356');

UPDATE instrument_reference
SET official_nav_source = 'DWS', official_nav_currency = 'USD'
WHERE isin IN ('IE00BJZ2DC62', 'LU0476289540', 'IE000I9HGDZ3');

UPDATE instrument_reference
SET official_nav_source = 'AMUNDI', official_nav_currency = 'USD'
WHERE isin IN ('IE000QWCYQT0', 'IE000F60HVH9');

UPDATE instrument_reference
SET official_nav_source = 'INVESCO', official_nav_currency = 'USD'
WHERE isin = 'IE00BMDBMY19';

UPDATE instrument_reference
SET official_nav_source = 'VANGUARD', official_nav_source_id = 'E040', official_nav_currency = 'USD'
WHERE isin = 'IE000O58J820';
