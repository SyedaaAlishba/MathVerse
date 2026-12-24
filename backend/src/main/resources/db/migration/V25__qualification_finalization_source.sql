-- ============================================================================
-- V25: Qualification finalization source (truthfulness correction)
--
-- Makes qualifications.verified_by nullable so SYSTEM-finalized qualifications
-- (automatic round-close flow) do not imply a fake Admin verifier.
-- Adds qualifications.finalization_source (ADMIN | SYSTEM) with a CHECK
-- constraint enforcing valid combinations:
--   ADMIN  -> verified_by IS NOT NULL (an authorized Admin verified)
--   SYSTEM -> verified_by IS NULL     (no Admin acted as verifier)
--
-- Existing rows keep their verified_by values and get finalization_source = 'ADMIN'
-- via the column DEFAULT. No historical re-attribution; no data invented.
--
-- No DROP, no DELETE, no TRUNCATE. Append-only history preserved.
-- ============================================================================

ALTER TABLE qualifications
    ALTER COLUMN verified_by DROP NOT NULL;

ALTER TABLE qualifications
    ADD COLUMN finalization_source VARCHAR(10) NOT NULL DEFAULT 'ADMIN';

ALTER TABLE qualifications
    ADD CONSTRAINT chk_qualifications_finalization_source
        CHECK (finalization_source IN ('ADMIN', 'SYSTEM'));

ALTER TABLE qualifications
    ADD CONSTRAINT chk_qualifications_verified_by_source
        CHECK (
            (finalization_source = 'ADMIN'  AND verified_by IS NOT NULL) OR
            (finalization_source = 'SYSTEM' AND verified_by IS NULL)
        );

-- ============================================================================
-- End V25
-- ============================================================================
