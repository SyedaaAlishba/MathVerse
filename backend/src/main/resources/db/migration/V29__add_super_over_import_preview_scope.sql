-- ============================================================================
-- V29: Allow SUPER_OVER_IMPORT scope for Super Over CSV preview tokens
-- ============================================================================
-- The Super Over question CSV import reuses the existing persisted CSV
-- preview-token lifecycle (issue, bind to file + admin, single-use consume)
-- under its own scope so Super Over import tokens can never be confused with
-- competition-wide MAIN question import or team import tokens. competition_id
-- stays NULL because Super Over questions are independent master records, not
-- assigned to a competition or round. Existing rows and data are untouched.
-- ============================================================================

ALTER TABLE csv_preview_tokens
    DROP CONSTRAINT chk_csv_preview_tokens_scope;

ALTER TABLE csv_preview_tokens
    ADD CONSTRAINT chk_csv_preview_tokens_scope
        CHECK (scope IN ('QUESTION_IMPORT', 'TEAM_IMPORT', 'SUPER_OVER_IMPORT'));
