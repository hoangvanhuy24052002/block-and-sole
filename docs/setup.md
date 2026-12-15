# Setup

## Requirements
- Java 21 (Temurin recommended). Maven is **not** needed: use `./mvnw`.
- Node 26 LTS (`frontend/.nvmrc`) with npm.
- Docker Desktop (Compose v2). Backend tests use Testcontainers and need Docker running.

## First run

```bash
git clone <repo> block-and-sole && cd block-and-sole
cp .env.example .env
docker compose up -d                 # PostgreSQL :5432, Redis :6379, Mailpit :1025 / :8025

# terminal 1: API on http://localhost:8080
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev

# terminal 2: storefront on http://localhost:5173
cd frontend
npm install
npm run dev
```

Windows PowerShell: use `.\mvnw.cmd` instead of `./mvnw`.

Open http://localhost:5173. In development also:
- http://localhost:5173/design-system: living design system
- http://localhost:8080/swagger-ui.html: API docs
- http://localhost:8080/actuator/health: health with details
- http://localhost:8025: Mailpit inbox

## Everything in containers

```bash
docker compose --profile app up -d --build
```
App on http://localhost:8088 (nginx serves the SPA and proxies `/api` to the backend).

## Tests

```bash
cd backend  && ./mvnw verify
cd frontend && npm run typecheck && npm run lint && npm test && npm run build
```

## Ports in use?
Change `DB_PORT`, `REDIS_PORT`, `MAIL_PORT`, `MAILPIT_UI_PORT` or `APP_PORT` in `.env`. If you move PostgreSQL, update `DB_URL` too.

## Reset the database
```bash
docker compose down -v && docker compose up -d
```
Flyway recreates the schema on the next backend start.

## Demo data
None yet. Seed data for development arrives in Phase 2 (catalogue) and Phase 3 (demo logins, local only).
