-- ============================================================================
-- V17: Prevent duplicate Super Over execution per competition
-- A competition can have at most one Super Over session. Concurrent or repeated
-- creation attempts must not create duplicate tie_breaks rows. The application
-- re-checks under a transactional advisory lock; this unique index is the
-- authoritative database backstop. No existing applied migration is edited.
-- ============================================================================

CREATE UNIQUE INDEX uq_tie_breaks_competition
    ON tie_breaks (competition_id);
