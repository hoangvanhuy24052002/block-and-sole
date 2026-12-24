# Block & Sole

**THE CULTURE. THE COMFORT. THE SOLE.**

A complete online shoe shop for Canada, **vibe coded with Claude Code**, and an open record of how that went: the prompts, the steps, the mistakes and the fixes.

![The Block & Sole home page](docs/images/home.png)

## What is this?

**A website that sells shoes**, with everything behind it. Customers find a pair, pay, follow the parcel and send it back if it does not fit. Staff run the whole shop from an admin area.

**An example of building with AI.** One person decided what to build and said so in plain language. Claude Code wrote the code, the tests and the documents. All of it is here to read, copy and learn from.

**It is not open for business.** You cannot buy anything yet: the shoes, customers and orders in the pictures are made up. Real payments, real email and the real server have not been tried, and a lawyer and an accountant still have to check it. See the [launch checklist](docs/launch-checklist.md).

## How it works

```mermaid
flowchart LR
    A[Find a pair] --> B[Put it in the bag]
    B --> C[Check out and pay]
    C --> D[Staff pack<br/>and ship it]
    D --> E[Track the parcel]
    E --> F[Keep it<br/>and earn points]
    E --> G[Return or<br/>exchange it]
```

When a customer starts to pay, the pair is held for 15 minutes, so the last pair cannot be sold twice.

## What it can do

| For customers | For staff |
|---|---|
| Search with spelling help, filters, size guide | Dashboard and sales reports |
| Bag, coupons, gift cards, Canadian taxes | Products, photos, prices and promotions |
| Delivery or store pickup, order tracking, invoices | Stock in warehouses and stores, transfers, suppliers |
| Returns and exchanges | Packing, shipping, pickup and refunds |
| Rewards points and levels, wishlist, reviews | Limited releases and random draws |
| Countdown, reminders and draws for limited releases | Support inbox, and email campaigns to people who agreed |
| Store finder, support messages, English and French | Staff roles, two-step sign-in, a record of staff changes |

## See it

**The shop**

| Release calendar | A limited release | Order tracking |
|---|---|---|
| ![Release calendar with a countdown to the next shoe](docs/images/releases.png) | ![Product page with sizes, price and a countdown](docs/images/release.png) | ![Order page showing confirmed, packed and shipped](docs/images/tracking.png) |

**On a phone, in English and French**

![Four phone screens: home page, product page, rewards and the French home page](docs/images/phones.png)

**The admin area**

| Dashboard | One order |
|---|---|
| ![Admin dashboard with sales, orders and stock](docs/images/admin.png) | ![Staff view of an order with items, tax, customer and boxes](docs/images/admin-order.png) |

*These are real screenshots of the shop running on a computer, with test data. The black and yellow squares stand in for product photos, which are still to come.*

## Learn from it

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

## What it is made of

| Part | Made with |
|---|---|
| The pages people see | React 19, TypeScript, Vite, Tailwind CSS |
| The server behind them | Java 21, Spring Boot 4.2 |
| Data | PostgreSQL 17, and Redis 8 for sessions and speed |
| Payments | Stripe (not tried with an account yet) |
| Tests | 458 for the server, 233 for the pages, 51 in a real browser |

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
