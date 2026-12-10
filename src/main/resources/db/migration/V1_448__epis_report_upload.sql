CREATE TABLE epis_report_upload (
    id                   bigserial   NOT NULL,
    report_type          text        NOT NULL,
    content              text        NOT NULL,
    data_date            date,
    payment_month        date,
    peva_rava_cycle_id   bigint,
    uploaded_by          text        NOT NULL,
    uploaded_at          timestamptz NOT NULL,
    investment_report_id bigint      NOT NULL,

    CONSTRAINT epis_report_upload_pkey PRIMARY KEY (id),
    CONSTRAINT fk_epis_report_upload_peva_rava_cycle
        FOREIGN KEY (peva_rava_cycle_id) REFERENCES peva_rava_cycle (id),
    CONSTRAINT fk_epis_report_upload_investment_report
        FOREIGN KEY (investment_report_id) REFERENCES investment_report (id),
    CONSTRAINT epis_report_upload_names_its_period
        CHECK (data_date IS NOT NULL OR payment_month IS NOT NULL OR peva_rava_cycle_id IS NOT NULL)
);

CREATE INDEX idx_epis_report_upload_peva_rava_cycle ON epis_report_upload (peva_rava_cycle_id);
CREATE INDEX idx_epis_report_upload_investment_report ON epis_report_upload (investment_report_id);
CREATE INDEX idx_epis_report_upload_type_data_date ON epis_report_upload (report_type, data_date);
CREATE INDEX idx_epis_report_upload_type_payment_month ON epis_report_upload (report_type, payment_month);

INSERT INTO epis_report_upload (
    report_type, content, data_date, payment_month, peva_rava_cycle_id,
    uploaded_by, uploaded_at, investment_report_id)
SELECT r.report_type,
       jsonb_extract_path_text(r.raw_data, '0', 'csv'),
       CASE
           WHEN r.report_type = 'R45'
               THEN COALESCE(CAST(jsonb_extract_path_text(r.metadata, 'dataDate') AS date), r.report_date)
           ELSE CAST(jsonb_extract_path_text(r.metadata, 'dataDate') AS date)
       END,
       CASE
           WHEN r.report_type = 'R16_FORECASTED_PAYMENTS'
               THEN (SELECT MIN(s.report_date) FROM epis_report_summary s WHERE s.report_id = r.id)
       END,
       CASE
           WHEN r.report_type IN ('R17_PEVA', 'R21_RAVA')
               THEN COALESCE(
                   (SELECT c.id FROM peva_rava_cycle c WHERE c.r17_report_id = r.id OR c.r21_report_id = r.id),
                   (SELECT c.id FROM peva_rava_cycle c
                    WHERE c.lock_date = (SELECT MAX(l.lock_date) FROM peva_rava_cycle l WHERE l.lock_date <= r.report_date)))
       END,
       jsonb_extract_path_text(r.metadata, 'sourceName'),
       COALESCE(CAST(jsonb_extract_path_text(r.metadata, 'loadedAt') AS timestamptz), r.created_at),
       r.id
FROM investment_report r
WHERE r.provider = 'EPIS'
ORDER BY COALESCE(CAST(jsonb_extract_path_text(r.metadata, 'loadedAt') AS timestamptz), r.created_at), r.id;

ALTER TABLE epis_report_summary ADD COLUMN upload_id bigint;

UPDATE epis_report_summary
SET upload_id = (SELECT u.id FROM epis_report_upload u WHERE u.investment_report_id = epis_report_summary.report_id);

ALTER TABLE epis_report_summary ALTER COLUMN upload_id SET NOT NULL;
ALTER TABLE epis_report_summary DROP CONSTRAINT uq_epis_summary_report_fund;
ALTER TABLE epis_report_summary DROP CONSTRAINT fk_epis_summary_report;
ALTER TABLE epis_report_summary DROP COLUMN report_id;
ALTER TABLE epis_report_summary
    ADD CONSTRAINT fk_epis_summary_upload FOREIGN KEY (upload_id) REFERENCES epis_report_upload (id);
ALTER TABLE epis_report_summary
    ADD CONSTRAINT uq_epis_summary_upload_fund UNIQUE (upload_id, fund_code);

ALTER TABLE peva_rava_cycle DROP CONSTRAINT fk_peva_rava_cycle_r17_report;
ALTER TABLE peva_rava_cycle DROP CONSTRAINT fk_peva_rava_cycle_r21_report;
DROP INDEX idx_peva_rava_cycle_r17_report;
DROP INDEX idx_peva_rava_cycle_r21_report;
ALTER TABLE peva_rava_cycle DROP COLUMN r17_report_id;
ALTER TABLE peva_rava_cycle DROP COLUMN r21_report_id;
