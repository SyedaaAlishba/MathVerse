-- ============================================================================
-- V11: Add indexes and final cross-table integrity constraints
-- ============================================================================

-- Complete Super Over submission composite FK now that tie_break_questions exists
ALTER TABLE submissions
    ADD CONSTRAINT fk_submissions_tie_break_question
        FOREIGN KEY (tie_break_question_id, question_id)
        REFERENCES tie_break_questions (id, question_id);

-- Enforce single active or paused round per competition
CREATE UNIQUE INDEX uq_rounds_single_active_or_paused_per_competition
    ON rounds (competition_id)
    WHERE status IN ('ACTIVE', 'PAUSED');

-- Team member lookup
CREATE INDEX idx_team_members_team_id
    ON team_members (team_id);

-- Round lookups and automatic round closure
CREATE INDEX idx_rounds_competition_status
    ON rounds (competition_id, status);

CREATE INDEX idx_rounds_status_deadline
    ON rounds (status, deadline_at);

-- Round question retrieval
CREATE INDEX idx_questions_round_status
    ON questions (round_id, status);

-- Submission lookups and Super Over evaluation
CREATE INDEX idx_submissions_round_team
    ON submissions (round_id, team_id);

CREATE INDEX idx_submissions_tie_break_question_submitted_at
    ON submissions (tie_break_question_id, submitted_at);

-- Audit history and operational event reporting
CREATE INDEX idx_audit_logs_created_at
    ON audit_logs (created_at);

CREATE INDEX idx_audit_logs_entity
    ON audit_logs (entity_type, entity_id);

CREATE INDEX idx_audit_logs_action_created_at
    ON audit_logs (action, created_at);
