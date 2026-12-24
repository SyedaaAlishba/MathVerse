package com.mathverse.team;

import com.mathverse.common.InvalidPreviewTokenException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Issues, verifies and persists HMAC-SHA256 signed CSV preview tokens.
 *
 * <p>A token binds the SHA-256 hash of the originally uploaded file bytes (or
 * the competition-scoped binding hash for question imports) with an expiry
 * timestamp, a random nonce and an HMAC signature computed from a server-side
 * signing secret. Confirmation must verify token signature, expiry, uploaded
 * file binding, and the persisted server-side preview record (admin, scope,
 * competition, active/unconsumed/not-invalidated state) before revalidating
 * the batch.
 *
 * <p>The persisted record lets a new preview supersede earlier previews for the
 * same admin/scope/competition and makes each preview token single-use. Only
 * the SHA-256 hash of the signed token is stored.
 */
@Service
public class CsvPreviewTokenService {

    public static final long TOKEN_TTL_SECONDS = 900L;

    /**
     * Substrings that identify known development or placeholder secrets.
     * Production startup rejects any configured secret containing one of these
     * markers, so a known public development/placeholder value can never sign
     * production tokens. The former local-development fallback value itself is
     * deliberately no longer stored anywhere in the source tree.
     */
    private static final String[] PROD_FORBIDDEN_SECRET_MARKERS = {
            "local-development",
            "replace_with",
            "change_me",
            "placeholder"
    };

    private static final int NONCE_BYTES = 16;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final String signingSecret;
    private final Clock clock;
    private final CsvPreviewTokenRepository tokenRepository;

    @Autowired
    public CsvPreviewTokenService(
            @Value("${app.csv.preview-signing-secret}") String signingSecret,
            Environment environment,
            CsvPreviewTokenRepository tokenRepository
    ) {
        this(signingSecret, Clock.systemUTC(), environment, tokenRepository);
    }

    public CsvPreviewTokenService(String signingSecret, Environment environment) {
        this(signingSecret, Clock.systemUTC(), environment, null);
    }

    public CsvPreviewTokenService(String signingSecret, Clock clock) {
        this(signingSecret, clock, null, null);
    }

    /** Test/helper constructor with a fixed clock and a real token repository. */
    public CsvPreviewTokenService(String signingSecret, Clock clock, CsvPreviewTokenRepository tokenRepository) {
        this(signingSecret, clock, null, tokenRepository);
    }

    private CsvPreviewTokenService(
            String signingSecret,
            Clock clock,
            Environment environment,
            CsvPreviewTokenRepository tokenRepository
    ) {
        this.signingSecret = validateSigningSecret(signingSecret, environment);
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.tokenRepository = tokenRepository;
    }

    public CsvPreviewToken issueToken(String fileHash) {
        return issueToken(fileHash, Instant.now(clock));
    }

    private CsvPreviewToken issueToken(String fileHash, Instant issuedAt) {
        if (fileHash == null || fileHash.isBlank()) {
            throw new InvalidPreviewTokenException("CSV file hash must not be blank");
        }
        Instant expiresAt = issuedAt.plusSeconds(TOKEN_TTL_SECONDS).truncatedTo(ChronoUnit.SECONDS);
        long expiryEpochSeconds = expiresAt.getEpochSecond();
        String nonce = generateNonce();
        String signature = computeSignature(fileHash, Long.toString(expiryEpochSeconds), nonce);
        String token = base64Url(fileHash.getBytes(StandardCharsets.UTF_8))
                + "."
                + expiryEpochSeconds
                + "."
                + nonce
                + "."
                + base64Url(signature.getBytes(StandardCharsets.UTF_8));
        return new CsvPreviewToken(token, expiresAt);
    }

    /**
     * Invalidate any active preview token for this admin, scope and
     * competition. Called for every preview attempt (even an invalid file) so
     * an older preview can never be confirmed after the admin starts a new
     * preview.
     */
    public void invalidateActivePreviewTokens(PreviewTokenScope scope, UUID competitionId, UUID adminId) {
        CsvPreviewTokenRepository repository = requireRepository();
        requireLifecycleArguments(scope, adminId);
        Instant now = Instant.now(clock);
        repository.acquirePreviewIssueLock(lockKey(scope, competitionId, adminId));
        repository.invalidateActive(scope.name(), adminId, competitionId, now);
    }

    /**
     * Issue and persist a new preview token bound to the acting admin, scope,
     * competition and file binding hash. Any earlier active preview token for
     * the same admin/scope/competition is invalidated atomically.
     */
    public CsvPreviewToken issuePreviewToken(
            PreviewTokenScope scope,
            UUID competitionId,
            UUID adminId,
            String bindingHash
    ) {
        CsvPreviewTokenRepository repository = requireRepository();
        requireLifecycleArguments(scope, adminId);
        if (bindingHash == null || bindingHash.isBlank()) {
            throw new InvalidPreviewTokenException("CSV file hash must not be blank");
        }
        Instant now = Instant.now(clock);
        repository.acquirePreviewIssueLock(lockKey(scope, competitionId, adminId));
        repository.invalidateActive(scope.name(), adminId, competitionId, now);
        CsvPreviewToken signed = issueToken(bindingHash, now);
        CsvPreviewTokenRecord record = new CsvPreviewTokenRecord(
                sha256Hex(signed.token()),
                scope,
                adminId,
                competitionId,
                bindingHash,
                signed.expiresAt(),
                now
        );
        repository.saveAndFlush(record);
        return signed;
    }

    /**
     * Validate signature, expiry, file binding and the persisted preview
     * record, then atomically mark the token consumed. Fails with
     * {@link InvalidPreviewTokenException} if the token is missing, forged,
     * expired, bound to another admin/competition/scope/file, superseded by a
     * newer preview, or already used.
     */
    public void consumePreviewToken(
            PreviewTokenScope scope,
            UUID competitionId,
            UUID adminId,
            String token,
            String bindingHash
    ) {
        CsvPreviewTokenRepository repository = requireRepository();
        requireLifecycleArguments(scope, adminId);

        // Signature, embedded expiry and uploaded-file binding first.
        verifyToken(token, bindingHash);

        Instant now = Instant.now(clock);
        CsvPreviewTokenRecord record = repository.findByTokenHashForUpdate(sha256Hex(token))
                .orElseThrow(() -> new InvalidPreviewTokenException(
                        "Unknown CSV preview token; preview the file again"));

        if (record.getScope() != scope
                || !Objects.equals(record.getAdminId(), adminId)
                || !Objects.equals(record.getCompetitionId(), competitionId)
                || !Objects.equals(record.getBindingHash(), bindingHash)) {
            throw new InvalidPreviewTokenException(
                    "CSV preview token does not match this preview request; preview the file again");
        }
        if (record.getConsumedAt() != null) {
            throw new InvalidPreviewTokenException(
                    "CSV preview token has already been used; preview the file again");
        }
        if (record.getInvalidatedAt() != null) {
            throw new InvalidPreviewTokenException(
                    "CSV preview token was superseded by a newer preview; preview the file again");
        }
        if (!record.getExpiresAt().isAfter(now)) {
            throw new InvalidPreviewTokenException(
                    "CSV preview token has expired; preview the file again");
        }

        record.setConsumedAt(now);
        repository.saveAndFlush(record);
    }

    public void verifyToken(String token, String fileHash) {
        if (token == null || token.isBlank()) {
            throw new InvalidPreviewTokenException("CSV preview token must not be blank");
        }
        if (fileHash == null) {
            throw new InvalidPreviewTokenException("CSV preview token does not match uploaded file");
        }

        String[] segments = token.split("\\.", -1);
        if (segments.length != 4) {
            throw new InvalidPreviewTokenException("Invalid CSV preview token");
        }

        String tokenHash;
        String tokenNonce = segments[2];
        String tokenSignature;
        long expiryEpochSeconds;
        try {
            tokenHash = decodeBase64Url(segments[0]);
            if (tokenNonce.isBlank()) {
                throw new IllegalArgumentException("nonce must not be blank");
            }
            tokenSignature = decodeBase64Url(segments[3]);
            expiryEpochSeconds = Long.parseLong(segments[1]);
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new InvalidPreviewTokenException("Invalid CSV preview token", exception);
        }

        String expectedSignature = computeSignature(tokenHash, segments[1], tokenNonce);
        if (!MessageDigest.isEqual(
                expectedSignature.getBytes(StandardCharsets.UTF_8),
                tokenSignature.getBytes(StandardCharsets.UTF_8))) {
            throw new InvalidPreviewTokenException("Invalid CSV preview token signature");
        }

        Instant expiresAt;
        try {
            expiresAt = Instant.ofEpochSecond(expiryEpochSeconds);
        } catch (DateTimeException exception) {
            throw new InvalidPreviewTokenException("Invalid CSV preview token expiry", exception);
        }
        if (!expiresAt.isAfter(Instant.now(this.clock))) {
            throw new InvalidPreviewTokenException("CSV preview token has expired");
        }

        if (!MessageDigest.isEqual(
                fileHash.getBytes(StandardCharsets.UTF_8),
                tokenHash.getBytes(StandardCharsets.UTF_8))) {
            throw new InvalidPreviewTokenException("CSV preview token does not match uploaded file");
        }
    }

    private CsvPreviewTokenRepository requireRepository() {
        if (tokenRepository == null) {
            throw new IllegalStateException("CSV preview token repository is required");
        }
        return tokenRepository;
    }

    private static void requireLifecycleArguments(PreviewTokenScope scope, UUID adminId) {
        if (scope == null) {
            throw new IllegalArgumentException("Preview token scope must not be null");
        }
        if (adminId == null) {
            throw new InvalidPreviewTokenException("Authorized active Admin is required");
        }
    }

    private static String lockKey(PreviewTokenScope scope, UUID competitionId, UUID adminId) {
        return scope.name() + ":" + adminId + ":" + (competitionId == null ? "-" : competitionId);
    }

    private static String generateNonce() {
        byte[] bytes = new byte[NONCE_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String computeSignature(String fileHash, String expiryText, String nonce) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(this.signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(
                    (fileHash + "." + expiryText + "." + nonce).getBytes(StandardCharsets.UTF_8));
            return new String(Base64.getUrlEncoder().encode(digest), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to sign CSV preview token", exception);
        }
    }

    private static String validateSigningSecret(String signingSecret, Environment environment) {
        if (signingSecret == null || signingSecret.isBlank()) {
            throw new IllegalStateException("CSV preview signing secret must not be blank");
        }
        String trimmed = signingSecret.trim();
        if (trimmed.length() < 32) {
            throw new IllegalStateException("CSV preview signing secret must be at least 32 characters long");
        }
        if (environment != null && environment.acceptsProfiles(Profiles.of("prod"))) {
            String lower = trimmed.toLowerCase(Locale.ROOT);
            for (String marker : PROD_FORBIDDEN_SECRET_MARKERS) {
                if (lower.contains(marker)) {
                    throw new IllegalStateException(
                            "CSV preview signing secret must not use a known development or placeholder value in production");
                }
            }
        }
        return signingSecret;
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().encodeToString(bytes);
    }

    private static String decodeBase64Url(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to compute token hash", exception);
        }
    }
}
