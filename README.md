# MathVerse

Web-based mathematics competition platform.

> **Status:** Workspace initialization complete. Feature implementation has not started yet and will follow the finalized **PRD v1.6** and **DDD v1.4**.

## Technology Stack

- **Frontend:** React, TypeScript, Vite, Tailwind CSS
- **Backend:** Java 21, Spring Boot 3, Maven, Spring Data JPA / Hibernate, Spring Security, PostgreSQL, Flyway
- **Testing:** JUnit 5, Mockito, Spring Boot Test, Vitest, React Testing Library
- **Deployment Targets:** Vercel (Frontend), Render (Backend), PostgreSQL (Database — provider TBD)

## Workspace Structure

```text
MathVerse/
├── frontend/      # React + TypeScript + Vite + Tailwind CSS application
├── backend/       # Java 21 + Spring Boot 3 + Maven application
├── docs/          # PRD, DDD, API specs, UI/UX, QA, deployment & event runbooks
├── testing/       # Test plans, API test collections, load tests, and test data
├── deployment/    # Local Docker setup, Vercel/Render/DB docs, and env templates
└── scripts/       # Development, database, and CI helper scripts
```

## Authoritative Reference Documents

Place the finalized documents in the following directories before beginning implementation:

- **PRD v1.6:** `docs/prd/`
- **DDD v1.4:** `docs/ddd/`

See [docs/README.md](docs/README.md) for the full documentation index.
