# MathVerse Backend

Spring Boot 3 (Java 21 + Maven) backend for the MathVerse platform.

## Package Organization (`com.mathverse`)

- `auth` — Authentication workflows and session/token handling
- `security` — Spring Security configuration, filters, and access control
- `team` — Teams and team import
- `competition` — Competition lifecycle and configuration
- `round` — Competition rounds
- `question` — Questions and problem assets
- `submission` — Answer submissions
- `scoring` — Scoring engine and evaluation
- `leaderboard` — Standings and rankings
- `qualification` — Round qualification rules and progression
- `superover` — Tie-breaker / Super Over workflows
- `admin` — Administrative operations
- `audit` — Audit logging and event trails
- `common` — Shared utilities, base types, and exception handling
- `config` — Spring application configuration

## Resources & Tests

- `src/main/resources/db/migration/` — Flyway SQL migrations (to be added during database implementation)
- `src/test/java/com/mathverse/unit/` — Unit tests (JUnit 5 + Mockito)
- `src/test/java/com/mathverse/integration/` — Integration tests (Spring Boot Test)
