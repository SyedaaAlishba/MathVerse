package com.mathverse.team;

import com.mathverse.common.InvalidRequestException;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates team CSV batch uploads (preview/confirm) against the approved column
 * format and the existing team import rules.
 *
 * <p>Format: one row per team with repeated member columns:
 * team_login_id, team_name, registration_reference, password, member_1_name,
 * member_1_registration_reference, member_2_name, member_2_registration_reference,
 * member_3_name, member_3_registration_reference. The third member is optional.
 *
 * <p>Quoted fields are supported on a single physical line: commas inside quotes and
 * escaped double quotes ({@code ""}) are accepted. Unclosed quotes, stray quotes, and
 * characters after a closing quote are rejected. Multiline quoted fields are not
 * supported because the approved format is one team per physical line.
 */
@Service
public class CsvImportService {

    public static final int MAX_FILE_SIZE_BYTES = 5 * 1024 * 1024;
    public static final int MAX_TEAM_ROWS = 500;
    public static final int MAX_TEAM_LOGIN_ID_LENGTH = 100;
    public static final int MAX_TEAM_NAME_LENGTH = 150;
    public static final int MAX_REGISTRATION_REFERENCE_LENGTH = 100;
    public static final int MAX_MEMBER_NAME_LENGTH = 150;
    public static final int MAX_MEMBER_REGISTRATION_REFERENCE_LENGTH = 100;
    public static final int MAX_PASSWORD_UTF8_BYTES = 72;

    private static final List<String> EXPECTED_HEADER = List.of(
            "team_login_id",
            "team_name",
            "registration_reference",
            "password",
            "member_1_name",
            "member_1_registration_reference",
            "member_2_name",
            "member_2_registration_reference",
            "member_3_name",
            "member_3_registration_reference");

    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;

    public CsvImportService(TeamRepository teamRepository, TeamMemberRepository teamMemberRepository) {
        this.teamRepository = teamRepository;
        this.teamMemberRepository = teamMemberRepository;
    }

    public String sha256Hex(byte[] content) {
        if (content == null) {
            throw new InvalidRequestException("CSV content must not be null");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to compute CSV file hash", exception);
        }
    }

    public CsvImportValidation validate(byte[] content) {
        List<CsvRowError> errors = new ArrayList<>();
        List<TeamImportRecord> records = new ArrayList<>();

        if (content == null || content.length == 0) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(null, "file", "CSV file must not be empty")));
        }
        if (content.length > MAX_FILE_SIZE_BYTES) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(null, "file", "CSV file exceeds the maximum allowed size of 5MB")));
        }

        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
        } catch (CharacterCodingException exception) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(null, "encoding", "CSV file must be valid UTF-8")));
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        if (text.isBlank()) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(null, "file", "CSV file must not be empty")));
        }

        List<String> lines = splitLines(text);
        if (lines.isEmpty()) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(null, "file", "CSV file must not be empty")));
        }

        List<String> header;
        try {
            header = splitCsvLine(lines.get(0));
        } catch (CsvFormatException exception) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(1, "header", "Malformed CSV header: " + exception.getMessage())));
        }
        if (!EXPECTED_HEADER.equals(header)) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(1, "header",
                            "CSV header must contain the required columns: " + String.join(",", EXPECTED_HEADER))));
        }
        if (lines.size() < 2) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(1, "header",
                            "CSV must contain a header row and at least one team data row")));
        }

        long nonBlankDataRows = 0;
        for (int i = 1; i < lines.size(); i++) {
            if (!lines.get(i).isBlank()) {
                nonBlankDataRows++;
            }
        }
        if (nonBlankDataRows == 0) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(null, "batch", "CSV must contain at least one team data row")));
        }
        if (nonBlankDataRows > MAX_TEAM_ROWS) {
            return new CsvImportValidation(
                    List.of(),
                    List.of(new CsvRowError(null, "batch",
                            "CSV batch exceeds the maximum of " + MAX_TEAM_ROWS + " team rows")));
        }

        Set<String> seenLoginIds = new HashSet<>();
        Set<String> seenTeamRefs = new HashSet<>();
        Set<String> seenMemberRefs = new HashSet<>();

        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            int rowNumber = i + 1;
            if (line.isBlank()) {
                continue;
            }

            List<String> columns;
            try {
                columns = splitCsvLine(line);
            } catch (CsvFormatException exception) {
                errors.add(new CsvRowError(rowNumber, "csv_format",
                        "Malformed CSV row: " + exception.getMessage()));
                continue;
            }
            if (columns.size() != EXPECTED_HEADER.size()) {
                errors.add(new CsvRowError(rowNumber, "columns",
                        "Row " + rowNumber + " must have exactly " + EXPECTED_HEADER.size() + " columns"));
                continue;
            }

            String teamLoginId = columns.get(0).trim();
            String teamName = columns.get(1).trim();
            String registrationReference = columns.get(2).trim();
            String password = columns.get(3);
            String member1Name = columns.get(4).trim();
            String member1Reference = columns.get(5).trim();
            String member2Name = columns.get(6).trim();
            String member2Reference = columns.get(7).trim();
            String member3Name = columns.get(8).trim();
            String member3Reference = columns.get(9).trim();

            boolean rowValid = true;
            if (teamLoginId.isBlank()) {
                errors.add(new CsvRowError(rowNumber, "team_login_id", "Team login ID must not be blank"));
                rowValid = false;
            }
            if (teamName.isBlank()) {
                errors.add(new CsvRowError(rowNumber, "team_name", "Team name must not be blank"));
                rowValid = false;
            }
            if (password == null || password.isBlank()) {
                errors.add(new CsvRowError(rowNumber, "password", "Team password must not be blank"));
                rowValid = false;
            }
            if (member1Name.isBlank()) {
                errors.add(new CsvRowError(rowNumber, "member_1_name",
                        "Team must have 2 to 3 members: first member name must not be blank"));
                rowValid = false;
            }
            if (member2Name.isBlank()) {
                errors.add(new CsvRowError(rowNumber, "member_2_name",
                        "Team must have 2 to 3 members: second member name must not be blank"));
                rowValid = false;
            }

            rowValid &= checkLength(errors, rowNumber, "team_login_id", teamLoginId, MAX_TEAM_LOGIN_ID_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "team_name", teamName, MAX_TEAM_NAME_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "registration_reference", registrationReference,
                    MAX_REGISTRATION_REFERENCE_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "member_1_name", member1Name, MAX_MEMBER_NAME_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "member_1_registration_reference", member1Reference,
                    MAX_MEMBER_REGISTRATION_REFERENCE_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "member_2_name", member2Name, MAX_MEMBER_NAME_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "member_2_registration_reference", member2Reference,
                    MAX_MEMBER_REGISTRATION_REFERENCE_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "member_3_name", member3Name, MAX_MEMBER_NAME_LENGTH);
            rowValid &= checkLength(errors, rowNumber, "member_3_registration_reference", member3Reference,
                    MAX_MEMBER_REGISTRATION_REFERENCE_LENGTH);
            if (password != null && !password.isBlank()
                    && password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_UTF8_BYTES) {
                errors.add(new CsvRowError(rowNumber, "password",
                        "Team password must not exceed " + MAX_PASSWORD_UTF8_BYTES + " UTF-8 bytes"));
                rowValid = false;
            }
            if (!rowValid) {
                continue;
            }

            if (!seenLoginIds.add(teamLoginId) || teamRepository.existsByTeamLoginId(teamLoginId)) {
                errors.add(new CsvRowError(rowNumber, "team_login_id",
                        "Duplicate team login ID: " + teamLoginId));
                continue;
            }

            String teamRef = nullable(registrationReference);
            if (teamRef != null && (!seenTeamRefs.add(teamRef) || teamRepository.existsByRegistrationReference(teamRef))) {
                errors.add(new CsvRowError(rowNumber, "registration_reference",
                        "Duplicate team registration reference: " + teamRef));
                continue;
            }

            List<TeamImportRecord.MemberImportRecord> members = new ArrayList<>();
            members.add(new TeamImportRecord.MemberImportRecord(member1Name, nullable(member1Reference)));
            members.add(new TeamImportRecord.MemberImportRecord(member2Name, nullable(member2Reference)));
            if (!member3Name.isBlank()) {
                members.add(new TeamImportRecord.MemberImportRecord(member3Name, nullable(member3Reference)));
            }

            boolean memberConflict = false;
            for (TeamImportRecord.MemberImportRecord member : members) {
                if (member.memberRegistrationReference() != null
                        && (!seenMemberRefs.add(member.memberRegistrationReference())
                        || teamMemberRepository.existsByMemberRegistrationReference(
                        member.memberRegistrationReference()))) {
                    errors.add(new CsvRowError(rowNumber, "member_registration_reference",
                            "Duplicate member registration reference: " + member.memberRegistrationReference()));
                    memberConflict = true;
                    break;
                }
            }
            if (memberConflict) {
                continue;
            }

            records.add(new TeamImportRecord(
                    teamLoginId,
                    teamName,
                    teamRef,
                    password,
                    members));
        }

        return new CsvImportValidation(records, errors);
    }

    private static boolean checkLength(
            List<CsvRowError> errors,
            int rowNumber,
            String field,
            String value,
            int maxLength
    ) {
        if (value == null || value.isBlank()) {
            return true;
        }
        if (value.codePointCount(0, value.length()) > maxLength) {
            errors.add(new CsvRowError(rowNumber, field,
                    field + " must be " + maxLength + " characters or fewer"));
            return false;
        }
        return true;
    }

    private List<String> splitLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\r\n|\r|\n", -1)) {
            lines.add(line);
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return lines;
    }

    /**
     * Parses one physical CSV line with quote-aware semantics.
     *
     * @throws CsvFormatException when quoting is malformed
     */
    private List<String> splitCsvLine(String line) {
        List<String> columns = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean unquotedContent = false;
        boolean afterClosingQuote = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                        afterClosingQuote = true;
                    }
                } else {
                    field.append(c);
                }
                continue;
            }

            if (afterClosingQuote) {
                if (c == ',') {
                    columns.add(field.toString().trim());
                    field.setLength(0);
                    afterClosingQuote = false;
                    unquotedContent = false;
                } else if (!Character.isWhitespace(c)) {
                    throw new CsvFormatException("unexpected content after closing quote");
                }
                continue;
            }

            if (c == '"') {
                if (unquotedContent) {
                    throw new CsvFormatException("quote inside unquoted field");
                }
                field.setLength(0);
                inQuotes = true;
            } else if (c == ',') {
                columns.add(field.toString().trim());
                field.setLength(0);
                unquotedContent = false;
            } else {
                field.append(c);
                if (!Character.isWhitespace(c)) {
                    unquotedContent = true;
                }
            }
        }

        if (inQuotes) {
            throw new CsvFormatException("unclosed quoted field");
        }
        columns.add(field.toString().trim());
        return columns;
    }

    private static String nullable(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private static final class CsvFormatException extends RuntimeException {
        private CsvFormatException(String message) {
            super(message);
        }
    }
}
