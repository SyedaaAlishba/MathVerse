-- ============================================================================
-- V3: Create rounds
-- ============================================================================

CREATE TABLE rounds (
    id                         UUID         NOT NULL,
    competition_id             UUID         NOT NULL,
    round_number               SMALLINT     NOT NULL,
    round_name                 VARCHAR(100) NOT NULL,
    duration_seconds           INTEGER      NOT NULL,
    status                     VARCHAR(25)  NOT NULL,
    started_at                 TIMESTAMPTZ  NULL,
    deadline_at                TIMESTAMPTZ  NULL,
    paused_at                  TIMESTAMPTZ  NULL,
    remaining_seconds_at_pause INTEGER      NULL,
    closed_at                  TIMESTAMPTZ  NULL,
    results_verified_at        TIMESTAMPTZ  NULL,
    results_published_at       TIMESTAMPTZ  NULL,
    created_at                 TIMESTAMPTZ  NOT NULL,
    updated_at                 TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_rounds PRIMARY KEY (id),
    CONSTRAINT fk_rounds_competition FOREIGN KEY (competition_id) REFERENCES competitions (id),
    CONSTRAINT uq_rounds_competition_round_number UNIQUE (competition_id, round_number),
    CONSTRAINT chk_rounds_round_number CHECK (round_number BETWEEN 1 AND 4),
    CONSTRAINT chk_rounds_duration_positive CHECK (duration_seconds > 0),
    CONSTRAINT chk_rounds_status CHECK (
        status IN (
            'READY',
            'ACTIVE',
            'PAUSED',
            'ROUND_CLOSED',
            'RESULTS_PENDING',
            'RESULTS_VERIFIED',
            'RESULTS_PUBLISHED'
        )
    ),
    CONSTRAINT chk_rounds_remaining_seconds_nonnegative CHECK (
        remaining_seconds_at_pause IS NULL OR remaining_seconds_at_pause >= 0
    ),
    CONSTRAINT chk_rounds_active_timestamps CHECK (
        status <> 'ACTIVE' OR (started_at IS NOT NULL AND deadline_at IS NOT NULL)
    ),
    CONSTRAINT chk_rounds_pause_fields CHECK (
        (status = 'PAUSED' AND paused_at IS NOT NULL AND remaining_seconds_at_pause IS NOT NULL)
        OR
        (status <> 'PAUSED' AND paused_at IS NULL AND remaining_seconds_at_pause IS NULL)
    ),
    CONSTRAINT chk_rounds_closed_timestamp CHECK (
        status NOT IN ('ROUND_CLOSED', 'RESULTS_PENDING', 'RESULTS_VERIFIED', 'RESULTS_PUBLISHED')
        OR closed_at IS NOT NULL
    ),
    CONSTRAINT chk_rounds_verified_timestamp CHECK (
        status NOT IN ('RESULTS_VERIFIED', 'RESULTS_PUBLISHED')
        OR (closed_at IS NOT NULL AND results_verified_at IS NOT NULL)
    ),
    CONSTRAINT chk_rounds_published_timestamp CHECK (
        status <> 'RESULTS_PUBLISHED'
        OR (closed_at IS NOT NULL AND results_verified_at IS NOT NULL AND results_published_at IS NOT NULL)
    )
);
