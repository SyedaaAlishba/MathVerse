-- ============================================================================
-- V26: Add pause_cause tracking to Super Over tie breaks
-- ============================================================================
-- Adds a pause_cause column to the tie_breaks table to track whether a Super
-- Over is paused due to an independent admin action or a competition-wide global
-- pause. This enables correct resume behavior that preserves independently paused
-- Super Overs when the global pause is lifted.
--
-- Pause cause values:
--   NONE      - Super Over is not currently paused
--   INDEPENDENT - Super Over was paused via pauseSuperOver() by an admin
--   GLOBAL    - Super Over was paused via pauseForGlobalCompetition()
--
-- The column defaults to NULL for existing rows (pre-V26 Super Overs'
-- pause_cause was not tracked; NULL signals "cause unknown, treat
-- conservatively"). The pause_cause is only set when pause/resume
-- actions are performed application-side.
-- ============================================================================

ALTER TABLE tie_breaks ADD COLUMN pause_cause VARCHAR(20) NULL DEFAULT NULL;