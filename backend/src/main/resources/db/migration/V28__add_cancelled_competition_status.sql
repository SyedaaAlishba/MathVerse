-- ============================================================================
-- V28: Add terminal CANCELLED competition status
-- ============================================================================
-- CANCELLED is a terminal state: a cancelled competition can never be started,
-- resumed, completed, archived, or transitioned to any other status. It allows
-- an admin to end a competition before it starts, or while it is paused, without
-- completing it. Existing statuses and all historical data are unchanged.

ALTER TABLE competitions DROP CONSTRAINT chk_competitions_status;
ALTER TABLE competitions
    ADD CONSTRAINT chk_competitions_status
    CHECK (status IN ('NOT_STARTED', 'ACTIVE', 'COMPLETED', 'ARCHIVED', 'CANCELLED'));
