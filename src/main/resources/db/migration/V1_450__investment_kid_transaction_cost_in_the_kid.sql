ALTER TABLE investment_ocf_publication ADD COLUMN kid_transaction_cost_id bigint;

ALTER TABLE investment_ocf_publication
    ADD CONSTRAINT investment_ocf_publication_kid_transaction_cost_fkey
        FOREIGN KEY (kid_transaction_cost_id) REFERENCES investment_kid_transaction_cost (id);

ALTER TABLE investment_ocf_publication
    ADD CONSTRAINT investment_ocf_publication_kid_tc_only_from_a_calculation
        CHECK (kid_transaction_cost_id IS NULL OR snapshot_id IS NOT NULL);

CREATE INDEX idx_ocf_publication_kid_transaction_cost
    ON investment_ocf_publication (kid_transaction_cost_id);

ALTER TABLE investment_kid_calculation ADD COLUMN kid_transaction_cost_id bigint;

ALTER TABLE investment_kid_calculation ALTER COLUMN ongoing_charges TYPE numeric(26, 24);

ALTER TABLE investment_kid_calculation
    ADD CONSTRAINT investment_kid_calculation_kid_transaction_cost_fkey
        FOREIGN KEY (kid_transaction_cost_id) REFERENCES investment_kid_transaction_cost (id);

CREATE INDEX idx_kid_calculation_kid_transaction_cost
    ON investment_kid_calculation (kid_transaction_cost_id);

ALTER TABLE investment_kid_calculation
    DROP CONSTRAINT investment_kid_calculation_transaction_cost_source;

ALTER TABLE investment_kid_calculation
    ADD CONSTRAINT investment_kid_calculation_transaction_cost_source
        CHECK (transaction_cost_source IN ('PUBLISHED_OCF', 'KID_TRANSACTION_COST_FIGURE'));

ALTER TABLE investment_kid_calculation
    ADD CONSTRAINT investment_kid_calculation_transaction_cost_figure_names_it
        CHECK ((transaction_cost_source = 'KID_TRANSACTION_COST_FIGURE')
               = (kid_transaction_cost_id IS NOT NULL));

ALTER TABLE investment_kid_calculation
    ADD CONSTRAINT investment_kid_calculation_kid_tc_only_from_an_ocf_calculation
        CHECK (kid_transaction_cost_id IS NULL OR ocf_snapshot_id IS NOT NULL);

ALTER TABLE investment_kid_cost ADD COLUMN cost_composition jsonb;

ALTER TABLE investment_kid_cost
    ADD CONSTRAINT investment_kid_cost_composition_only_for_the_first_year
        CHECK (cost_composition IS NULL OR horizon_years = 1);
