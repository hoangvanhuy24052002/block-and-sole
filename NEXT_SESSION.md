# Prompt for the next session (Phase 12)

Copy everything below the line into the new session.

---

We are building **Block & Sole**, a Canadian footwear e-commerce store, one phase at a time. Spring Boot 3.5 (Java 21) backend, React 19 + TypeScript + Vite frontend, PostgreSQL, Redis, Mailpit, all local with Docker Compose. The repo is `C:\Users\hoang\projects\block-and-sole` on `main`.

**Before doing anything, read in this order:**
1. `CLAUDE.md` (project rules)
2. `BLOCK_AND_SOLE_PROMPT.md`, all of it (the full spec; Phase 12 is section 21 item 12: the rewards program; rules in section 16, calculation order and cart in section 9, account and homepage in section 8, admin Customers and Settings in section 14)
3. `AGENTS.md` (commands and conventions)
4. `docs/PROGRESS.md` (what is done and the "Carried forward" list), `docs/DECISIONS.md` (D1–D78), `docs/api.md`, `docs/database.md`, `docs/setup.md`
5. Before any frontend work, open the matching picture in `docs/references/`: `storefront.png` for the rewards page, account and homepage invitation, `product.png` for bag and checkout lines, `admin.png` for the admin pages. Match composition and mood only; never copy their logos, photos or text, and never use Foot Locker branding. The spec's signature "block grid" is meant for rewards progress.

**Where we are:** Phases 1–11 are done. Phase 11 (returns and exchanges) may not be committed yet: check `git status` and `git log` first, and ask me before committing anything.
- Phase 11 added (migration V16, D74–D78):
  - Returns: customers (account) and guests (Track order) pick units, refund or exchange, reason, mail (own cost) or store (free). Own record and status (REQUESTED, APPROVED, REJECTED, RECEIVED, COMPLETED) with history. Admin Returns (Sales): approve, reject, receive and inspect (sellable restocks with movement RETURNED), refund per item (what was paid with its tax share, `RefundMath`; delivery only when it was our fault). Store staff receive drop-offs at their store (`returns.receive`).
  - Exchanges: same colourway, another size; approval places a free replacement order, sold from stock and held until the pair arrives.
  - Staff can cancel single units before packing (`/admin/orders/{n}/cancel-items`).
  - Dashboard work row shows returns in progress; new "Returns and exchanges" report.
- Refunds go through `OrderService.issueRefund` (staff refunds, single-item cancels, returns) and `OrderService.cancel` (whole paid orders); both split card first, then gift card. Section 16 says to "reverse points proportionally on refund": hook into both.
- Test counts now: backend 247, frontend unit 132, Playwright 36. Playwright runs one spec at a time (`workers: 1`).
- Next migration is **V17**; next decision number is **D79**.

**Phase 12 to build: Block & Sole Rewards** (spec section 16).

What the spec already fixes:
- Levels by spend in a rolling 12 months: Starter $0 (10 points per $1; birthday reward, member offers), Street Member $250 (12; free standard shipping), Gold Sole $600 (14; early sale access), Elite Collector $1,200 (16; early release access, free express shipping). All values configurable (Settings, D70).
- 1,000 points = $5. Points are earned on merchandise after discounts, before tax and shipping, rounded down. Posted on delivery or pickup; reversed proportionally on refund.
- Bonuses for sign-up, birthday and reviews; review points never depend on the rating, and the review shows that points were given.
- Append-only points ledger; prevent double-spending under simultaneous requests (row lock, as the gift card ledger does, D71).
- Redemption is step 3 of the calculation order (after promotion and coupon, before shipping and tax), so it lowers the taxable amount, unlike gift cards.
- Permission `rewards.use` already exists (V4, customers only). Customer admin should show rewards (spec section 14, Customers).

What touches existing code:
- `PriceCalculator` / checkout quote and start (redemption line), bag and checkout UI, order totals, invoices and the admin order page.
- Order status changes (DELIVERED/COLLECTED post points), `OrderService.issueRefund` and cancellations (reverse), returns (D75).
- Delivery prices (free standard or express shipping by level), "early sale access" and "early release access" (releases are Phase 13: decide what "early sale access" means now).
- Homepage "rewards invitation" section (spec section 8), account page, admin Customers and Settings.

Ask me these before building (options and a recommended one for each):
1. Points redemption steps: any multiple of 1,000 points ($5), or fixed blocks ($5/$10/$20)? A cap per order (for example 50% of merchandise)?
2. Do points expire (for example after 12 months without activity), and does the level drop when the rolling 12-month spend falls?
3. Bonus amounts: sign-up, birthday (and when: on the birthday, the month, needs a date of birth on file), review (per review, only for verified buyers, limit per month)?
4. Are guests' orders counted if they sign up later with the same email?
5. What do "member offers" and "early sale access" mean before Phase 13 (for example member-only promotions already exist: D67)?
6. Can staff adjust points by hand (with a reason, audited), and who (`customer.manage`)?
7. Split into 12a (earning, levels, ledger, account) and 12b (redemption, perks, admin), or one phase?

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
- Returns (Phase 11): `e2e/returns.spec.ts` writes a delivered order with SQL (order history needs a DELIVERED row: the return window counts from it). Backend: `returns/ReturnTest` shows how to deliver an order and run a return end to end.
- Gotchas we hit:
  - Windows treats file names that differ only in case as the same file.
  - i18n keys are typed: `t(\`orders.status.${x}\`)` needs `x` to be a string union, not `string` (cast to the union type).
  - Lint forbids `api<void>` (use `api<undefined>`), non-null assertions, exporting non-components from component files (react-refresh), and reading refs or calling impure functions during render.
  - Do not use the old import-sorting scratch script: it drops multi-line imports. Keep imports grouped by hand (react, router, i18n, packages, `@/components`, `@/features`, `@/lib`, relative).
  - Toasts are not rendered in route unit tests: read `useToasts.getState()` instead. Zustand stores keep state between unit tests: reset them in `beforeEach`.
  - Jackson leaves out null fields. MockMvc's `csrf()` helper hides the real CSRF cookie.
  - The main JS bundle is ~530 kB (Vite warns); lazy-load new admin pages and keep admin strings in `src/i18n/admin.en.json` so it does not grow.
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
