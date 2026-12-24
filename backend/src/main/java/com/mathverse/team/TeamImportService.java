package com.mathverse.team;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Service
public class TeamImportService {

    private final TeamService teamService;
    private final CsvImportService csvImportService;
    private final CsvPreviewTokenService csvPreviewTokenService;
    private final Clock clock;

    @Autowired
    public TeamImportService(
            TeamService teamService,
            CsvImportService csvImportService,
            CsvPreviewTokenService csvPreviewTokenService
    ) {
        this(teamService, csvImportService, csvPreviewTokenService, Clock.systemUTC());
    }

    public TeamImportService(
            TeamService teamService,
            CsvImportService csvImportService,
            CsvPreviewTokenService csvPreviewTokenService,
            Clock clock
    ) {
        this.teamService = teamService;
        this.csvImportService = csvImportService;
        this.csvPreviewTokenService = csvPreviewTokenService;
        this.clock = clock;
    }

    @Transactional
    public TeamImportPreviewResponse previewImport(byte[] content, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        // Any new preview attempt supersedes earlier previews for this admin.
        csvPreviewTokenService.invalidateActivePreviewTokens(
                PreviewTokenScope.TEAM_IMPORT, null, actingAdmin.getId());
        byte[] safeContent = content == null ? new byte[0] : content;
        CsvImportValidation validation = csvImportService.validate(safeContent);
        String fileHash = csvImportService.sha256Hex(safeContent);
        String token = null;
        Instant expiresAt = null;
        if (validation.isValid() && validation.rowCount() > 0) {
            CsvPreviewToken previewToken = csvPreviewTokenService.issuePreviewToken(
                    PreviewTokenScope.TEAM_IMPORT, null, actingAdmin.getId(), fileHash);
            token = previewToken.token();
            expiresAt = previewToken.expiresAt();
        }
        List<TeamImportTeamView> teams = validation.records().stream()
                .map(record -> new TeamImportTeamView(
                        record.teamLoginId(),
                        record.teamName(),
                        record.registrationReference(),
                        record.members().stream()
                                .map(member -> new TeamImportMemberView(member.memberName(), member.memberRegistrationReference()))
                                .toList()))
                .toList();
        return new TeamImportPreviewResponse(
                fileHash,
                token,
                expiresAt,
                validation.rowCount(),
                validation.isValid(),
                teams,
                validation.errors());
    }

    @Transactional
    public TeamImportConfirmResponse confirmImport(String token, byte[] content, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        byte[] safeContent = content == null ? new byte[0] : content;
        String fileHash = csvImportService.sha256Hex(safeContent);
        csvPreviewTokenService.consumePreviewToken(
                PreviewTokenScope.TEAM_IMPORT, null, actingAdmin.getId(), token, fileHash);
        CsvImportValidation validation = csvImportService.validate(safeContent);
        if (!validation.isValid()) {
            throw new CsvValidationException(validation.errors());
        }
        List<TeamImportRecord> records = validation.records();
        if (records.isEmpty()) {
            throw new InvalidRequestException("CSV batch must contain at least one team row");
        }
        List<Team> imported = teamService.importTeams(records, actingAdmin);
        List<TeamImportConfirmResponse.ImportedTeamView> importedTeams = imported.stream()
                .map(team -> new TeamImportConfirmResponse.ImportedTeamView(
                        team.getId(),
                        team.getTeamLoginId(),
                        team.getTeamName(),
                        team.getRegistrationReference()))
                .toList();
        return new TeamImportConfirmResponse(true, imported.size(), importedTeams);
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null
                || actingAdmin.getStatus() != AdminUserStatus.ACTIVE
                || actingAdmin.getId() == null) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }
}
