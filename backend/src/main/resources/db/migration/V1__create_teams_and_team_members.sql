-- ============================================================================
-- V1: Create teams and team_members
-- ============================================================================

CREATE TABLE teams (
    id                     UUID         NOT NULL,
    team_login_id          VARCHAR(100) NOT NULL,
    team_name              VARCHAR(150) NOT NULL,
    registration_reference VARCHAR(100) NULL,
    password_hash          VARCHAR(255) NOT NULL,
    status                 VARCHAR(20)  NOT NULL,
    created_at             TIMESTAMPTZ  NOT NULL,
    updated_at             TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_teams PRIMARY KEY (id),
    CONSTRAINT uq_teams_team_login_id UNIQUE (team_login_id),
    CONSTRAINT uq_teams_registration_reference UNIQUE (registration_reference),
    CONSTRAINT chk_teams_status CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

CREATE TABLE team_members (
    id                            UUID         NOT NULL,
    team_id                       UUID         NOT NULL,
    member_name                   VARCHAR(150) NOT NULL,
    member_registration_reference VARCHAR(100) NULL,
    created_at                    TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_team_members PRIMARY KEY (id),
    CONSTRAINT fk_team_members_team FOREIGN KEY (team_id) REFERENCES teams (id),
    CONSTRAINT uq_team_members_registration_reference UNIQUE (member_registration_reference)
);
