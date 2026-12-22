# Block & Sole

**THE CULTURE. THE COMFORT. THE SOLE.**

A full-stack sneaker and footwear store for Canada: Java 21, Spring Boot 4.2, React 19, TypeScript, PostgreSQL, Redis and Docker. A modular monolith with a single-page storefront, built phase by phase from [the specification](BLOCK_AND_SOLE_PROMPT.md).

Current status: **all 17 phases are built. Not open yet:** the [launch checklist](docs/launch-checklist.md) lists what must be fixed, tested and reviewed first. History in [docs/PROGRESS.md](docs/PROGRESS.md).

## Quick start

Needs Java 21, Node 26 and Docker Desktop. Full details in [docs/setup.md](docs/setup.md).

```bash
cp .env.example .env
docker compose up -d
cd backend  && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev     # http://localhost:8080
cd frontend && npm install && npm run dev                                # http://localhost:5173
```

Or run everything in containers: `docker compose --profile app up -d --build`, then open http://localhost:8088. To try the production setup with an empty shop, see "Rehearse production" in [docs/setup.md](docs/setup.md).

## Tests

```bash
cd backend  && ./mvnw verify            # integration tests on real PostgreSQL + Redis (Testcontainers)
cd frontend && npm run typecheck && npm run lint && npm test && npm run build
cd frontend && npm run e2e              # Playwright screenshots + axe checks against the running stack
```

## Documentation

| | |
|---|---|
| [AGENTS.md](AGENTS.md) | Stack, commands, conventions, key rules |
| [docs/deployment.md](docs/deployment.md) | From an empty server to a running shop: updates, backups, restoring, problems |
| [docs/launch-checklist.md](docs/launch-checklist.md) | What is left before opening, and who does it |
| [docs/testing.md](docs/testing.md) | Every test still to do, and the ones that repeat |
| [docs/architecture.md](docs/architecture.md) | How the system is put together |
| [docs/api.md](docs/api.md) | API conventions, error codes, endpoints |
| [docs/database.md](docs/database.md) | Schema rules and ER diagram |
| [docs/design-system.md](docs/design-system.md) | Colours, type, components, logo |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Choices made and why |
| [docs/PROGRESS.md](docs/PROGRESS.md) | Phase checklist |

## Before launch

The full list is in [docs/launch-checklist.md](docs/launch-checklist.md). The three that are easiest to forget:

- **Tax:** an accountant must verify every sales-tax rate and exemption (including the BC PST exemption for children's footwear) before the store takes real orders.
- **Legal:** privacy, terms, returns and draw rules are drafts until reviewed by a lawyer.
- **Spring Boot:** 4.2 has free support until 2027-12-31; plan the next upgrade before then ([D131](docs/DECISIONS.md)).

## Brand note

Block & Sole is an original brand. Its shopping features are modelled on how large Canadian sneaker retailers work, but it uses no other company's name, logo, styling, photos, wording or code. The reference images in `docs/references/` are for design study only and are not committed.
