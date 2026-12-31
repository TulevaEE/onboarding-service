CREATE TABLE institutional_sector (
    list_date date NOT NULL,
    registry_code text NOT NULL,
    esa_sector text NOT NULL,
    eesti_pank_client_identifier text NOT NULL,
    eesti_pank_additional_identifier text,
    CONSTRAINT pk_institutional_sector PRIMARY KEY (list_date, registry_code)
);
