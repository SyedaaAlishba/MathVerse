package com.mathverse.unit;

import com.mathverse.team.CsvPreviewTokenService;
import com.mathverse.team.CsvPreviewToken;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(MockitoExtension.class)
class CsvPreviewTokenServiceTest {

    private static final String FILE_HASH = "3a7bd3c9e2f1a4b6c8d0e2f4a6b8c0d2e4f6a8b0c2d4e6f8a0b2c4d6e8f0a2b4c6";
    private static final Instant FIXED_NOW = Instant.parse("2027-01-15T08:00:00Z");
    /** Neutral unit-test secret; never a real or development-fallback value. */
    private static final String SIGNING_SECRET = "unit-test-csv-preview-signing-secret-0123456789abcdef";

    private CsvPreviewTokenService csvPreviewTokenService;
    private Clock clock;

    @BeforeEach
    void setUp() {
        csvPreviewTokenService = new CsvPreviewTokenService(SIGNING_SECRET, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
    }

    @Test
    void issueToken_returnsTokenBoundToFileHashAndFutureExpiry() {
        CsvPreviewToken token = csvPreviewTokenService.issueToken(FILE_HASH);

        assertThat(token.token()).isNotBlank();
        assertThat(token.expiresAt()).isAfter(FIXED_NOW);
        assertThat(token.expiresAt()).isBefore(FIXED_NOW.plusSeconds(1000));
    }

    @Test
    void verifyToken_withMatchingFileHashAndValidSignatureSucceeds() {
        CsvPreviewToken token = csvPreviewTokenService.issueToken(FILE_HASH);

        assertThatCode(() -> csvPreviewTokenService.verifyToken(token.token(), FILE_HASH))
                .doesNotThrowAnyException();
    }

    @Test
    void verifyToken_withForgedSignature_rejectsToken() {
        CsvPreviewToken token = csvPreviewTokenService.issueToken(FILE_HASH);
        String[] segments = token.token().split("\\.");
        String forgedToken = segments[0] + "." + segments[1] + "." + segments[2] + "."
                + "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";

        assertThatThrownBy(() -> csvPreviewTokenService.verifyToken(forgedToken, FILE_HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid CSV preview token signature");
    }

    @Test
    void issueToken_usesFreshNonceSoRepeatedPreviewOfSameFileYieldsDifferentTokens() {
        CsvPreviewToken first = csvPreviewTokenService.issueToken(FILE_HASH);
        CsvPreviewToken second = csvPreviewTokenService.issueToken(FILE_HASH);

        assertThat(first.token()).isNotEqualTo(second.token());
        assertThatCode(() -> csvPreviewTokenService.verifyToken(first.token(), FILE_HASH))
                .doesNotThrowAnyException();
        assertThatCode(() -> csvPreviewTokenService.verifyToken(second.token(), FILE_HASH))
                .doesNotThrowAnyException();
    }

    @Test
    void verifyToken_withChangedFileHash_rejectsToken() {
        CsvPreviewToken token = csvPreviewTokenService.issueToken(FILE_HASH);

        assertThatThrownBy(() -> csvPreviewTokenService.verifyToken(token.token(), "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CSV preview token does not match uploaded file");
    }

    @Test
    void verifyToken_withExpiredToken_rejectsToken() {
        CsvPreviewTokenService expiredService = new CsvPreviewTokenService(SIGNING_SECRET, Clock.fixed(
                Instant.parse("2027-01-15T08:00:00Z").minusSeconds(3600), ZoneOffset.UTC));
        CsvPreviewToken token = expiredService.issueToken(FILE_HASH);
        CsvPreviewTokenService laterVerificationService = new CsvPreviewTokenService(
                SIGNING_SECRET, Clock.fixed(Instant.parse("2027-01-15T09:00:00Z"), ZoneOffset.UTC));

        assertThatThrownBy(() -> laterVerificationService.verifyToken(token.token(), FILE_HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CSV preview token has expired");
    }

    @Test
    void verifyToken_withBlankToken_rejectsToken() {
        assertThatThrownBy(() -> csvPreviewTokenService.verifyToken(" ", FILE_HASH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CSV preview token must not be blank");
    }

    @Test
    void verifyToken_withMalformedBase64OrExpiry_returnsClientErrorNotServerError() {
        assertThatThrownBy(() -> csvPreviewTokenService.verifyToken("%%%.123.nonce.%%%", FILE_HASH))
                .isInstanceOf(com.mathverse.common.InvalidPreviewTokenException.class);
        assertThatThrownBy(() -> csvPreviewTokenService.verifyToken("abc.not-a-number.nonce.def", FILE_HASH))
                .isInstanceOf(com.mathverse.common.InvalidPreviewTokenException.class);
        assertThatThrownBy(() -> csvPreviewTokenService.verifyToken("abc.123", FILE_HASH))
                .isInstanceOf(com.mathverse.common.InvalidPreviewTokenException.class);
    }

    @Test
    void productionProfile_rejectsKnownDevelopmentMarkerSecret() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        // Any secret carrying a known development/placeholder marker is rejected
        // in prod (the former hardcoded fallback value is no longer stored in
        // source; the marker check preserves the same protection).
        assertThatThrownBy(() -> new CsvPreviewTokenService(
                "unit-test-local-development-secret-0123456789abcdef", environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not use a known development or placeholder value");
    }

    @Test
    void productionProfile_rejectsPlaceholderMarkerSecret() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThatThrownBy(() -> new CsvPreviewTokenService(
                "unit-test-replace_with-placeholder-secret-0123456789abcdef", environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not use a known development or placeholder value");
    }

    @Test
    void productionProfile_acceptsNonDevelopmentSecret() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThatCode(() -> new CsvPreviewTokenService(
                "production-preview-signing-secret-0123456789abcdef", environment))
                .doesNotThrowAnyException();
    }

    @Test
    void constructor_rejectsBlankSigningSecret() {
        assertThatThrownBy(() -> new CsvPreviewTokenService(" ", clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not be blank");
    }

    @Test
    void constructor_rejectsNullSigningSecret() {
        // Missing signing secrets must fail safely at startup/bean creation.
        assertThatThrownBy(() -> new CsvPreviewTokenService((String) null, clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not be blank");
    }

    @Test
    void constructor_rejectsShortSigningSecret() {
        assertThatThrownBy(() -> new CsvPreviewTokenService("short-secret", clock))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 characters");
    }
}
