# Online chat server

Spring Boot 3 + PostgreSQL 16 server and a React SPA, served through nginx.

## Run

```
docker compose up
```

That is the only step. Then open:

- App: http://localhost:8080
- Mailpit inbox (password-reset emails): http://localhost:8025

Demo credentials arrive with the seed data in a later milestone.

## Configuration

All settings are environment variables with the defaults below (see `.env.example`; copy it to `.env` to override).

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://postgres:5432/chat` | JDBC URL of the database |
| `DB_USER` | `chat` | Database user |
| `DB_PASSWORD` | `chat` | Database password |
| `SMTP_HOST` | `mailpit` | SMTP host for outgoing mail |
| `SMTP_PORT` | `1025` | SMTP port |
| `APP_BASE_URL` | `http://localhost:${WEB_PORT}` | Public origin of the app; used in email links and as the only allowed WebSocket Origin |
| `CLEANUP_CRON` | `0 0 3 * * *` | Cron for the expired-session/token cleanup job |
| `WEB_PORT` | `8080` | Host port for the web (nginx) service |
| `MAILPIT_PORT` | `8025` | Host port for the Mailpit inbox |
| `APP_PROFILE` | `local` | Spring profile of the app container; `local` enables Flyway `outOfOrder` for development (see `CLAUDE.md`). Set it empty for any other deployment |
| `COMPOSE_PROJECT_NAME` | the folder name | Compose project name; namespaces containers, the network and the `pgdata` volume |

`APP_BASE_URL` follows `WEB_PORT` unless you set it, so changing the port keeps the WebSocket Origin check working.

## Parallel stacks

To run several checkouts (e.g. one git worktree per feature branch) side by side, give each its own project name and host ports. The project name keeps containers, network and database volume separate; the ports keep the published services apart. Postgres publishes no host port, so it never conflicts.

```
COMPOSE_PROJECT_NAME=chat-messages  WEB_PORT=8081 MAILPIT_PORT=8026 docker compose up -d --build
COMPOSE_PROJECT_NAME=chat-contacts  WEB_PORT=8082 MAILPIT_PORT=8027 docker compose up -d --build
COMPOSE_PROJECT_NAME=chat-roomadmin WEB_PORT=8083 MAILPIT_PORT=8028 docker compose up -d --build
```

Or put the three variables in each checkout's `.env`. Use the same `COMPOSE_PROJECT_NAME` for `docker compose down` (add `-v` to drop that stack's database).

## Tests

```
cd server && ./gradlew test
cd web && npx vitest run
cd e2e && npm install && npx playwright install chromium && npm test
```

Server integration tests use Testcontainers and need a running Docker engine. The e2e suite runs against an already running stack at `E2E_BASE_URL` (default `http://localhost:8080`), e.g. `E2E_BASE_URL=http://localhost:8081 npm test` for the stack above.
