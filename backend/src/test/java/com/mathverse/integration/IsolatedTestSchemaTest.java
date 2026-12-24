package com.mathverse.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Unit tests for {@link IsolatedTestSchema} database-safety guards.
 *
 * <p>These tests never open a database connection: URL validation is pure string
 * resolution, and the {@code current_database()} assertion is exercised against a
 * mocked JDBC connection.
 */
@ExtendWith(MockitoExtension.class)
class IsolatedTestSchemaTest {

    @Test
    void testJdbcUrlAndAdminJdbcUrlResolveOnlyToMathverseTest() {
        String schema = IsolatedTestSchema.newSchemaName("isolated_schema_guard");

        assertThat(schema).startsWith(IsolatedTestSchema.SCHEMA_PREFIX);
        assertThat(IsolatedTestSchema.databaseNameOf(IsolatedTestSchema.testJdbcUrl(schema)))
                .isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(IsolatedTestSchema.adminJdbcUrl()))
                .isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.testJdbcUrl(schema)).contains("currentSchema=" + schema);
    }

    @Test
    void assertJdbcUrlTargetsMathverseTestRejectsMathverseWithoutOpeningConnection() {
        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://localhost:5432/mathverse"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mathverse");

        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://localhost:5432/mathverse?options=search_path%3Dpublic"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://other-host:5432/mathverse"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void assertJdbcUrlTargetsMathverseTestAcceptsMathverseTest() {
        IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest("jdbc:postgresql://localhost:5432/mathverse_test");
        IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://localhost:5432/mathverse_test?currentSchema=mv_test_abcdef");
    }

    @Test
    void assertTargetDatabaseRejectsOtherDatabaseWithoutDdl(@Mock Connection connection,
            @Mock Statement statement, @Mock ResultSet resultSet) throws SQLException {
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT current_database()")).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getString(1)).thenReturn("mathverse");

        assertThatThrownBy(() -> IsolatedTestSchema.assertTargetDatabase(connection))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mathverse");

        // No DDL/DML may be executed against the unsafe database.
        verify(statement, never()).execute(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void assertTargetDatabaseAcceptsMathverseTest(@Mock Connection connection,
            @Mock Statement statement, @Mock ResultSet resultSet) throws SQLException {
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT current_database()")).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getString(1)).thenReturn("mathverse_test");

        IsolatedTestSchema.assertTargetDatabase(connection);

        verify(statement, never()).execute(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void enforceDirectYmlMathverseTestDatasourceRegistersMathverseTestForBothDatasourceAndFlyway(
            @Mock DynamicPropertyRegistry registry) {
        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<Supplier<Object>> supplierCaptor = ArgumentCaptor.forClass(Supplier.class);

        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);

        verify(registry, times(3)).add(keyCaptor.capture(), supplierCaptor.capture());

        List<Supplier<Object>> suppliers = supplierCaptor.getAllValues();
        assertThat(suppliers).hasSize(3);
        assertThat(suppliers.get(0).get()).isEqualTo("jdbc:postgresql://localhost:5432/mathverse_test");
        assertThat(suppliers.get(1).get()).isEqualTo("jdbc:postgresql://localhost:5432/mathverse_test");
        assertThat(suppliers.get(2).get()).isEqualTo("jdbc:postgresql://localhost:5432/mathverse_test");
        assertThat(keyCaptor.getAllValues())
                .containsExactly("spring.datasource.url", "spring.flyway.url", "app.deletion.datasource.url");
    }

    @Test
    void assertJdbcUrlTargetsMathverseTestRejectsMathverseWithQueryStringOverrides() {
        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://localhost:5432/mathverse?currentSchema=mv_test_x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mathverse");

        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://localhost:5432/mathverse?options=search_path%3Dpublic"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void serverUrlUsesCustomHostAndPort() {
        assertThat(IsolatedTestSchema.serverUrl("db.example.com", "5433"))
                .isEqualTo("jdbc:postgresql://db.example.com:5433");
        assertThat(IsolatedTestSchema.serverUrl("other-host", "9999"))
                .isEqualTo("jdbc:postgresql://other-host:9999");
    }

    @Test
    void serverUrlDefaultsToLocalhost5432WhenHostPortBlank() {
        assertThat(IsolatedTestSchema.serverUrl(null, null))
                .isEqualTo("jdbc:postgresql://localhost:5432");
        assertThat(IsolatedTestSchema.serverUrl("", ""))
                .isEqualTo("jdbc:postgresql://localhost:5432");
        assertThat(IsolatedTestSchema.serverUrl("   ", "   "))
                .isEqualTo("jdbc:postgresql://localhost:5432");
    }

    @Test
    void testJdbcUrlAndAdminJdbcUrlAndEnforceDirectYmlShareConfiguredServerUrl() {
        String schema = IsolatedTestSchema.newSchemaName("shared_server_url");

        // All three entry points build on the same configured server URL.
        assertThat(IsolatedTestSchema.adminJdbcUrl())
                .isEqualTo(IsolatedTestSchema.serverUrl() + "/" + IsolatedTestSchema.SANDBOX_DATABASE);
        assertThat(IsolatedTestSchema.testJdbcUrl(schema))
                .isEqualTo(IsolatedTestSchema.serverUrl() + "/" + IsolatedTestSchema.SANDBOX_DATABASE
                        + "?currentSchema=" + schema);

        // All three still resolve to the mathverse_test database only.
        assertThat(IsolatedTestSchema.databaseNameOf(IsolatedTestSchema.adminJdbcUrl()))
                .isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(IsolatedTestSchema.testJdbcUrl(schema)))
                .isEqualTo("mathverse_test");
    }

    @Test
    void assertJdbcUrlTargetsMathverseTestRejectsMathverseRegardlessOfHostOrPort() {
        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://db.example.com:5433/mathverse"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mathverse");

        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://other-host:9999/mathverse?currentSchema=mv_test_x"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://other-host:9999/mathverse?options=search_path%3Dpublic"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void assertJdbcUrlTargetsMathverseTestAcceptsMathverseTestWithCustomHostOrPort() {
        IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://db.example.com:5433/mathverse_test");
        IsolatedTestSchema.assertJdbcUrlTargetsMathverseTest(
                "jdbc:postgresql://other-host:9999/mathverse_test?currentSchema=mv_test_abc");
    }

    @Test
    void serverUrlReadsRealProcessEnvironmentVariablesViaChildJvm() throws Exception {
        String classpath = System.getProperty("java.class.path");
        String javaBin = javaExecutable();

        ProcessBuilder pb = new ProcessBuilder(javaBin, "-cp", classpath,
                "com.mathverse.integration.ServerUrlProbe");
        Map<String, String> env = pb.environment();
        env.put("TEST_DB_HOST", "child-jvm-host");
        env.put("TEST_DB_PORT", "5433");
        pb.redirectErrorStream(true);

        Process process = pb.start();
        String output = readFully(process.getInputStream());
        boolean finished = process.waitFor(15, TimeUnit.SECONDS);

        assertThat(finished).as("child JVM did not finish in time").isTrue();
        assertThat(process.exitValue()).as("child JVM exit code").isZero();
        assertThat(output).as("child JVM serverUrl output")
                .contains("jdbc:postgresql://child-jvm-host:5433");
    }

    @Test
    void serverUrlDefaultsToLocalhost5432ViaChildJvmWhenEnvUnset() throws Exception {
        String classpath = System.getProperty("java.class.path");
        String javaBin = javaExecutable();

        ProcessBuilder pb = new ProcessBuilder(javaBin, "-cp", classpath,
                "com.mathverse.integration.ServerUrlProbe");
        Map<String, String> env = pb.environment();
        env.remove("TEST_DB_HOST");
        env.remove("TEST_DB_PORT");
        pb.redirectErrorStream(true);

        Process process = pb.start();
        String output = readFully(process.getInputStream());
        boolean finished = process.waitFor(15, TimeUnit.SECONDS);

        assertThat(finished).as("child JVM did not finish in time").isTrue();
        assertThat(process.exitValue()).as("child JVM exit code").isZero();
        assertThat(output).as("child JVM serverUrl output")
                .contains("jdbc:postgresql://localhost:5432");
    }

    /** Returns the path to the java executable used by the current JVM. */
    private static String javaExecutable() {
        String javaBin = System.getProperty("java.home") + "/bin/java";
        if (System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            javaBin += ".exe";
        }
        return javaBin;
    }

    /** Reads all bytes from an input stream as a UTF-8 string. */
    private static String readFully(InputStream input) throws IOException {
        return new String(input.readAllBytes(), StandardCharsets.UTF_8).trim();
    }
}
