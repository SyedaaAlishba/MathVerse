-- ============================================================================
-- V20: Optional per-question explanation (bulk question import + admin review)
-- ============================================================================

ALTER TABLE questions
    ADD COLUMN explanation TEXT NULL;
