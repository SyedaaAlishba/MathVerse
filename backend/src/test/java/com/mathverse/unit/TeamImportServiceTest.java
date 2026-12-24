package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.team.CsvImportService;
import com.mathverse.team.CsvImportValidation;
import com.mathverse.team.CsvPreviewTokenService;
import com.mathverse.team.CsvPreviewToken;
import com.mathverse.team.PreviewTokenScope;
import com.mathverse.team.Team;
import com.mathverse.team.TeamImportConfirmResponse;
import com.mathverse.team.TeamImportPreviewResponse;
import com.mathverse.team.TeamImportService;
import com.mathverse.team.TeamImportRecord;
import com.mathverse.team.TeamService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamImportServiceTest {

    private static final String FILE_HASH = "3a7bd3c9e2f1a4b6c8d0e2f4a6b8c0d2e4f6a8b0c2d4e6f8a0b2c4d6e8f0a2b4c6";
    private static final Instant FIXED_NOW = Instant.parse("2027-01-15T08:00:00Z");

    @Mock
    private TeamService teamService;
    @Mock
    private CsvImportService csvImportService;
    @Mock
    private CsvPreviewTokenService csvPreviewTokenService;

    private TeamImportService teamImportService;
    private AdminUser activeAdmin;
    private UUID adminId;

    @BeforeEach
    void setUp() {
        teamImportService = new TeamImportService(teamService, csvImportService, csvPreviewTokenService, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        activeAdmin = mock(AdminUser.class);
        adminId = UUID.randomUUID();
        lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        lenient().when(activeAdmin.getId()).thenReturn(adminId);
    }

    @Test
    void previewImport_withValidContent_issuesTokenAndReturnsPreview() {
        byte[] content = "team_login_id,team_name\nTEAM-001,Squad".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(csvImportService.validate(any(byte[].class))).thenReturn(new CsvImportValidation(
                List.of(new TeamImportRecord("TEAM-001", "Squad", null, "Pass123!", List.of())),
                List.of()));
        when(csvImportService.sha256Hex(content)).thenReturn(FILE_HASH);
        when(csvPreviewTokenService.issuePreviewToken(PreviewTokenScope.TEAM_IMPORT, null, adminId, FILE_HASH))
                .thenReturn(new CsvPreviewToken("signed-token", FIXED_NOW.plusSeconds(900)));

        TeamImportPreviewResponse response = teamImportService.previewImport(content, activeAdmin);

        assertThat(response.fileHash()).isEqualTo(FILE_HASH);
        assertThat(response.token()).isEqualTo("signed-token");
        assertThat(response.valid()).isTrue();
        assertThat(response.rowCount()).isEqualTo(1);
        verify(csvPreviewTokenService).invalidateActivePreviewTokens(PreviewTokenScope.TEAM_IMPORT, null, adminId);
        verify(csvPreviewTokenService).issuePreviewToken(PreviewTokenScope.TEAM_IMPORT, null, adminId, FILE_HASH);
    }

    @Test
    void previewImport_withInvalidContent_doesNotIssueToken() {
        byte[] content = "team_login_id,team_name\nTEAM-001,Squad".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(csvImportService.validate(any(byte[].class))).thenReturn(new CsvImportValidation(
                List.of(),
                List.of(new com.mathverse.team.CsvRowError(2, "team_name", "Team name must not be blank"))));

        TeamImportPreviewResponse response = teamImportService.previewImport(content, activeAdmin);

        assertThat(response.valid()).isFalse();
        assertThat(response.token()).isNull();
        assertThat(response.errors()).hasSize(1);
        verify(csvPreviewTokenService, never()).issuePreviewToken(any(), any(), any(), anyString());
    }

    @Test
    void previewImport_withEmptyContent_returnsFileErrorAndNoToken() {
        byte[] content = new byte[0];
        when(csvImportService.validate(any(byte[].class))).thenReturn(new CsvImportValidation(
                List.of(),
                List.of(new com.mathverse.team.CsvRowError(null, "file", "CSV file must not be empty"))));
        when(csvImportService.sha256Hex(content)).thenReturn(FILE_HASH);

        TeamImportPreviewResponse response = teamImportService.previewImport(content, activeAdmin);

        assertThat(response.valid()).isFalse();
        assertThat(response.token()).isNull();
        assertThat(response.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("file");
            assertThat(error.rowNumber()).isNull();
        });
        verify(csvPreviewTokenService, never()).issuePreviewToken(any(), any(), any(), anyString());
    }

    @Test
    void confirmImport_withValidTokenAndContent_revalidatesAndImports() {
        byte[] content = "team_login_id,team_name\nTEAM-001,Squad".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        TeamImportRecord record = new TeamImportRecord("TEAM-001", "Squad", null, "Pass123!", List.of());
        when(csvImportService.sha256Hex(content)).thenReturn(FILE_HASH);
        doNothing().when(csvPreviewTokenService).consumePreviewToken(
                PreviewTokenScope.TEAM_IMPORT, null, adminId, "signed-token", FILE_HASH);
        when(csvImportService.validate(any(byte[].class))).thenReturn(new CsvImportValidation(List.of(record), List.of()));
        when(teamService.importTeams(any(), any())).thenReturn(List.of(mock(Team.class)));

        TeamImportConfirmResponse response = teamImportService.confirmImport("signed-token", content, activeAdmin);

        assertThat(response.imported()).isTrue();
        assertThat(response.importedCount()).isEqualTo(1);
        verify(csvPreviewTokenService).consumePreviewToken(
                PreviewTokenScope.TEAM_IMPORT, null, adminId, "signed-token", FILE_HASH);
        verify(teamService).importTeams(any(), any());
    }

    @Test
    void confirmImport_withInvalidContent_throwsAndDoesNotImport() {
        byte[] content = "team_login_id,team_name\nTEAM-001,Squad".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(csvImportService.sha256Hex(content)).thenReturn(FILE_HASH);
        doNothing().when(csvPreviewTokenService).consumePreviewToken(
                PreviewTokenScope.TEAM_IMPORT, null, adminId, "signed-token", FILE_HASH);
        when(csvImportService.validate(any(byte[].class))).thenReturn(new CsvImportValidation(
                List.of(),
                List.of(new com.mathverse.team.CsvRowError(2, "team_name", "Team name must not be blank"))));

        assertThatThrownBy(() -> teamImportService.confirmImport("signed-token", content, activeAdmin))
                .isInstanceOf(com.mathverse.team.CsvValidationException.class);

        verify(teamService, never()).importTeams(any(), any());
    }
}
