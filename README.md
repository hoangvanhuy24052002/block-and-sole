# Block & Sole

**THE CULTURE. THE COMFORT. THE SOLE.**

A complete online shoe shop for Canada, **vibe coded with Claude Code**, and an open record of how that went: the prompts, the steps, the mistakes and the fixes.

![The Block & Sole home page](docs/images/home.png)

| Product page of a limited release | Admin dashboard |
|---|---|
| ![Release page with a countdown](docs/images/release.png) | ![Admin dashboard](docs/images/admin.png) |

*The pictures use sample products; real product photos are still to come.*

## Start here

| Read | To learn |
|---|---|
| **[CLAUDE.md](CLAUDE.md)** | **How we prompt.** The rules the AI follows, and prompts you can copy |
| **[PROJECT.md](PROJECT.md)** | **What we built, step by step**, and what is still open |
| **[EXPERIENCE.md](EXPERIENCE.md)** | **What went wrong**, how we fixed it, and what to ask your AI so it does not happen to you |

## Use it for your own project

1. Write a specification first. Copy the structure of [ours](BLOCK_AND_SOLE_PROMPT.md).
2. Copy the rules part of [CLAUDE.md](CLAUDE.md) into your project and change what does not fit.
3. Copy the [review agent](.claude/agents/block-sole-reviewer.md) and put your own rules in it.
4. Build one step at a time, and test each one before the next.
5. Before real people use it, go through the questions in [EXPERIENCE.md](EXPERIENCE.md).

## What it can do

Shopping, checkout with Canadian taxes, stock that cannot be sold twice, orders, tracking, returns, gift cards, rewards, limited releases and draws, support, email campaigns with consent, an admin area with roles, and everything for customers in English and French.

**Not open for business.** Real payments, real email and the real server have not been tried, and a lawyer and an accountant still have to check it. See the [launch checklist](docs/launch-checklist.md).

## Run it on your computer

Needs Java 21, Node 26 and Docker. Details are in [docs/setup.md](docs/setup.md).

```bash
cp .env.example .env
docker compose up -d
cd backend  && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev     # http://localhost:8080
cd frontend && npm install && npm run dev                                # http://localhost:5173
```

Tests:

```bash
cd backend  && ./mvnw verify            # on a real PostgreSQL and Redis
cd frontend && npm run typecheck && npm run lint && npm test && npm run build
cd frontend && npm run e2e              # in a real browser, needs the shop running
```

## Technical documents

| | |
|---|---|
| [AGENTS.md](AGENTS.md) | Commands and conventions for people and AI tools |
| [Architecture](docs/architecture.md) · [API](docs/api.md) · [Database](docs/database.md) · [Design system](docs/design-system.md) | How it is put together |
| [Decisions](docs/DECISIONS.md) | 150 choices and the reasons |
| [Testing](docs/testing.md) | Every test, by machine and by hand |
| [Deployment](docs/deployment.md) · [Launch checklist](docs/launch-checklist.md) | Putting it online |

## About the brand

Block & Sole is an original brand. Its features follow how large Canadian sneaker shops work, but it uses no other company's name, logo, photos, wording or code. It is not connected to any of them.

## Licence

[MIT](LICENSE): use, change and share it, and keep the copyright notice. Two things come from others and keep their own licence: the photo in `seed-images/campaign` ([Unsplash License](https://unsplash.com/license), credited in `credits.json`) and the Maven wrapper scripts in `backend` (Apache License 2.0).
