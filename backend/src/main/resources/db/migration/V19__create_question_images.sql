-- ============================================================================
-- V19: Securely stored admin-uploaded question images
-- ============================================================================

CREATE TABLE question_images (
    id           UUID         NOT NULL,
    content_type VARCHAR(50)  NOT NULL,
    data         BYTEA        NOT NULL,
    size_bytes   INTEGER      NOT NULL,
    created_by   UUID         NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_question_images PRIMARY KEY (id),
    CONSTRAINT fk_question_images_created_by FOREIGN KEY (created_by) REFERENCES admin_users (id),
    CONSTRAINT chk_question_images_content_type CHECK (content_type IN ('image/png', 'image/jpeg')),
    CONSTRAINT chk_question_images_size CHECK (size_bytes > 0 AND size_bytes <= 5242880),
    CONSTRAINT chk_question_images_size_match CHECK (size_bytes = octet_length(data))
);

-- Images are shared content: authenticated Admins/Teams may retrieve them.
-- Runtime access remains append-only; no UPDATE/DELETE/TRUNCATE privileges.
-- Conditional GRANT ensures safe fresh database provisioning (only if table exists).
DO $$
BEGIN
    IF to_regclass('public.question_images') IS NOT NULL THEN
        EXECUTE 'GRANT SELECT, INSERT ON TABLE public.question_images TO mathverse_app';
    END IF;
END
$$;
