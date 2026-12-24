package com.mathverse.integration;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/**
 * Test-only provisioning of a throwaway PostgreSQL schema for integration tests.
 *
 * <p>Every test connection targets the {@code mathverse_test} database only -- never the runtime
 * database {@code mathverse}. Each test class gets its own uniquely named schema (prefixed
 * {@code mv_test_}), migrated independently by Flyway from empty. All tables/records inside it are
 * test-owned; teardown drops only this test-created schema ({@code DROP SCHEMA ... CASCADE}); no
 * pre-existing schemas, tables, or records (including anything in {@code mathverse_test} or any
 * {@code public} schema) are read, modified, or removed.
 *
 * <p>A hard database-name safety assertion ({@code SELECT current_database()}) runs before any
 * schema creation or test DDL/DML and aborts unless the connected database is exactly
 * {@code mathverse_test}. Database overrides that resolve to {@code mathverse} are rejected at URL
 * resolution time, without opening a connection; the runtime assertion then guards every actual
 * connection.
 *
 * <p>The host PostgreSQL server is shared, but the test JDBC URL selects only the freshly created
 * schema via {@code currentSchema}; nothing falls back to {@code public}.
 */
final class IsolatedTestSchema {

    /** Prefix marking schemas created by this test support; never anything else. */
    static final String SCHEMA_PREFIX = "mv_test_";

    /** The only database tests may connect to. Never {@code mathverse}. */
    static final String SANDBOX_DATABASE = "mathverse_test";

    /** Default host when {@code TEST_DB_HOST} is unset. */
    private static final String DEFAULT_HOST = "localhost";

    /** Default port when {@code TEST_DB_PORT} is unset. */
    private static final String DEFAULT_PORT = "5432";

    /**
     * Base server URL, e.g. {@code jdbc:postgresql://localhost:5432}.
     * <p>
     * Defaults to {@code jdbc:postgresql://localhost:5432} for existing development workflows.
     * Override with the {@code TEST_DB_HOST} and {@code TEST_DB_PORT} environment variables so
     * integration tests target a separate scratch PostgreSQL cluster instead of the existing
     * runtime cluster. The {@code mathverse_test} database-name safety checks are unaffected by
     * the host or port.
     */
    static String serverUrl() {
        return serverUrl(System.getenv("TEST_DB_HOST"), System.getenv("TEST_DB_PORT"));
    }

    /**
     * Builds the base server URL from an explicit host and port, applying the defaults when either
     * is blank. Exposed for testing so custom host/port can be verified without mutating process
     * environment variables.
     *
     * @param host the server host, or {@code null}/blank for the default
     * @param port the server port, or {@code null}/blank for the default
     */
    static String serverUrl(String host, String port) {
        return "jdbc:postgresql://"
            + (host == null || host.isBlank() ? DEFAULT_HOST : host)
            + ":"
            + (port == null || port.isBlank() ? DEFAULT_PORT : port);
    }

    private IsolatedTestSchema() {
    }

    /** Unique, safe (lowercase [a-z0-9_]) schema name carrying the test-owned prefix. */
    static String newSchemaName(String testLabel) {
        String sanitized = testLabel == null ? "" : testLabel.toLowerCase().replaceAll("[^a-z0-9_]", "_");
        String compact = sanitized.replaceAll("_+", "_");
        int maxLabel = 30;
        if (compact.length() > maxLabel) {
            compact = compact.substring(0, maxLabel);
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String name = SCHEMA_PREFIX + compact + "_" + suffix;
        return validateName(name);
    }

    /** JDBC URL for tests targeting only this test-owned schema in {@code mathverse_test}. */
    static String testJdbcUrl(String schema) {
        return serverUrl() + "/" + SANDBOX_DATABASE + "?currentSchema=" + validateName(schema);
    }

    /** JDBC URL used by Flyway; migration target schema is chosen separately, in {@code mathverse_test}. */
    static String adminJdbcUrl() {
        return serverUrl() + "/" + SANDBOX_DATABASE;
    }

    static String dbUsername() {
        String value = System.getenv("TEST_DB_USERNAME");
        return (value == null || value.isBlank()) ? "mathverse_user" : value;
    }

    static String dbPassword() {
        String value = System.getenv("TEST_DB_PASSWORD");
        return value == null ? "" : value;
    }

    static String deletionDbUsername() {
        String value = System.getenv("TEST_DB_DELETION_USERNAME");
        return (value == null || value.isBlank()) ? "mathverse_deletion" : value;
    }

    static String deletionDbPassword() {
        String value = System.getenv("TEST_DB_DELETION_PASSWORD");
        return value == null ? "" : value;
    }

    static String appDbUsername() {
        String value = System.getenv("TEST_DB_APP_USERNAME");
        return (value == null || value.isBlank()) ? "mathverse_app" : value;
    }

    static String appDbPassword() {
        String value = System.getenv("TEST_DB_APP_PASSWORD");
        return value == null ? "" : value;
    }

    /** Register Spring datasource + Flyway properties for an isolated, empty schema. */
    static void register(DynamicPropertyRegistry registry, String schema) {
        validateName(schema);

        String datasourceUrl = testJdbcUrl(schema);
        String flywayUrl = adminJdbcUrl();

        // Reject overrides that resolve to the runtime database before touching the database at all.
        assertJdbcUrlTargetsMathverseTest(datasourceUrl);
        assertJdbcUrlTargetsMathverseTest(flywayUrl);

        createSchema(schema);

        String username = dbUsername();
        String password = dbPassword();

        registry.add("spring.datasource.url", () -> datasourceUrl);
        registry.add("spring.datasource.username", () -> username);
        registry.add("spring.datasource.password", () -> password);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("app.deletion.datasource.url", () -> datasourceUrl);
        registry.add("app.deletion.datasource.username", IsolatedTestSchema::deletionDbUsername);
        registry.add("app.deletion.datasource.password", IsolatedTestSchema::deletionDbPassword);

        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.url", () -> flywayUrl);
        registry.add("spring.flyway.user", () -> username);
        registry.add("spring.flyway.password", () -> password);
        registry.add("spring.flyway.schemas", () -> schema);
        registry.add("spring.flyway.default-schema", () -> schema);
        registry.add("spring.flyway.create-schemas", () -> "true");
        registry.add("spring.flyway.clean-disabled", () -> "true");
        registry.add("spring.flyway.clean-on-validation-error", () -> "false");

        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.open-in-view", () -> "false");
        registry.add("app.scheduling.enabled", () -> "false");
    }

    /**
     * Forces both the Spring datasource and Flyway URLs to {@code mathverse_test} for direct-yml
     * integration tests that do not use an isolated schema. Registered via {@link DynamicPropertySource},
     * these take precedence over environment variables and system properties, so external overrides
     * (e.g. {@code SPRING_DATASOURCE_URL}, {@code SPRING_FLYWAY_URL}) cannot redirect the connection
     * to {@code mathverse}. Called before Spring opens any DB connection.
     */
    static void enforceDirectYmlMathverseTestDatasource(DynamicPropertyRegistry registry) {
        String url = serverUrl() + "/" + SANDBOX_DATABASE;
        assertJdbcUrlTargetsMathverseTest(url);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.flyway.url", () -> url);
        registry.add("app.deletion.datasource.url", () -> url);
    }

    /** Create the test-owned empty schema (asserts the target database first). */
    static void createSchema(String schema) {
        executeAdmin("CREATE SCHEMA " + validateName(schema));
    }

    /** Drop ONLY this test-created schema (asserts the target database first). */
    static void dropSchema(String schema) {
        executeAdmin("DROP SCHEMA IF EXISTS " + validateName(schema) + " CASCADE");
    }

    private static void executeAdmin(String sql) {
        try (Connection connection = DriverManager.getConnection(adminJdbcUrl(), dbUsername(), dbPassword())) {
            assertTargetDatabase(connection);
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Isolated test schema SQL failed: " + sql, ex);
        }
    }

    /**
     * Hard safety assertion: aborts unless the connected database is exactly {@code mathverse_test}.
     * Runs before any test DDL/DML on every admin connection used for schema creation and cleanup.
     */
    static void assertTargetDatabase(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT current_database()")) {
            if (!rs.next()) {
                throw new IllegalStateException("Could not determine the current database");
            }
            String actual = rs.getString(1);
            if (!"mathverse_test".equals(actual)) {
                throw new IllegalStateException(
                        "Unsafe test database: " + actual + "; only mathverse_test may be used for tests");
            }
        }
    }

    /**
     * Rejects a JDBC URL that does not resolve to the {@code mathverse_test} database, without
     * opening a connection. The database name is parsed from the URL itself, so overrides that
     * resolve to {@code mathverse} are caught without relying on URL substring checks alone.
     */
    static void assertJdbcUrlTargetsMathverseTest(String jdbcUrl) {
        String database = databaseNameOf(jdbcUrl);
        if (!"mathverse_test".equals(database)) {
            throw new IllegalArgumentException(
                    "Unsafe test datasource: " + jdbcUrl + " resolves to database '" + database
                            + "'; only mathverse_test is permitted for tests");
        }
    }

    /**
     * Parses the database name out of a {@code jdbc:postgresql://...} URL (path segment, before any
     * query string), e.g. {@code mathverse_test} from
     * {@code jdbc:postgresql://localhost:5432/mathverse_test?currentSchema=mv_test_x}.
     */
    static String databaseNameOf(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("Not a PostgreSQL JDBC URL: " + jdbcUrl);
        }
        String rest = jdbcUrl.substring("jdbc:postgresql://".length());
        int pathStart = rest.indexOf('/');
        if (pathStart < 0) {
            throw new IllegalArgumentException("No database in JDBC URL: " + jdbcUrl);
        }
        String path = rest.substring(pathStart + 1);
        int query = path.indexOf('?');
        String database = query < 0 ? path : path.substring(0, query);
        if (database.isBlank()) {
            throw new IllegalArgumentException("Empty database name in JDBC URL: " + jdbcUrl);
        }
        return database;
    }

    private static String validateName(String schema) {
        if (schema == null || !schema.matches("[a-z][a-z0-9_]{0,62}")) {
            throw new IllegalArgumentException("Unsafe schema name: " + schema);
        }
        if (!schema.startsWith(SCHEMA_PREFIX)) {
            throw new IllegalArgumentException("Schema name must start with " + SCHEMA_PREFIX + ": " + schema);
        }
        return schema;
    }
}
