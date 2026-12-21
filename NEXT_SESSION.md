# Prompt for the next session (Phase 16b)

Copy everything below the line into the new session.

---

We are building **Block & Sole**, a Canadian footwear e-commerce store, one phase at a time. Spring Boot 3.5 (Java 21) backend, React 19 + TypeScript + Vite frontend, PostgreSQL, Redis, Mailpit, all local with Docker Compose. The repo is `C:\Users\hoang\projects\block-and-sole` on `main`.

**Before doing anything, read in this order:**
1. `CLAUDE.md` (project rules)
2. `BLOCK_AND_SOLE_PROMPT.md`, all of it (the full spec; Phase 16 is section 21 item 16; 16b covers security, performance, SEO and the full end-to-end run: see section 20)
3. `AGENTS.md` (commands and conventions)
4. `docs/PROGRESS.md` (what is done and the "Carried forward" list: many items are marked for Phase 16), `docs/DECISIONS.md` (D1–D118; D115 is the SEO plan, D116 keeps BCrypt), `docs/api.md`, `docs/database.md`, `docs/setup.md`
5. Before any frontend work, open the matching picture in `docs/references/` (`storefront.png`, `campaign.png`, `product.png`, `admin.png`). Match composition and mood only; never copy their logos, photos or text, and never use Foot Locker branding.

**Where we are:** Phases 1–15 and 16a are done (committed only if I said so: check `git status` and `git log` first).
- Phase 16a (V22, V23, D109–D118): Canadian French for everything customers see at `/fr/…` (router base `/fr`, `fr.json`, `Accept-Language` on every request, per-language caches, French money and dates), the switch in the header and footer saved on the account; every customer email in the person's language; optional French fields in the admin with English fallback marked `lang="en"`; Account → Privacy with "Download my data" (JSON, password, 3 an hour) and "Delete my account" (password and DELETE, blocked while an order or return is in progress, staff refused, personal data removed, orders kept anonymised, consent history hashed).
- Test counts now: backend 301, frontend unit 179, Playwright 50. Playwright runs one spec at a time (`workers: 1`).
- Next migration is **V24**; next decision number is **D119**.
- PROGRESS has a list of French text for a French speaker to check; that review is mine, not part of 16b.

**Phase 16b to build: security, performance, SEO, full end-to-end run** (spec section 20; D115).
- Security pass: response headers (CSP, HSTS for production, frame and content-type options), rate limits on every sign-in, reset, export, tracking and public form endpoint, dependency check (ask me before any download, including a scanner), secrets and logging review (no emails, addresses, tokens or codes in logs), session and CSRF settings, file upload checks.
- Performance: the main storefront bundle (~587 kB, Vite warns above 500 kB): split it; a short-circuit for repeated Redis failures (today up to ~4 s per cached call); slow queries on product lists and search.
- SEO (D115): the server returns the page shell with title, description, canonical, hreflang (en-CA and fr-CA) and product structured data for product, list, brand and content addresses; `sitemap.xml` (both languages), `robots.txt`; redirects from old brand and category slugs (D48). Products already have French SEO fields (`seo_title_fr`, `seo_description_fr`).
- Full end-to-end run of every spec with screenshots, including the phone screenshot width quirk (pages 10–30 px wider than 360 in some full-page shots) and the occasional bag.spec "Buy now" timeout.

Ask me before building (options and a recommended one), for example: which security headers and what CSP (strict with nonces or a simpler allow-list); which dependency check (OWASP dependency-check needs a large download; `npm audit` uses the registry); how far to split the bundle; how the server fills in page tags (Spring serving `index.html` with tags, or a small template); what counts as done for performance.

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
  - Jackson leaves out null fields. MockMvc's `csrf()` helper hides the real CSRF cookie.
  - The main JS bundle is ~582 kB (Vite warns); lazy-load new admin pages and keep admin strings in `src/i18n/admin.en.json` so it does not grow.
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
