# MathVerse Testing Resources

Project-level testing resources, test plans, API test collections, and concurrency/load testing assets.

## Automated Test Locations (Codebases)

Automated unit and integration tests live in their conventional codebase locations to avoid duplication:
- **Backend Unit Tests:** `backend/src/test/java/com/mathverse/unit/` (JUnit 5, Mockito)
- **Backend Integration Tests:** `backend/src/test/java/com/mathverse/integration/` (Spring Boot Test)
- **Frontend Tests:** `frontend/tests/` (Vitest, React Testing Library)

## Project-Level Testing Directories (`testing/`)

| Directory | Purpose |
| :--- | :--- |
| `plans/` | Test plans, test matrices, and QA sign-off checklists |
| `api/` | API test suites and HTTP/REST client collections |
| `load/` | Load, stress, and concurrency testing scripts and scenarios |
| `data/` | Shared test fixtures and sample datasets (e.g., team import test CSVs) |
