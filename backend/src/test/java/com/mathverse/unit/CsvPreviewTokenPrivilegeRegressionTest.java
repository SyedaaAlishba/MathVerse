package com.mathverse.unit;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Regression test for the {@code csv_preview_tokens} grant in
 * {@code deployment/database/setup_application_role.sql}.
 *
 * <p>Flyway V27 grants {@code SELECT, INSERT, UPDATE} on {@code csv_preview_tokens} to
 * {@code mathverse_app}, but {@code setup_application_role.sql} runs a blanket
 * {@code REVOKE ALL PRIVILEGES ON ALL TABLES} and then selectively re-grants only a whitelist
 * of tables. If {@code csv_preview_tokens} is omitted from that whitelist, the application
 * loses all privileges on the table (issuance/lookup/invalidation all break).
 *
 * <p>This test reads the SQL script directly (no database connection, no Neon access) and
 * asserts that:
 * <ul>
 *   <li>{@code mathverse_app} is granted exactly {@code SELECT, INSERT, UPDATE} on
 *       {@code csv_preview_tokens}.</li>
 *   <li>{@code mathverse_app} is NOT granted {@code DELETE} on {@code csv_preview_tokens}.</li>
 *   <li>All pre-existing least-privilege grants are preserved (teams/team_members get
 *       SELECT/INSERT/UPDATE with no DELETE; submissions/score_events/audit_logs get
 *       SELECT/INSERT only; question_options remains the sole table with an app DELETE).</li>
 * </ul>
 */
class CsvPreviewTokenPrivilegeRegressionTest {

    private static final String SQL_RELATIVE_CANDIDATES = """
            deployment/database/setup_application_role.sql,
            ../deployment/database/setup_application_role.sql
            """;

    /** Maps a table name to the comma-separated privilege list granted to mathverse_app. */
    private static final Map<String, String> GRANTS = parseMathverseAppTableGrants();

    @Test
    void csvPreviewTokensGrantedSelectInsertUpdateOnly() {
        assertThat(GRANTS).containsKey("csv_preview_tokens")
            .describedAs("setup_application_role.sql must re-grant csv_preview_tokens to mathverse_app after the blanket REVOKE ALL");

        String privileges = normalizePrivileges(GRANTS.get("csv_preview_tokens"));
        assertThat(privileges).isEqualTo("SELECT, INSERT, UPDATE")
            .describedAs("csv_preview_tokens must be granted exactly SELECT, INSERT, UPDATE to mathverse_app");
    }

    @Test
    void csvPreviewTokensNotGrantedDelete() {
        assertThat(GRANTS).containsKey("csv_preview_tokens");
        assertThat(GRANTS.get("csv_preview_tokens")).doesNotContain("DELETE")
            .describedAs("mathverse_app must not have DELETE on csv_preview_tokens");
    }

    @Test
    void existingLeastPrivilegeGrantsArePreserved() {
        // Mutable operational tables: SELECT, INSERT, UPDATE, no DELETE.
        assertTablePrivileges("teams", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("team_members", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("admin_users", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("competitions", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("rounds", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("questions", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("round_participation", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("round_scores", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("qualifications", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("tie_breaks", "SELECT, INSERT, UPDATE", false);
        assertTablePrivileges("tie_break_questions", "SELECT, INSERT, UPDATE", false);

        // Protected append-only tables: SELECT, INSERT only.
        assertTablePrivileges("submissions", "SELECT, INSERT", false);
        assertTablePrivileges("score_events", "SELECT, INSERT", false);
        assertTablePrivileges("audit_logs", "SELECT, INSERT", false);

        // tie_break_participants: SELECT, INSERT only.
        assertTablePrivileges("tie_break_participants", "SELECT, INSERT", false);

        // question_options is the single table where mathverse_app keeps DELETE.
        assertTablePrivileges("question_options", "SELECT, INSERT, UPDATE, DELETE", true);

        // csv_preview_tokens must not appear among the app DELETE tables.
        assertThat(GRANTS.get("csv_preview_tokens")).doesNotContain("DELETE");
    }

    // ------------------------------------------------------------------
    // Parsing helpers
    // ------------------------------------------------------------------

    private static Map<String, String> parseMathverseAppTableGrants() {
        Path sqlFile = locateSqlFile();
        String content;
        try {
            content = Files.readString(sqlFile, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to read " + sqlFile, ex);
        }

        Map<String, String> grants = new LinkedHashMap<>();
        // Matches lines such as:
        //   GRANT SELECT, INSERT, UPDATE ON TABLE csv_preview_tokens TO mathverse_app;
        //   GRANT SELECT, INSERT         ON TABLE tie_break_participants TO mathverse_app;
        Pattern grantPattern = Pattern.compile(
            "^\\s*GRANT\\s+(?<privileges>.+?)\\s+ON\\s+TABLE\\s+(?<table>\\w+)\\s+TO\\s+mathverse_app\\s*;",
            Pattern.CASE_INSENSITIVE);
        for (String line : content.split("\\R")) {
            Matcher m = grantPattern.matcher(line);
            if (m.matches()) {
                String table = m.group("table").toLowerCase();
                String privileges = m.group("privileges");
                grants.merge(table, privileges, (existing, added) -> existing + ", " + added);
            }
        }
        return grants;
    }

    private static Path locateSqlFile() {
        List<Path> candidates = new ArrayList<>();
        for (String candidate : SQL_RELATIVE_CANDIDATES.split(",")) {
            String trimmed = candidate.trim();
            if (!trimmed.isEmpty()) {
                candidates.add(Path.of(trimmed).toAbsolutePath().normalize());
            }
        }
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
            "Could not locate setup_application_role.sql. Tried: " + candidates);
    }

    private static String normalizePrivileges(String privileges) {
        return privileges.replaceAll("\\s+", " ").trim();
    }

    private static void assertTablePrivileges(String table, String expectedPrivileges, boolean allowsDelete) {
        assertThat(GRANTS).containsKey(table)
            .describedAs("setup_application_role.sql must grant privileges on table " + table + " to mathverse_app");
        String privileges = normalizePrivileges(GRANTS.get(table));
        assertThat(privileges).isEqualTo(expectedPrivileges)
            .describedAs("table " + table + " must be granted exactly: " + expectedPrivileges);
        if (!allowsDelete) {
            assertThat(privileges).doesNotContain("DELETE")
                .describedAs("mathverse_app must not have DELETE on table " + table);
        }
    }
}
