# Prompt for the next session (Phase 5)

Copy everything below the line into the new session.

---

We are building **Block & Sole**, a Canadian footwear e-commerce store, one phase at a time. Spring Boot 3.5 (Java 21) backend, React 19 + TypeScript + Vite frontend, PostgreSQL, Redis, Mailpit, all local with Docker Compose. The repo is `C:\Users\hoang\projects\block-and-sole`; `main` is pushed to GitHub and the working tree is clean.

**Before doing anything, read in this order:**
1. `CLAUDE.md` (project rules)
2. `BLOCK_AND_SOLE_PROMPT.md`, all of it (the full spec; Phase 5 is mostly sections 9, 11 and 12)
3. `AGENTS.md` (commands and conventions)
4. `docs/PROGRESS.md` (what is done), `docs/DECISIONS.md` (D1–D35, why things are the way they are), `docs/api.md`, `docs/database.md`, `docs/setup.md`
5. Before any frontend work, open the matching picture in `docs/references/` (storefront, campaign, product, admin). Match composition and mood only; never copy their logos, photos or text, and never use Foot Locker branding.

**Where we are:** Phases 1, 2, 3a, 3b and 4 are done and committed (latest commit "Phase 4: stock, reservations and bag").
- Phase 4 added `StockService` (`reserve`, `release`, `consume`, `expireDue`; 15-minute reservations), the bag (`/api/v1/cart`, guest cookie `BSCART`, merged at sign-in), the bag drawer and the `/bag` page. Nothing calls `reserve` yet: checkout is the first caller.
- The bag page deliberately has **no checkout button** yet. Phase 5 adds checkout and must also add the checkout button, "Buy now" on the product page, and coupons in the bag.
- Test counts now: backend 112, frontend unit 55, Playwright 22.

**Phase 5 to build:** pricing, tax, coupon engine, shipping, Stripe, webhooks, orders and order email (spec section 21, item 5).
- Calculation order, tax table, money rules (`BigDecimal`, `NUMERIC(12,2)`) and the three required tax test cases are in spec section 9. Seed the BC PST children's footwear exemption. The README must say an accountant has to verify the rates.
- Orders with three separate statuses and history; payment through a `PaymentProvider` interface with Stripe hosted fields; paid only by a verified webhook; idempotent checkout (`Idempotency-Key`); outbox for Stripe calls and emails (section 11).
- Coupons with usage limits that hold under concurrent checkouts (section 12).
- This phase is large. As with Phase 3, propose splitting it (for example 5a: pricing, tax, coupons, shipping and checkout; 5b: Stripe, webhooks, order emails), and ask before starting.

**My working rules (always follow them):**
- Build one phase (or part) at a time, test it, then stop and wait for me to say "next".
- Ask me first about decisions that are mine (show options and a recommended one).
- **Ask me before ANY download** (Maven or npm package, browser, tool, including `npx` of something not installed), stating the file name, source and size. Use `npx --no-install`. Phase 5 probably needs the Stripe Java library and Stripe.js: ask first.
- Stripe: test mode only. I will put my own Stripe **test** keys in `.env` myself; never ask me to paste keys into the chat. Never commit secrets; keep `.env.example` up to date. Never log passwords, tokens, card data or full addresses.
- No dead buttons, placeholders or fake payment success. Features for later phases stay hidden.
- Required checks: backend `./mvnw verify`; frontend typecheck, lint, test and build; `npm run e2e` (Playwright with screenshots at 1440 and 360 px and axe accessibility checks).
- Update the docs each phase: PROGRESS, DECISIONS, api, database, setup, and README/AGENTS when needed.
- At the end, report in plain language and **suggest a commit message. Do not commit or push until I say so.**

**Practical notes from earlier sessions:**
- Windows machine; there is no Python. Use Node for scripted edits. Use Git Bash or PowerShell.
- My own dev servers may be running on :8080 (API) and :5173 (site). Never stop them. Run your own on spare ports:
  - backend: `SERVER_PORT=8081 APP_PUBLIC_URL=http://localhost:5174 ./mvnw -q -o spring-boot:run -Dspring-boot.run.profiles=dev`
  - frontend: `VITE_API_PROXY_TARGET=http://localhost:8081 npx --no-install vite --port 5174 --bypass-lock`
  - e2e: `BASE_URL=http://localhost:5174 npx --no-install playwright test`
  - At the end, stop only the servers you started.
- Every real product is still a DRAFT, because product photos are not made yet. E2E helpers `liveTestProduct()` / `retireTestProduct()` in `frontend/e2e/helpers.ts` put a test product ("Bag Test Runner", slug `e2e-bag-runner`) on sale and archive it again; reuse them for checkout tests.
  - It is archived (not on sale) at the end of the last session.
- E2E helpers also cover Mailpit links, `sql()` through `docker compose exec`, TOTP codes, `resetRateLimits()` and `clearCatalogueCache()`. Tests that change data need Docker Compose running.
- Gotchas we hit:
  - Windows treats file names that differ only in case as the same file (do not have `bagDrawer.ts` next to `BagDrawer.tsx`).
  - Toasts are not rendered in route unit tests: read `useToasts.getState()` instead.
  - Zustand stores keep state between unit tests: reset them in `beforeEach`.
  - Jackson leaves out null fields.
  - MockMvc's `csrf()` helper hides the real CSRF cookie.
  - The accessibility check waits up to 2 seconds for animations to finish.
