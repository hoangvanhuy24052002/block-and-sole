# Prompt for the next session (Phase 10)

Copy everything below the line into the new session.

---

We are building **Block & Sole**, a Canadian footwear e-commerce store, one phase at a time. Spring Boot 3.5 (Java 21) backend, React 19 + TypeScript + Vite frontend, PostgreSQL, Redis, Mailpit, all local with Docker Compose. The repo is `C:\Users\hoang\projects\block-and-sole` on `main`.

**Before doing anything, read in this order:**
1. `CLAUDE.md` (project rules)
2. `BLOCK_AND_SOLE_PROMPT.md`, all of it (the full spec; Phase 10 is section 21 item 10, with sections 12 "Promotions and coupons", the admin sections on promotions, content, settings, and analytics)
3. `AGENTS.md` (commands and conventions)
4. `docs/PROGRESS.md` (what is done and the "Carried forward" list), `docs/DECISIONS.md` (D1–D65), `docs/api.md`, `docs/database.md`, `docs/setup.md`
5. Before any frontend work, open the matching picture in `docs/references/`. Phase 10 is mostly admin, so `admin.png` (its dashboard: KPI cards, sales chart, top products, low stock). Homepage content work also uses `storefront.png` and `campaign.png`. Match composition and mood only; never copy their logos, photos or text, and never use Foot Locker branding.

**Where we are:** Phases 1–9 are done, committed and pushed (HEAD `394ad57`). Check `git status` and `git log` first.
- Phase 9 added: admin Orders (work-queue cards, filters), the order page (pick → pack → ship in boxes with tracking → delivered; pickup ready → hand over with identity check; packing slip and invoice PDFs; notes; timeline), staff refunds of any amount up to what is left (outbox task `REFUND`, idempotency key `bs-refund-{id}`, stock unchanged), staff cancel with a reason, customer emails at each step, the Pickup queue (store staff see only their assigned store), Customers (suspend/reinstate with reason, notes), Staff (email invitation valid 7 days at `/accept-invitation`, roles, store, disable/enable, activity). Admin menu groups: Sales, Catalogue, Inventory, People, System; admins land on Orders (D60–D65). Migration V13.
- Test counts now: backend 203, frontend unit 102, Playwright 33.

**Phase 10 to build:** promotions, gift cards, homepage content, settings, dashboard, analytics (spec section 21, item 10). Also carried into Phase 10 (see PROGRESS "Carried forward"):
- The admin **overview dashboard** as in `admin.png` (KPI cards, sales chart, top products, low stock) (D46). Use real data only; show "not available" rather than inventing numbers; define each metric in the docs.
- A **Settings** screen, including the low-stock threshold (`inventory.low-stock-threshold`, today changed in SQL, D54), store details, tax number, delivery prices, return window, social links and policies. Show whether payment and email are configured, but never store or show their secrets.
- A **coupon admin screen** for the existing coupon engine (Phase 5a; demo codes WELCOME10, SAVE20, FREESHIP, PAIRUP, MEMBER15), plus automatic promotions and scheduled campaigns. Keep the pricing order from the spec (automatic promotion, then one coupon … gift card as payment after tax).
- **Gift cards**: secure random codes stored hashed, a ledger of every change, rate-limited balance checks, gift card as payment after tax at checkout, final sale.
- **Homepage content**: sections, banners, FAQ, footer (the `content_section` data already drives the homepage).
- **Analytics and sales reports**: date ranges in the store time zone, CSV export with formula guard.
- This phase is large. As before, propose a split (for example 10a: settings, coupons/promotions admin, homepage content; 10b: gift cards and checkout payment, dashboard, analytics) and ask me before starting. Ask me about decisions that are mine (for example gift card amounts and whether physical cards exist, which dashboard KPIs, chart library: no new libraries without asking, D46).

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
- The dev catalogue currently has **no ACTIVE products** (all draft or archived until I add product images). E2E specs that need a live product use `liveTestProduct()` / `retireTestProduct()` (in `bag.spec.ts`).
- E2E helpers (`e2e/helpers.ts`, `e2e/admin-helpers.ts`): Mailpit links, `sql()`, TOTP codes, `resetRateLimits()`, `clearCatalogueCache()`, `createAdmin()` + `signInWithNewTwoStep()` (admins now land on **Orders**). `fulfilment.spec.ts` writes paid test orders with SQL: order numbers must match `^BS-[0-9A-Z]{8}$`. Close toasts ("Dismiss notification") before `shoot()` so screenshots show the page.
- Backend tests: `AuthTestSupport.signUp` / `signUpVerified`; `order/OrderTestSupport` places real paid orders (bag → checkout → fake webhook); `FakePaymentProvider` records refunds and can fail them. Outbox tests: other tests leave pending messages that fill `OutboxSender`'s batch, so push unrelated pending messages into the future before calling `sendDue()`.
- Gotchas we hit:
  - Windows treats file names that differ only in case as the same file.
  - i18n keys are typed: `t(\`orders.status.${x}\`)` needs `x` to be a string union, not `string` (cast to the union type).
  - Lint forbids `api<void>` (use `api<undefined>`), non-null assertions, exporting non-components from component files (react-refresh), and reading refs or calling impure functions during render.
  - Do not use the old import-sorting scratch script: it drops multi-line imports. Keep imports grouped by hand (react, router, i18n, packages, `@/components`, `@/features`, `@/lib`, relative).
  - Toasts are not rendered in route unit tests: read `useToasts.getState()` instead. Zustand stores keep state between unit tests: reset them in `beforeEach`.
  - Jackson leaves out null fields. MockMvc's `csrf()` helper hides the real CSRF cookie.
  - The main JS bundle is ~530 kB (Vite warns); lazy-load new admin pages and keep admin strings in `src/i18n/admin.en.json` so it does not grow.
  - Audit writes (`AuditService.record`) must run inside a transaction. Store-limited staff scope comes from `StaffScope`.
