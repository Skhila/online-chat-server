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
| `APP_BASE_URL` | `http://localhost:8080` | Public origin of the app; used in email links and as the only allowed WebSocket Origin |
| `CLEANUP_CRON` | `0 0 3 * * *` | Cron for the expired-session/token cleanup job |
| `WEB_PORT` | `8080` | Host port for the web (nginx) service |
| `MAILPIT_PORT` | `8025` | Host port for the Mailpit inbox |

If you change `WEB_PORT`, set `APP_BASE_URL` to match.

## Tests

```
cd server && ./gradlew test
cd web && npx vitest run
```

Server integration tests use Testcontainers and need a running Docker engine.
