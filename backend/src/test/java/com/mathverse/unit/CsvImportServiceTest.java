package com.mathverse.unit;

import com.mathverse.team.CsvImportService;
import com.mathverse.team.CsvImportValidation;
import com.mathverse.team.CsvRowError;
import com.mathverse.team.TeamImportRecord;
import com.mathverse.team.TeamMemberRepository;
import com.mathverse.team.TeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CsvImportServiceTest {

    private static final String HEADER = "team_login_id,team_name,registration_reference,password,"
            + "member_1_name,member_1_registration_reference,member_2_name,member_2_registration_reference,"
            + "member_3_name,member_3_registration_reference";

    @Mock
    private TeamRepository teamRepository;

    @Mock
    private TeamMemberRepository teamMemberRepository;

    private CsvImportService csvImportService;

    @BeforeEach
    void setUp() {
        csvImportService = new CsvImportService(teamRepository, teamMemberRepository);
    }

    @Test
    void sha256Hex_returnsStableHexDigest() {
        String hash = csvImportService.sha256Hex("team-a".getBytes(StandardCharsets.UTF_8));

        assertThat(hash).hasSize(64).matches("[0-9a-f]+");
        assertThat(csvImportService.sha256Hex("team-a".getBytes(StandardCharsets.UTF_8))).isEqualTo(hash);
    }

    @Test
    void validate_acceptsValidTwoMemberTeamRow() {
        byte[] content = validContent(List.of("TEAM-001,Euler Squad,REG-001,Pass123!,Alice,MEM-1,Bob,MEM-2,,"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isTrue();
        assertThat(validation.rowCount()).isEqualTo(1);
        TeamImportRecord record = validation.records().get(0);
        assertThat(record.teamLoginId()).isEqualTo("TEAM-001");
        assertThat(record.teamName()).isEqualTo("Euler Squad");
        assertThat(record.registrationReference()).isEqualTo("REG-001");
        assertThat(record.rawPassword()).isEqualTo("Pass123!");
        assertThat(record.members()).hasSize(2);
    }

    @Test
    void validate_acceptsOptionalThirdMember() {
        byte[] content = validContent(List.of("TEAM-002,Gamma Squad,,Pass123!,Alice,MEM-3,Bob,MEM-4,Cara,MEM-5"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isTrue();
        assertThat(validation.rowCount()).isEqualTo(1);
        assertThat(validation.records().get(0).members()).hasSize(3);
    }

    @Test
    void validate_acceptsUtf8BomAndQuotedCommasAndEscapedQuotes() {
        byte[] content = validContent(List.of(
                "TEAM-007,\"Euler, \"\"The\"\" Squad\",\"REG,007\",Pass123!,Alice,MEM-10,Bob,MEM-11,,"))
                .clone();
        byte[] withBom = new byte[content.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(content, 0, withBom, 3, content.length);

        CsvImportValidation validation = csvImportService.validate(withBom);

        assertThat(validation.isValid()).isTrue();
        TeamImportRecord record = validation.records().get(0);
        assertThat(record.teamName()).isEqualTo("Euler, \"The\" Squad");
        assertThat(record.registrationReference()).isEqualTo("REG,007");
    }

    @Test
    void validate_rejectsBlankRequiredFieldsWithPhysicalRowErrors() {
        byte[] content = validContent(List.of("TEAM-003,,Reg,Pass123!,Alice,MEM-6,,MEM-7,,"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).hasSize(2);
        assertThat(validation.errors().get(0).rowNumber()).isEqualTo(2);
        assertThat(validation.errors().get(0).field()).isEqualTo("team_name");
        assertThat(validation.errors().get(1).rowNumber()).isEqualTo(2);
        assertThat(validation.errors().get(1).field()).isEqualTo("member_2_name");
    }

    @Test
    void validate_usesActualPhysicalLineNumberWhenBlankRowsArePresent() {
        byte[] content = (HEADER + "\n\nTEAM-003,,Reg,Pass123!,Alice,MEM-6,Bob,MEM-7,,\n")
                .getBytes(StandardCharsets.UTF_8);

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.rowNumber()).isEqualTo(3);
            assertThat(error.field()).isEqualTo("team_name");
        });
    }

    @Test
    void validate_rejectsWrongColumnCount() {
        byte[] content = validContent(List.of("TEAM-004,Squad,Reg,Pass123!,Alice,Bob"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).anySatisfy(error -> assertThat(error.field()).isEqualTo("columns"));
    }

    @Test
    void validate_rejectsInvalidHeaderWithRowNumberOne() {
        byte[] content = ("wrong_header,team_name,password\nTEAM-005,Squad,Pass123!\n").getBytes(StandardCharsets.UTF_8);

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("header");
            assertThat(error.rowNumber()).isEqualTo(1);
        });
    }

    @Test
    void validate_rejectsEmptyFileWithNullRowNumber() {
        CsvImportValidation validation = csvImportService.validate(new byte[0]);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.rowCount()).isZero();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("file");
            assertThat(error.rowNumber()).isNull();
        });
    }

    @Test
    void validate_rejectsWhitespaceOnlyFileWithNullRowNumber() {
        CsvImportValidation validation = csvImportService.validate("   \n\t\n".getBytes(StandardCharsets.UTF_8));

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("file");
            assertThat(error.rowNumber()).isNull();
        });
    }

    @Test
    void validate_rejectsHeaderOnlyFileWithHeaderRowNumberOne() {
        CsvImportValidation validation = csvImportService.validate(
                (HEADER + "\n").getBytes(StandardCharsets.UTF_8));

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("header");
            assertThat(error.rowNumber()).isEqualTo(1);
        });
    }

    @Test
    void validate_rejectsUnclosedQuote() {
        byte[] content = validContent(List.of(
                "TEAM-008,\"Unclosed,Reg,Pass123!,Alice,MEM-12,Bob,MEM-13,,"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("csv_format");
            assertThat(error.rowNumber()).isEqualTo(2);
        });
    }

    @Test
    void validate_rejectsTextAfterClosingQuote() {
        byte[] content = validContent(List.of(
                "TEAM-009,\"Squad\"x,Reg,Pass123!,Alice,MEM-14,Bob,MEM-15,,"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("csv_format");
            assertThat(error.rowNumber()).isEqualTo(2);
        });
    }

    @Test
    void validate_rejectsMultilineQuotedField() {
        byte[] content = (HEADER + "\nTEAM-010,\"Squad\ncontinued\",Reg,Pass123!,Alice,MEM-16,Bob,MEM-17,,\n")
                .getBytes(StandardCharsets.UTF_8);

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).anySatisfy(error -> {
            assertThat(error.field()).isEqualTo("csv_format");
            assertThat(error.rowNumber()).isEqualTo(2);
        });
        assertThat(validation.errors()).anySatisfy(error -> {
            assertThat(error.field()).isEqualTo("csv_format");
            assertThat(error.rowNumber()).isEqualTo(3);
        });
    }

    @Test
    void validate_rejectsDuplicateTeamLoginId() {
        when(teamRepository.existsByTeamLoginId("TEAM-006")).thenReturn(true);

        byte[] content = validContent(List.of("TEAM-006,Squad,Reg,Pass123!,Alice,MEM-8,Bob,MEM-9,,"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).anySatisfy(error -> assertThat(error.field()).isEqualTo("team_login_id"));
    }

    @Test
    void validate_rejectsFileExceedingMaximumSize() {
        byte[] oversized = new byte[CsvImportService.MAX_FILE_SIZE_BYTES + 1];

        CsvImportValidation validation = csvImportService.validate(oversized);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).singleElement().satisfies(error -> {
            assertThat(error.field()).isEqualTo("file");
            assertThat(error.rowNumber()).isNull();
        });
    }

    @Test
    void validate_enforcesSchemaLengthsAndPasswordByteLimit() {
        String longTeamName = "x".repeat(CsvImportService.MAX_TEAM_NAME_LENGTH + 1);
        String longPassword = "p".repeat(CsvImportService.MAX_PASSWORD_UTF8_BYTES + 1);
        byte[] content = validContent(List.of(
                "TEAM-011," + longTeamName + ",Reg," + longPassword + ",Alice,MEM-18,Bob,MEM-19,,"));

        CsvImportValidation validation = csvImportService.validate(content);

        assertThat(validation.isValid()).isFalse();
        assertThat(validation.errors()).anySatisfy(error -> assertThat(error.field()).isEqualTo("team_name"));
        assertThat(validation.errors()).anySatisfy(error -> assertThat(error.field()).isEqualTo("password"));
    }

    @Test
    void validate_countsNonBlankRowsOnlyAndAcceptsFiveHundredRows() {
        List<String> rows = new ArrayList<>();
        for (int i = 1; i <= CsvImportService.MAX_TEAM_ROWS; i++) {
            rows.add("TEAM-" + i + ",Squad" + i + ",,Pass123!,Alice,MEM-" + i + "-A,Bob,MEM-" + i + "-B,,");
            rows.add("");
        }

        CsvImportValidation validation = csvImportService.validate(validContent(rows));

        assertThat(validation.isValid()).isTrue();
        assertThat(validation.rowCount()).isEqualTo(CsvImportService.MAX_TEAM_ROWS);
    }

    private byte[] validContent(List<String> dataRows) {
        StringBuilder builder = new StringBuilder();
        builder.append(HEADER).append('\n');
        for (String row : dataRows) {
            builder.append(row).append('\n');
        }
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }
}
