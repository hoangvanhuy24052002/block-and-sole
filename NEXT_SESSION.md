# Prompt for the next session (Phase 13)

Copy everything below the line into the new session.

---

We are building **Block & Sole**, a Canadian footwear e-commerce store, one phase at a time. Spring Boot 3.5 (Java 21) backend, React 19 + TypeScript + Vite frontend, PostgreSQL, Redis, Mailpit, all local with Docker Compose. The repo is `C:\Users\hoang\projects\block-and-sole` on `main`.

**Before doing anything, read in this order:**
1. `CLAUDE.md` (project rules)
2. `BLOCK_AND_SOLE_PROMPT.md`, all of it (the full spec; Phase 13 is section 21 item 13: releases, reminders, purchase limits, draws; rules in section 17, homepage countdown in section 8, rate limits and tests in section 20)
3. `AGENTS.md` (commands and conventions)
4. `docs/PROGRESS.md` (what is done and the "Carried forward" list), `docs/DECISIONS.md` (D1–D80), `docs/api.md`, `docs/database.md`, `docs/setup.md`
5. Before any frontend work, open the matching picture in `docs/references/`: `campaign.png` for the release calendar and release pages (the spec builds release pages with this feel), `product.png` for the product page with a countdown, notify me and draw entry, `admin.png` for the admin pages. Match composition and mood only; never copy their logos, photos or text, and never use Foot Locker branding.

**Where we are:** Phases 1–12 are done. Phase 12 (rewards) may not be committed yet: check `git status` and `git log` first, and ask me before committing anything.
- Phase 12 added (migration V17, D79–D80):
  - Block & Sole Rewards: append-only points ledger (`loyalty_transaction`) with a locked balance row; points posted on DELIVERED/COLLECTED, reversed in proportion on refunds (`RewardsService.refunded`), given back on unpaid cancel or expiry. Levels by 12-month spend (Starter, Street Member, Gold Sole, Elite Collector); 1,000 points = $5 in whole steps, up to 50% of the items, before tax; bonuses for sign-up, birthday and reviews; expiry after 12 months without activity; staff adjustments with a reason.
  - Level perks: free standard delivery (Street and up), free express (Elite); promotions and codes with a minimum level (`min_level`) and promotion early access for a level (`early_level`, `early_starts_at`). **Elite's "early release access" was left for this phase** and is shown nowhere yet (D80).
  - Pages: `/rewards`, `/account/rewards` (block grid progress), homepage REWARDS section, bag rewards box, admin customer Rewards panel, Settings → Rewards.
- What already exists for releases: products have `release_at` and status `COMING_SOON` (publishing needs a future release date, D49); `/releases` lists the "coming-soon" collection; the homepage UPCOMING rail; coupons and promotions exclude releases unless `includeReleases` (D37, "nothing is a release until Phase 13"); product pages keep sold-out sizes selectable so notify me can attach later (D20).
- Test counts now: backend 257, frontend unit 137, Playwright 37. Playwright runs one spec at a time (`workers: 1`).
- Next migration is **V18**; next decision number is **D81**.

**Phase 13 to build: releases, reminders, purchase limits, draws** (spec section 17).

What the spec already fixes:
- Release calendar, countdown, release time, colourways, expected price, "Notify me".
- Release status: Upcoming, Available, Sold Out, Delayed, Cancelled.
- The server clock opens sales; the API must reject early purchases (bag, checkout and payment start).
- Purchase limits per customer.
- Draws for high-demand releases: verified members only, one entry per account, choose a size, equal odds for all entries in that size, `SecureRandom`, safe to run twice, winners have 24 hours to pay, then the waitlist. Admins see an audit trail but cannot pick winners. Publish the rules and flag them for legal review. Show no draw or queue in the UI until it works.
- Rate limit on draws; Testcontainers test "draw run twice"; Playwright covers a draw.

What touches existing code:
- Catalogue and product page (countdown, notify me on upcoming products and sold-out sizes), `/releases` page, homepage UPCOMING rail.
- Bag, checkout and `StockService` reservations (early purchase refusal, purchase limits, draw winners' reserved pairs and 24-hour payment window), order expiry.
- Pricing: `includeReleases` on coupons and promotions starts to matter.
- Rewards: Elite Collector's "early release access" (D80).
- Emails through the outbox (reminder, draw entered, won, lost, waitlist offer).
- Admin: release management (Marketing or Catalogue), draw run with audit trail.

Ask me these before building (options and a recommended one for each):
1. Is a release a product with a release date and status (reuse `COMING_SOON`), or its own record linking colourways (several colourways or dates per product)?
2. "Notify me": email only, or also in-app later (Phase 14)? Signed-in only, or guests by email with confirmation? Reminders for release start only, or also for restocks of sold-out sizes?
3. Purchase limits: per release (for example 1 pair per customer), per size, or set per product? Counted by account, email and address together?
4. What does Elite "early release access" mean: buy before the release time (how long), or extra draw entry weight (the spec requires equal odds, so recommended: early buying window)?
5. Draws: entry window and run time set by admins; must entrants have a saved address and card ahead of time, or pay within 24 hours by the normal checkout? Waitlist order: random or by entry time?
6. Can guests buy releases after the release time, or members only?
7. Split into 13a (releases, countdown, notify me, purchase limits, early purchase refusal) and 13b (draws), or one phase?

**My working rules (always follow them):**
- Build one phase (or part) at a time, test it, then stop and wait for me to say "next".
- Ask me first about decisions that are mine (show options and a recommended one).
- **Ask me before ANY download** (Maven or npm package, browser, tool, including `npx` of something not installed), stating the file name, source and size. Use `npx --no-install`.
- Stripe: test mode only. I will put my own Stripe **test** keys in `.env` myself; never ask me to paste keys into the chat. Never commit secrets; keep `.env.example` up to date. Never log passwords, tokens, card data, gift card codes or full addresses.
- No dead buttons, placeholders or fake payment success. Features for later phases stay hidden.
- Required checks: backend `./mvnw verify`; frontend typecheck, lint, test and build; `npm run e2e` (Playwright with screenshots at 1440 and 360 px and axe accessibility checks).
- Update the docs each phase: PROGRESS, DECISIONS, api, database, setup, and README/AGENTS when needed. Update this file (`NEXT_SESSION.md`) at the end of the phase for the session after.
- At the end, report in plain language and **suggest a commit message. Do not commit or push until I say so.**

**Practical notes from earlier sessions:**
- Windows machine; there is no Python. Use Node for scripted edits. Use Git Bash or PowerShell.
- Docker Desktop may not be running after a restart: start `C:\Users\hoang\AppData\Local\Programs\DockerDesktop\Docker Desktop.exe`, then `docker compose up -d` (or `docker compose start postgres redis mailpit`) in the repo root. `docker compose` commands must run from the repo root.
- My own dev servers may be running on :8080 (API) and :5173 (site). Never stop them. Run your own on spare ports:
  - backend: `cd backend && SERVER_PORT=8081 APP_PUBLIC_URL=http://localhost:5174 ./mvnw -q -o spring-boot:run -Dspring-boot.run.profiles=dev`
  - frontend: `cd frontend && VITE_API_PROXY_TARGET=http://localhost:8081 npx --no-install vite --port 5174 --strictPort`
  - e2e: `cd frontend && BASE_URL=http://localhost:5174 npx --no-install playwright test`
  - Do not run `./mvnw verify` and `spring-boot:run` at the same time (they share `target/`).
  - At the end, stop only the servers you started (by PID: PowerShell `Get-NetTCPConnection -LocalPort 8081,5174 -State Listen`).
- Demo accounts (dev only, password from `DEMO_PASSWORD`, see `application-dev.yml`): `demo.customer@…`, `demo.staff@…` (store staff at Queen Street West, ST-TOR-01), `demo.admin@blockandsole.test`. Dev seeders run on `ApplicationReadyEvent` in `@Order`; an exception there stops the app, and integration tests run with seeding off, so start the dev server once after changing a seeder.
- The dev catalogue currently has **no ACTIVE products** (all draft or archived until I add product images). E2E specs that need a live product use `liveTestProduct()` / `retireTestProduct()` (in `e2e/helpers.ts`).
- E2E helpers (`e2e/helpers.ts`, `e2e/admin-helpers.ts`): Mailpit links, `sql()`, TOTP codes, `resetRateLimits()`, `clearCatalogueCache()`, `createAdmin()` + `signInWithNewTwoStep()` (admins now land on the **Dashboard**). `fulfilment.spec.ts` writes paid test orders with SQL: order numbers must match `^BS-[0-9A-Z]{8}$`. Close toasts ("Dismiss notification") before `shoot()` so screenshots show the page.
- Backend tests: `AuthTestSupport.signUp` / `signUpVerified`; `order/OrderTestSupport` places real paid orders (bag → checkout → fake webhook); `FakePaymentProvider` records refunds and can fail them. Outbox tests: other tests leave pending messages that fill `OutboxSender`'s batch, so push unrelated pending messages into the future before calling `sendDue()`.
- Rewards (Phase 12): backend `rewards/RewardsTest` shows delivery through the admin shipment steps, simultaneous redemptions and the jobs (`birthdays()`, `expire()`); `e2e/rewards.spec.ts` adjusts points through the admin. Staff accounts have no points.
- Returns (Phase 11): `e2e/returns.spec.ts` writes a delivered order with SQL (order history needs a DELIVERED row: the return window counts from it). Backend: `returns/ReturnTest` shows how to deliver an order and run a return end to end.
- Gotchas we hit:
  - Windows treats file names that differ only in case as the same file.
  - i18n keys are typed: `t(\`orders.status.${x}\`)` needs `x` to be a string union, not `string` (cast to the union type).
  - Lint forbids `api<void>` (use `api<undefined>`), non-null assertions, exporting non-components from component files (react-refresh), and reading refs or calling impure functions during render.
  - Do not use the old import-sorting scratch script: it drops multi-line imports. Keep imports grouped by hand (react, router, i18n, packages, `@/components`, `@/features`, `@/lib`, relative).
  - Toasts are not rendered in route unit tests: read `useToasts.getState()` instead. Zustand stores keep state between unit tests: reset them in `beforeEach`.
  - Jackson leaves out null fields. MockMvc's `csrf()` helper hides the real CSRF cookie.
  - The main JS bundle is ~551 kB (Vite warns); lazy-load new admin pages and keep admin strings in `src/i18n/admin.en.json` so it does not grow.
  - Audit writes (`AuditService.record`) must run inside a transaction; `entity_id` is at most 60 characters. Store-limited staff scope comes from `StaffScope`.
  - Caches: add the name to `CacheNames` and a `CacheDefinition(name, ttl, type)` bean; caches are transaction-aware (cleared after commit).
  - The backend test database is shared by all test classes: target store-wide data (promotions, settings, homepage sections) at unique products, or put it back after each test.
  - The outbox sender compares `next_attempt_at` with the app clock; in tests set it a minute in the past (the Docker clock can run ahead).
  - react-hook-form field names cannot contain dots (the Settings form maps `.` to `__`).
  - Admin content is plain text (`<` and `>` refused) and rendered as text only (D69).
  - E2E: a second shopper needs `browser.newContext({ baseURL: test.info().project.use.baseURL })`, not `browser.newPage()`. The checkout email box is `getByRole('textbox', { name: 'Email' })` (a label search also finds the pickup radio). `giftcards.spec.ts` reads a gift card code from Mailpit.
  - Scrollable tables need `tabIndex={0} role="region" aria-label=…` (axe `scrollable-region-focusable`). jsdom has no ResizeObserver (the sales chart falls back to one measurement).
  - Gift card codes: never log, return or audit them; tests read them from `outbox_message.body_text` (backend) or Mailpit (e2e).
  - E2E: `sqlRows()` returns query rows; `marketing.spec.ts` shows how to save and restore settings and remove what a test adds.
