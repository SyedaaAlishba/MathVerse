# Backend Deployment - Render

Planning and configuration notes for deploying `backend/` to **Render**.

## Intended Setup (To Be Configured Later)

- **Root Directory:** `backend`
- **Runtime:** Java 21 (Maven if required; no `mvnw` wrapper in this repo)
- **Build Command:** `mvn clean package -DskipTests` (or Docker build)
- **Start Command:** `java -jar target/mathverse-backend-0.0.1-SNAPSHOT.jar`
- **Active Profile:** `SPRING_PROFILES_ACTIVE=prod`
- **Environment Variables:** See `deployment/env/backend.prod.env.example`
  (`DB_DELETION_USERNAME`/`DB_DELETION_PASSWORD` configure a separate pool used
  only by the permanent competition-deletion transaction).

## Health Checks (Actuator)

The backend exposes Spring Boot Actuator health endpoints (GET only, unauthenticated):

- **`/actuator/health`** — overall health status.
- **`/actuator/health/liveness`** — liveness probe (process is alive). Includes only liveness state; it does **not** depend on database connectivity.
- **`/actuator/health/readiness`** — readiness probe. Includes readiness state **and** database connectivity (`db`).

**Render health check path (recommended):** `/actuator/health/readiness`

**Expected behavior:**
- Healthy application with database reachable: `/actuator/health`, `/actuator/health/liveness`, and `/actuator/health/readiness` return `200` with `{"status":"UP"}`.
- Database unavailable after startup: `/actuator/health/readiness` returns `503` with `{"status":"DOWN"}`; `/actuator/health/liveness` remains `200` with `{"status":"UP"}`.
- Health responses hide internal details (no components/details, no credentials, no SQL errors).

Use `/actuator/health/liveness` for liveness checks and `/actuator/health/readiness` for readiness/traffic routing where the platform supports separate probes. If Render is configured with a single health check path, use `/actuator/health/readiness`.

## First Admin creation (one-time bootstrap)

MathVerse does not expose a public Admin registration or recovery API. The first Admin is created only by the startup bootstrap when **no ACTIVE Admin exists**.

1. In Render, temporarily set both environment variables (do not commit real values):
   - `ADMIN_BOOTSTRAP_USERNAME`
   - `ADMIN_BOOTSTRAP_PASSWORD`
2. Deploy/restart the backend. On startup, the backend creates exactly one ACTIVE Admin and records an audit event (no credentials are logged).
3. Sign in with the new Admin account through the normal Admin login flow.
4. **Remove both `ADMIN_BOOTSTRAP_USERNAME` and `ADMIN_BOOTSTRAP_PASSWORD` from Render immediately after successful bootstrap**, then redeploy/restart so the credentials are no longer present in the runtime environment.

Notes:
- Set both values together. In production, partial configuration (only one value set) fails startup with a safe error; local development skips incomplete bootstrap configuration.
- If an ACTIVE Admin already exists, bootstrap is skipped and existing Admin accounts are not modified.
- If production starts with no ACTIVE Admin and no bootstrap credentials configured, startup continues but a warning is logged; Admin login will remain unavailable until a controlled bootstrap is performed.

## Admin recovery (controlled operator action)

If Admin access is lost, recovery must be handled as a controlled operator action. Do not add or use public Admin creation endpoints.

- Preferred: perform a new one-time bootstrap only when there is no ACTIVE Admin. If the existing Admin record is inactive or inaccessible, an authorized operator must resolve the account state through a controlled database-level procedure consistent with security policy (for example, restoring access to the existing Admin record or creating a replacement Admin record with a BCrypt-hashed password). This is outside the application UI/API.
- Never place real credentials in source control, logs, tickets, or chat.
- After any recovery bootstrap, remove `ADMIN_BOOTSTRAP_USERNAME` and `ADMIN_BOOTSTRAP_PASSWORD` and redeploy/restart.
