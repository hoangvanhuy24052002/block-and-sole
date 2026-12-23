# Prompt for the next session (finish the 17c tests, then the review fixes)

Copy everything below the line into the new session.

---

We are building **Block & Sole**, a Canadian footwear e-commerce store, one phase at a time. Spring Boot 4.2 (Java 21) backend, React 19 + TypeScript + Vite frontend, PostgreSQL, Redis, Mailpit, all local with Docker Compose. The repo is `C:\Users\hoang\projects\block-and-sole` on `main`.

**Before doing anything, read in this order:**
1. `CLAUDE.md` (project rules)
2. `BLOCK_AND_SOLE_PROMPT.md`, all of it (the full spec; Phase 17 is section 21 item 17; "a phase is done when" and "the project is done when" are at the end of section 21)
3. `AGENTS.md` (commands and conventions; 16b added the rules for security headers, page tags and `early.js`)
4. `docs/PROGRESS.md` (what is done and the "Carried forward" list: several items are marked for Phase 17), `docs/DECISIONS.md` (D1–D141; D123 is how page tags are filled, D124 the security pass, D125 the speed work and what is left, D126–D141 the Phase 17 choices), `docs/launch-checklist.md` (what is left), `docs/deployment.md`, `docs/PHASE_17.md` (the approved design and split), `docs/api.md`, `docs/database.md`, `docs/setup.md`
5. Before any frontend work, open the matching picture in `docs/references/` (`storefront.png`, `campaign.png`, `product.png`, `admin.png`). Match composition and mood only; never copy their logos, photos or text, and never use Foot Locker branding.

**Where we are (2026-12-22):** Phases 1–16, 17a (`2595b4a`) and 17b (`04a11ff`) are committed and pushed. 17c (backups, restore, deployment guide, launch checklist) is built; it is committed only if I said so. Its tests are not finished: docs/testing.md, part 2. Check `git status` and `git log` first. Never commit `docs/PHASE_14.md`. `docs/CODE_REVIEW.md` is a review of the whole project: its fixes start only after 17c is committed, C1 to C3 first.
- Last full checks (17c), all passing: backend `./mvnw verify` 341 tests; frontend typecheck, lint, 185 unit tests and build; Playwright 49 tests, all 108 phone screenshots exactly 360 px wide.
- Next migration is **V29** (V1–V28 exist); next decision number is **D147** (D1–D146 exist).
- Stack versions: Spring Boot 4.2.1 / Java 21, Jackson 3, springdoc 3.3.0; React 19, TypeScript, Vite (rolldown); PostgreSQL 17, Redis 8, Mailpit (Docker Compose `compose.yaml`).

**What each phase built (details in PROGRESS):**
1 project setup, design system, logo · 2 catalogue, product lists, search, product page · 3 accounts, staff two-step sign-in, permissions, wishlist · 4 locations, stock, reservations, bag · 5 pricing, tax, coupons, shipping, Stripe (test), webhooks, orders · 6 order history, tracking, invoices, reviews · 7 admin: products, categories, brands, images, CSV, audit log · 8 inventory, transfers, suppliers, purchase orders · 9 fulfilment, pickup, refunds, customers, staff · 10 promotions, gift cards, homepage content, settings, dashboard · 11 returns and exchanges · 12 rewards · 13 releases, reminders, limits, draws · 14 store locator, support tickets, notifications · 15 email campaigns, marketing consent, reports · 16a French at `/fr`, download my data, delete account · 16b security, speed, SEO, full end-to-end run.

**Phase 16b in short (V24, D119–D125):** security headers (CSP allow-list with Stripe, HSTS and others) from `frontend/security-headers.ts`, in nginx (`nginx-security-headers.conf`, generated to match) and on every API answer; log masking (`LogSafe`); `RedisBreaker` (a Redis outage skips Redis for 30 s); nginx fills each page's head from `/api/v1/seo/head` through SSI (titles, canonical, hreflang, Product structured data, `noindex`; plain title if the API is slow), `/sitemap.xml`, `/robots.txt`, old-slug redirects (V24 `slug_redirect`, kept by triggers); nginx gzip; main bundle 587 → 211 kB; `public/early.js` starts the page's main request before the app loads; no layout shift.

**Speed on a throttled phone (17b, median of 3, same computer; target LCP < 2.5 s, INP < 200 ms, CLS < 0.1):**

| Page | LCP 16b way | LCP production | INP production | CLS production |
|---|---|---|---|---|
| Home | 3.6 s | 3.2 s | 200 ms | 0.01 |
| Product list | 3.6 s | 3.4 s | 184 ms | 0 |
| Product | 3.7 s | 2.9 s | 136 ms | 0 |
| Bag | 1.9 s | 1.3 s | 24 ms | 0 |
| Checkout | 2.3 s | 1.8 s | 32 ms | 0 |

First visits to home, lists and products still miss LCP. Compare runs only when made on the same computer, plugged in, one after the other: on battery every page looked up to 2 s slower.

**What 17b built (D132–D137):** `compose.prod.yaml` (Caddy, nginx, API, PostgreSQL, Redis; settings from `.env` on the server, list in `deploy/env.example`), `deploy/Caddyfile`, `deploy/update.sh` (switches to another version), `deploy/compose.rehearsal.yaml`, `.github/workflows/release.yml` (a tag `v1.0.0` builds both private images; never run yet), `ProductionGuard` and `DemoAccountGuard` (refuse unsafe settings), the first-administrator command (`ShopSetupRunner`), encrypted email, Brotli, uploads over 1 MB through nginx. How to run the real setup here with an empty shop: `docs/setup.md`, "Rehearse production"; `npm run rehearsal` walks through the first day.

**What 17c built (D138–D141):** `deploy/backup.sh` (hourly encrypted copy of database and uploads to S3), `deploy/restore.sh` (holds waiting emails, refunds and campaigns until `resume`), `deploy/update.sh` (backup first), systemd timers, V25 (privacy sentence), `docs/deployment.md`, `docs/launch-checklist.md`. Restores were run for real on the rehearsal shop and matched.

**Next, in this order (ask me before starting each):**
1. Finish the tests in `docs/testing.md`, part 2 (B1 to B20).
2. The review fixes in section 1: C1 to C3 are fixed (D142, 2026-12-22); I2 to I9 and I16 too (D143, V26); I1 and I10 to I15 too (D144, V27); I17 to I21 too (D145, V28). "Quick protection" (I41, I42, I43, I50) is done as well (D146). The code fixes needed before opening are finished; the tests in docs/launch-checklist.md, section 2, are not.

**Things only I (the owner) can do, for the launch checklist:**
- Put Stripe **test** keys in `.env` and try a card payment and a gift card purchase by hand; later, live keys on the server.
- Legal review of the policy pages (shipping, returns, privacy, terms, draw rules) in both languages, then tick "reviewed" in Settings.
- French review by a French speaker (list in PROGRESS under "French for a French speaker to check").
- Product images into `seed-images/products/` (the dev catalogue has no ACTIVE products until then), plus hero and running campaign photos (the first picks showed other brands' marks, D16).
- Real store details: tax number, addresses, support email, domain.

Ask me before building about anything D126–D141 leave open, with options and a recommended one.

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
- Backup drills (17c): `docs/setup.md`, "Backup and restore on the rehearsal shop". `docker compose down -v` also deletes the stand-in S3 with the copies: to test a restore from nothing, remove the other volumes one by one. `support.spec.ts` needs demo data, so it cannot run on the rehearsal shop.
- Production rehearsal (17b): `docs/setup.md`, "Rehearse production". A shop has only one first day: `npm run rehearsal` needs an empty copy and the set-up command run just before. `COMPOSE_FILE` cannot hold paths with `C:`; use relative paths or `-f`. Node cannot look up `shop.localhost`, so tests call the API from inside the page. Do not run the frontend unit tests beside `./mvnw verify`: they time out.
- nginx in Docker: Docker answers "server failure" for a container that does not exist yet, hence `resolver_timeout 2s`. To see nginx's own errors, change `crit` to `info` in `nginx-main.conf` for the test only.
- Windows machine; there is no Python. Use Node for scripted edits. Use Git Bash or PowerShell.
- Docker Desktop may not be running after a restart: start `C:\Users\hoang\AppData\Local\Programs\DockerDesktop\Docker Desktop.exe`, then `docker compose up -d` (or `docker compose start postgres redis mailpit`) in the repo root. `docker compose` commands must run from the repo root.
- My own dev servers may be running on :8080 (API) and :5173 (site). Never stop them. Run your own on spare ports:
  - backend: `cd backend && SERVER_PORT=8081 APP_PUBLIC_URL=http://localhost:5174 APP_JOBS_CAMPAIGN_INTERVAL=5s ./mvnw -q -o spring-boot:run -Dspring-boot.run.profiles=dev`
  - frontend: `cd frontend && VITE_API_PROXY_TARGET=http://localhost:8081 npx --no-install vite --port 5174 --strictPort`
  - e2e: `cd frontend && BASE_URL=http://localhost:5174 npx --no-install playwright test`
  - Do not run `./mvnw verify` and `spring-boot:run` at the same time (they share `target/`).
  - At the end, stop only the servers you started (by PID: PowerShell `Get-NetTCPConnection -LocalPort 8081,5174 -State Listen`).
- Demo accounts (dev only, password from `DEMO_PASSWORD`, see `application-dev.yml`): `demo.customer@…`, `demo.staff@…` (store staff at Queen Street West, ST-TOR-01), `demo.admin@blockandsole.test`. Dev seeders run on `ApplicationReadyEvent` in `@Order`; an exception there stops the app, and integration tests run with seeding off, so start the dev server once after changing a seeder.
- The dev catalogue currently has **no ACTIVE products** (all draft or archived until I add product images). E2E specs that need a live product use `liveTestProduct()` / `retireTestProduct()` (in `e2e/helpers.ts`).
- E2E helpers (`e2e/helpers.ts`, `e2e/admin-helpers.ts`): Mailpit links, `sql()`, TOTP codes, `resetRateLimits()`, `clearCatalogueCache()`, `createAdmin()` + `signInWithNewTwoStep()` (admins now land on the **Dashboard**). `fulfilment.spec.ts` writes paid test orders with SQL: order numbers must match `^BS-[0-9A-Z]{8}$`. Close toasts ("Dismiss notification") before `shoot()` so screenshots show the page.
- Backend tests: `AuthTestSupport.signUp` / `signUpVerified`; `order/OrderTestSupport` places real paid orders (bag → checkout → fake webhook); `FakePaymentProvider` records refunds and can fail them. Outbox tests: other tests leave pending messages that fill `OutboxSender`'s batch, so push unrelated pending messages into the future before calling `sendDue()`.
- Marketing email (Phase 15): backend `campaign/CampaignTest` shows footer sign-up and confirmation, account topics, both unsubscribe paths, a whole campaign (call `CampaignSender.sendBatch` and `OutboxSender.sendDue` yourself), scheduling, the price-drop digest (`digests(LocalDate)`) and the subscriber admin; it saves and restores the `store.address` setting. `e2e/campaigns.spec.ts` needs the API started with `APP_JOBS_CAMPAIGN_INTERVAL=5s`; it reads the tracked link and the unsubscribe link from the campaign email's text in Mailpit. Marketing consent is only ever changed through `SubscriptionService`.
- Support and stores (Phase 14): backend `support/SupportTest` shows the customer and staff flow, guest tokens, attachment checks and auto-close; `store/StoreTest` the search, stock levels and staff edits; `notification/NotificationTest` the bell API and preferences. `e2e/support.spec.ts` opens a ticket with an image, answers it as an admin (wait for the "Reply sent to the customer" toast before changing ticket settings: the settings form reloads when the ticket version changes), reads the reply email in Mailpit and opens a guest ticket from its emailed link. Support images live under `backend/data/private/support` (never `/media`). Guest orders have no account: anything keyed on `customer_order.user_id` must allow null.
- Draws (Phase 13b): backend `release/DrawTest` shows entry rules, two simultaneous runs, paying for a held pair from the bag, lapsed holds passing down the waitlist and a cancelled checkout giving the hold back; `e2e/draws.spec.ts` schedules a draw through the admin, opens and closes entries with SQL, waits for the "You won the draw" email and checks the bag and the admin trail. Its `clearRelease()` releases `DRAW-` reservations and deletes draw rows. In e2e, compute datetime-local values inside the browser (`page.evaluate`): this machine's zone ("BCDT", −07:00 all year) and Node's time zone data disagree by an hour.
- Releases (Phase 13a): backend `release/ReleaseTest` shows the clock opening, limits by address, a parallel checkout race, Elite windows and reminder emails; `e2e/releases.spec.ts` schedules a release through the admin, sets a reminder, moves `product_release.release_at` with SQL, waits for the "Out now" email in Mailpit and checks the limit. Its `clearRelease()` removes release rows for the test colourway.
- Rewards (Phase 12): backend `rewards/RewardsTest` shows delivery through the admin shipment steps, simultaneous redemptions and the jobs (`birthdays()`, `expire()`); `e2e/rewards.spec.ts` adjusts points through the admin (wait for the customer search URL before clicking a name: earlier runs leave customers with the same name). Staff accounts have no points.
- Returns (Phase 11): `e2e/returns.spec.ts` writes a delivered order with SQL (order history needs a DELIVERED row: the return window counts from it). Backend: `returns/ReturnTest` shows how to deliver an order and run a return end to end.
- Gotchas we hit:
  - Node scripted edits: `String.replace` treats `$$`, `$'` and `` $` `` in the replacement as patterns (it broke SQL and docs once). Use `split(a).join(b)` or index slicing when the new text contains `$`.
  - Flyway: write PL/pgSQL bodies with a named tag (`AS $fn$ … $fn$`).
  - French (16a): storefront keys go in both `en.json` and `fr.json` (`fr.test.ts`); backend text uses `Lang.ofRequest().t(en, fr)`, emails the saved language; public caches are keyed by `Lang` (`SiteControllerTest` reads the key `Lang.EN`). E2E for French lives in `e2e/french.spec.ts`.
  - Clearing the session right after `navigate()` lets the old page's `RequireAuth` send people to sign-in (pages load lazily): see `useForgetAccountOnLeave`.
  - Windows treats file names that differ only in case as the same file.
  - i18n keys are typed: `t(\`orders.status.${x}\`)` needs `x` to be a string union, not `string` (cast to the union type).
  - Lint forbids `api<void>` (use `api<undefined>`), non-null assertions, exporting non-components from component files (react-refresh), and reading refs or calling impure functions during render.
  - Do not use the old import-sorting scratch script: it drops multi-line imports. Keep imports grouped by hand (react, router, i18n, packages, `@/components`, `@/features`, `@/lib`, relative).
  - Toasts are not rendered in route unit tests: read `useToasts.getState()` instead. Zustand stores keep state between unit tests: reset them in `beforeEach`.
  - Spring Boot 4 (17a): `Browser` in tests takes `AbstractMockHttpServletRequestBuilder<?>`; a build with no tests can still leave an old jar in `target/`, so check the build passed before copying it; `./mvnw verify -DforkCount=5` takes about 3 minutes.
  - Jackson leaves out null fields. MockMvc's `csrf()` helper hides the real CSRF cookie.
  - The main JS bundle is ~211 kB (React and the libraries are separate chunks, D125); lazy-load new admin pages and keep admin strings in `src/i18n/admin.en.json` so it does not grow.
  - Audit writes (`AuditService.record`) must run inside a transaction; `entity_id` is at most 60 characters. Store-limited staff scope comes from `StaffScope`.
  - Caches: add the name to `CacheNames` and a `CacheDefinition(name, ttl, type)` bean; caches are transaction-aware (cleared after commit).
  - The backend test database is shared by all test classes: target store-wide data (promotions, settings, homepage sections) at unique products, or put it back after each test.
  - The outbox sender compares `next_attempt_at` with the app clock; in tests set it a minute in the past (the Docker clock can run ahead).
  - react-hook-form field names cannot contain dots (the Settings form maps `.` to `__`).
  - Admin content is plain text (`<` and `>` refused) and rendered as text only (D69).
  - E2E: a second shopper needs `browser.newContext({ baseURL: test.info().project.use.baseURL })`, not `browser.newPage()`. The checkout email box is `getByRole('textbox', { name: 'Email' })` (a label search also finds the pickup radio). `giftcards.spec.ts` reads a gift card code from Mailpit.
  - Scrollable tables need `tabIndex={0} role="region" aria-label=…` (axe `scrollable-region-focusable`). jsdom has no ResizeObserver (the sales chart falls back to one measurement).
  - Gift card codes: never log, return or audit them; tests read them from `outbox_message.body_text` (backend) or Mailpit (e2e).
  - Route unit tests wait up to 4 s for lazy pages (`configure({ asyncUtilTimeout })` in `src/test/setup.ts`).
  - E2E: in the mobile menu, scope links to `getByRole('dialog', { name: 'Menu' })`: the footer has links with the same names.
  - E2E: every page now has a second email field (the footer sign-up "Your email for news and offers"): find the main one with `getByRole('textbox', { name: 'Email', exact: true })`, never `getByLabel('Email')`. Field labels must not start with "Email" unless they are the main email field (unit tests use `/^Email/`).
  - E2E: `sqlRows()` returns query rows; `marketing.spec.ts` shows how to save and restore settings and remove what a test adds.
  - Screenshots: `settle()` waits for finite animations; a phone screenshot taken mid-transition came out wider than 360 (16b).
  - Security headers: change `frontend/security-headers.ts`, then `frontend/nginx-security-headers.conf` to match (`securityHeaders.test.ts` fails until they agree). The dev server sends no CSP; check with `vite preview` or the containers.
  - Speed: `npm run build`, `npx vite preview` (with `VITE_API_PROXY_TARGET` for a spare API port), then `BASE_URL=http://localhost:4173 npm run speed`. Numbers move by a few hundred ms between runs: compare medians.
  - nginx: inside `location = /index.html` the variable `$uri` is `/index.html`; the page address comes from `map $request_uri $page_path`. Test nginx changes in the real image (`docker build` of `frontend`, `nginx -t`).
  - `cn()` only joins classes (no Tailwind merge): to hide a component on phones, put `hidden sm:flex` on a wrapper, not in its `className` (its own `inline-flex` wins). Grids inside grids need `[&>*]:min-w-0` at each level, and a scroll box with `sr-only` text inside needs `relative` (16b).
