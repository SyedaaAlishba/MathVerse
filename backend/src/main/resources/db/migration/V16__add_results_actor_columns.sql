-- ============================================================================
-- V16: Persist verifier/publisher identity for results verification & publication
-- Adds nullable actor columns on rounds referencing admin_users.
-- Existing rows (and RESULTS_* inserts without these values) remain valid;
-- the application populates them on verification/publication. No data removed,
-- no existing constraint weakened.
-- ============================================================================

ALTER TABLE rounds ADD COLUMN results_verified_by UUID NULL;
ALTER TABLE rounds ADD COLUMN results_published_by UUID NULL;

ALTER TABLE rounds
    ADD CONSTRAINT fk_rounds_results_verified_by
    FOREIGN KEY (results_verified_by) REFERENCES admin_users (id);

ALTER TABLE rounds
    ADD CONSTRAINT fk_rounds_results_published_by
    FOREIGN KEY (results_published_by) REFERENCES admin_users (id);
