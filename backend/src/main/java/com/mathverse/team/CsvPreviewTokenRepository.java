package com.mathverse.team;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface CsvPreviewTokenRepository extends JpaRepository<CsvPreviewTokenRecord, UUID> {

    /**
     * Serialize preview issuance for the same admin/scope/competition so two
     * concurrent previews cannot both leave an active token behind.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(900010, hashtext(:lockKey))", nativeQuery = true)
    void acquirePreviewIssueLock(@Param("lockKey") String lockKey);

    /**
     * Invalidate every still-active preview token for the same admin, scope
     * and competition. Consumed tokens are left as historical records.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE csv_preview_tokens
               SET invalidated_at = :now
             WHERE scope = :scope
               AND admin_id = :adminId
               AND competition_id IS NOT DISTINCT FROM CAST(:competitionId AS uuid)
               AND invalidated_at IS NULL
               AND consumed_at IS NULL
            """, nativeQuery = true)
    int invalidateActive(
            @Param("scope") String scope,
            @Param("adminId") UUID adminId,
            @Param("competitionId") UUID competitionId,
            @Param("now") Instant now
    );

    /**
     * Pessimistically lock one preview-token row while validating and
     * consuming it so concurrent confirmations cannot both succeed.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM CsvPreviewTokenRecord t WHERE t.tokenHash = :tokenHash")
    Optional<CsvPreviewTokenRecord> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);
}
