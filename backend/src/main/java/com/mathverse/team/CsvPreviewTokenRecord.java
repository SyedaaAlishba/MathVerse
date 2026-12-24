package com.mathverse.team;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Persisted server-side state for one issued CSV preview token.
 *
 * <p>Only the SHA-256 hash of the signed token is stored; the raw token is
 * returned to the client once and never persisted.
 */
@Entity
@Table(name = "csv_preview_tokens")
public class CsvPreviewTokenRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64, updatable = false)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 40, updatable = false)
    private PreviewTokenScope scope;

    @Column(name = "admin_id", nullable = false, updatable = false)
    private UUID adminId;

    @Column(name = "competition_id", updatable = false)
    private UUID competitionId;

    @Column(name = "binding_hash", nullable = false, length = 64, updatable = false)
    private String bindingHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "invalidated_at")
    private Instant invalidatedAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    protected CsvPreviewTokenRecord() {
    }

    public CsvPreviewTokenRecord(
            String tokenHash,
            PreviewTokenScope scope,
            UUID adminId,
            UUID competitionId,
            String bindingHash,
            Instant expiresAt,
            Instant createdAt
    ) {
        this.tokenHash = tokenHash;
        this.scope = scope;
        this.adminId = adminId;
        this.competitionId = competitionId;
        this.bindingHash = bindingHash;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public PreviewTokenScope getScope() {
        return scope;
    }

    public UUID getAdminId() {
        return adminId;
    }

    public UUID getCompetitionId() {
        return competitionId;
    }

    public String getBindingHash() {
        return bindingHash;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getInvalidatedAt() {
        return invalidatedAt;
    }

    public void setInvalidatedAt(Instant invalidatedAt) {
        this.invalidatedAt = invalidatedAt;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }

    public void setConsumedAt(Instant consumedAt) {
        this.consumedAt = consumedAt;
    }
}
