# Prompt for the next session (Phase 7)

Copy everything below the line into the new session.

---

We are building **Block & Sole**, a Canadian footwear e-commerce store, one phase at a time. Spring Boot 3.5 (Java 21) backend, React 19 + TypeScript + Vite frontend, PostgreSQL, Redis, Mailpit, all local with Docker Compose. The repo is `C:\Users\hoang\projects\block-and-sole` on `main`.

**Before doing anything, read in this order:**
1. `CLAUDE.md` (project rules)
2. `BLOCK_AND_SOLE_PROMPT.md`, all of it (the full spec; Phase 7 is the admin: section 21 item 7 and the admin sections)
3. `AGENTS.md` (commands and conventions)
4. `docs/PROGRESS.md` (what is done and the "Carried forward" list), `docs/DECISIONS.md` (D1–D44), `docs/api.md`, `docs/database.md`, `docs/setup.md`
5. Before any frontend work, open the matching picture in `docs/references/`. Phase 7 is the admin, so `admin.png`. Match composition and mood only; never copy their logos, photos or text, and never use Foot Locker branding.

**Where we are:** Phases 1–6 are done (Priority 1, the storefront, is complete). Check `git status` and `git log` first: Phase 6 may or may not be committed yet, depending on whether I said so.
- Phase 6 added: account Orders and order page (progress, shipments with tracking links, history, invoice PDF via PDFBox, cancel until packed with full refund), guest tracking at `/track-order`, reviews on the product page (summary, filters, verified purchase computed on read, votes, reports, photos), "My reviews", the review moderation **API** (`/api/v1/admin/reviews`, permission `review.moderate`), sorts "Best sellers" / "Top rated", and dev demo orders BS-DEMO0001–0003 plus demo reviews.
- Test counts now: backend 161, frontend unit 71, Playwright 27.

**Phase 7 to build:** admin shell, products, categories, brands, the add-a-shoe flow, image manager, CSV import/export, audit log (spec section 21, item 7). Also carried into Phase 7:
- The **review moderation screen** on top of the existing API (queue filtered reported / hidden / all, hide with a reason, restore, dismiss reports).
- Product images: every real product is still a DRAFT until the owner supplies photos; the admin image manager must use the existing `ImageInspector` / `StorageService` rules (D44 uses them for review photos too).
- Staff shipment entry is Phase 9, not 7.
- This phase is large. As before, propose a split (for example 7a: admin shell, permissions, audit log, brands/categories; 7b: products, add-a-shoe, images, CSV, review moderation) and ask before starting.

**My working rules (always follow them):**
- Build one phase (or part) at a time, test it, then stop and wait for me to say "next".
- Ask me first about decisions that are mine (show options and a recommended one).
- **Ask me before ANY download** (Maven or npm package, browser, tool, including `npx` of something not installed), stating the file name, source and size. Use `npx --no-install`.
- Stripe: test mode only. I will put my own Stripe **test** keys in `.env` myself; never ask me to paste keys into the chat. Never commit secrets; keep `.env.example` up to date. Never log passwords, tokens, card data or full addresses.
- No dead buttons, placeholders or fake payment success. Features for later phases stay hidden.
- Required checks: backend `./mvnw verify`; frontend typecheck, lint, test and build; `npm run e2e` (Playwright with screenshots at 1440 and 360 px and axe accessibility checks).
- Update the docs each phase: PROGRESS, DECISIONS, api, database, setup, and README/AGENTS when needed.
- At the end, report in plain language and **suggest a commit message. Do not commit or push until I say so.**

**Practical notes from earlier sessions:**
- Windows machine; there is no Python. Use Node for scripted edits. Use Git Bash or PowerShell.
- Docker Desktop may not be running after a restart: start `C:\Users\hoang\AppData\Local\Programs\DockerDesktop\Docker Desktop.exe`, then `docker compose up -d` in the repo.
- My own dev servers may be running on :8080 (API) and :5173 (site). Never stop them. Run your own on spare ports:
  - backend: `SERVER_PORT=8081 APP_PUBLIC_URL=http://localhost:5174 ./mvnw -q -o spring-boot:run -Dspring-boot.run.profiles=dev`
  - frontend: `VITE_API_PROXY_TARGET=http://localhost:8081 npx --no-install vite --port 5174 --bypass-lock`
  - e2e: `BASE_URL=http://localhost:5174 npx --no-install playwright test`
  - At the end, stop only the servers you started (by PID).
- Demo accounts (dev only): `demo.customer@blockandsole.test` and `demo.staff@blockandsole.test` (password from `DEMO_PASSWORD`, see `application-dev.yml`). Dev seeders run on `ApplicationReadyEvent` in `@Order` (accounts 20, orders 40); an exception there stops the app, and integration tests run with seeding off, so start the dev server once after changing a seeder.
- E2E: `liveTestProduct()` / `retireTestProduct()` put the "Bag Test Runner" (`e2e-bag-runner`) on sale and archive it again; specs using it live in `bag.spec.ts`. Helpers also cover Mailpit links, `sql()`, TOTP codes, `resetRateLimits()` and `clearCatalogueCache()`.
- Backend tests: `AuthTestSupport.signUp` gives an unverified customer; use `signUpVerified` when `review.write` is needed. `order/OrderTestSupport` places real paid orders (bag → checkout → fake webhook).
- Gotchas we hit:
  - Windows treats file names that differ only in case as the same file.
  - i18n keys are typed: `t(\`orders.status.${x}\`)` needs `x` to be a string union, not `string`.
  - Lint forbids `api<void>` (use `api<undefined>`), non-null assertions, and reading refs or calling impure functions (like `URL.createObjectURL`) during render.
  - Toasts are not rendered in route unit tests: read `useToasts.getState()` instead. Zustand stores keep state between unit tests: reset them in `beforeEach`.
  - Jackson leaves out null fields. MockMvc's `csrf()` helper hides the real CSRF cookie.
  - The main JS bundle is ~520 kB (Vite warns); lazy-load new admin pages so it does not grow.
