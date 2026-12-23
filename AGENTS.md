# AGENTS.md: Block & Sole

Read `BLOCK_AND_SOLE_PROMPT.md` (the full spec) first. Status lives in `PROJECT.md`, lessons in `EXPERIENCE.md`, choices and their reasons in `docs/DECISIONS.md`, notes on tests in `docs/testing.md`.

## Stack

| Layer | Choice (pinned in one place) |
|---|---|
| Backend | Java 21, Spring Boot **4.2.1** (`backend/pom.xml` parent), JSON with Jackson 3 (`tools.jackson`; only the annotations stay in `com.fasterxml.jackson.annotation`), Maven wrapper 3.9.11 |
| API docs | springdoc-openapi 3.3.0 (built against Boot 4.2) |
| Database | PostgreSQL 17, Flyway, `ddl-auto=validate` |
| Cache / sessions | Redis 8: Spring Session + Spring Cache |
| Mail (local) | Mailpit (SMTP :1025, inbox http://localhost:8025) |
| Frontend | React 19, TypeScript 6 (strict), Vite 8, Tailwind CSS 4, React Router 8, TanStack Query 5, Zustand 5, React Hook Form + Zod 4, Lucide, i18next |
| Tests | JUnit 5 + Testcontainers (real PostgreSQL and Redis); Vitest 5 + Testing Library |
| Node | 26 LTS (`frontend/.nvmrc`) |

**React Router 8:** `RouterProvider` is imported from `react-router/dom`; everything else from `react-router`. There is no `react-router-dom`.

## Commands

```bash
docker compose up -d                       # PostgreSQL, Redis, Mailpit
cd backend  && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev   # API on :8080
cd frontend && npm install && npm run dev  # storefront on :5173, proxies /api to :8080

cd backend  && ./mvnw verify               # build + all tests (needs Docker for Testcontainers)
cd frontend && npm run typecheck && npm run lint && npm test && npm run build
cd frontend && npm run brand               # regenerate logo SVGs from src/components/brand/geometry.ts
cd frontend && npm run e2e                 # Playwright screenshots (docs/screenshots, not in Git) + axe; needs the stack running and Mailpit
cd frontend && npm run speed               # LCP/INP/CLS on a throttled phone; against `vite preview` (docs/setup.md)
node seed/build.ts                         # regenerate seed catalogue JSON, image manifest and prompts

docker compose --profile app up -d --build # whole app in containers on http://localhost:8088 (dev profile)
# The production setup on this computer, empty shop, HTTPS: docs/setup.md, "Rehearse production"
```

## Conventions

**Backend**
- Package by feature under `com.blockandsole.<feature>`; cross-cutting code in `shared/`. Each feature owns its controller, service, repository, entity, DTO and mapper.
- Controllers are thin. Services own rules and `@Transactional` boundaries. Features call other features' **services**, never their repositories.
- Entities and repositories are package-private. DTOs are Java records. Never return an entity.
- REST under `/api/v1`. Successful responses return the resource directly. Lists are paginated with a maximum page size.
- Errors: throw `ApiException(ErrorCode, message)`. `GlobalExceptionHandler` returns RFC 9457 Problem Details with `code`, `requestId` and `errors[]`; `ProblemInstanceAdvice` adds `instance`. Add new codes to `ErrorCode`; never rename one.
- The session cookie is defined in `SecurityConfig.sessionCookie`, not in `application.yml` (Spring Boot ignores the settings there outside its own web server, D131).
- Bad JSON throws `JacksonException`, which is unchecked and is not an `IOException`: catch it by name.
- Security is closed by default: a new endpoint is unreachable until `SecurityConfig` (or method security) opens it. Check permissions, not roles.
- Money is `BigDecimal` / `NUMERIC(12,2)`. Time is `Instant` / `TIMESTAMPTZ`, UTC. Inject `java.time.Clock`; never call `Instant.now()` in business logic.
- Every cache name goes in `CacheNames` and gets a `CacheDefinition(name, ttl, type)` bean next to the code that uses it. Caches are transaction-aware (evict after commit) and write immediately (`immediateWrites`, D131): do not build another `RedisCacheWriter` without it. Redis failures fall through to PostgreSQL.
- Migrations: `V<n>__<what>.sql`. Never edit an applied migration. Add tables in the phase that needs them. Constraints (FK, unique, check) live in the schema.
- Do not call Stripe or send email inside a DB transaction. Email: `OutboxService.enqueueEmail` inside the transaction (needs one); `OutboxSender` delivers it.
- The signed-in user: `CurrentUser.id()`. Guard controllers with `@PreAuthorize("hasAuthority('<permission>')")`; permission codes are in `V4__accounts.sql`. Look up owned rows by id **and** user id so another user's id is a 404.
- Rate limits: `RateLimiter` with a named `Limit`; it fails open if Redis is down, so keep a durable check in PostgreSQL where it matters.
- Stock changes only through `StockService` (conditional update plus a `stock_movement` row in one transaction). Never write `inventory` directly outside tests and seeds.
- Staff permissions reach a session only after two-step sign-in (`MfaService`); `AccountPrincipal.mfaVerified` records it. Never grant a staff-role permission any other way.
- Never log email addresses, passwords, tokens or addresses; log user ids.
- Store-limited staff: use `StaffScope` (`assignedStore`, `stockLimit`) to narrow what store staff see; never trust a store id from the request. Staff order steps live in `OrderAdminService` and reuse `OrderService`'s package-private `lock`, `moveOrder`, `movePayment` and `history`. Provider calls after a commit (refunds) go through outbox tasks (`enqueueTask` + an `OutboxTaskHandler`), never inside the request.
- Every admin write calls `AuditService.record(actorId, new Change(...))` inside its own transaction, with before/after snapshots of what was edited (no secrets, addresses or review text). `audit_log` is append-only.
- Admin edits are version-checked: the request carries the `version` it loaded; a mismatch throws `STALE_VERSION`. Deleting something still in use throws `IN_USE`.

- Every sign-in of an account ends through `SessionManager`, which also raises `session_epoch` (D147); never delete sessions only in Redis.
- A new error message customers can see needs its French in `backend/src/main/resources/i18n/errors.fr.txt` (`FrenchMessagesTest` fails without it). Log exceptions through `LogSafe`.

**Frontend**
- `src/app` (router, providers), `components/ui` (design system), `components/brand`, `features/<feature>` (API hooks + feature components), `pages`, `layouts`, `lib`, `i18n`, `styles`.
- Server data goes through TanStack Query and `lib/api.ts` only. Zustand is only for shared UI state (toasts, later the bag drawer).
- Every user-facing string goes in `src/i18n/en.json`. No hardcoded copy in components (except the dev-only `/design-system` page).
- French (Phase 16a): every storefront key in `en.json` also goes in `fr.json` (`src/i18n/fr.test.ts` checks the keys match). Format money and dates with `intlLocale()` from `lib/locale.ts`, never `'en-CA'`. Links stay plain router paths: the router adds `/fr`. Admin-written text that fell back to English carries `lang`; put it on the element (`lang={item.lang}`).
- Backend language: `Lang.ofRequest()` for pages and messages (`l.t(en, fr)`, `l.money`, `l.date`), and `Lang.col("column")` / `fellBack` for French columns in SQL. Emails use the saved language (`app_user.locale`, else the order's, ticket's or subscriber's), never the request of whoever triggered them. Caches of public content are keyed by language. In SQL built with `.formatted()`, write a literal `%` as `%%`.
- Use design tokens (`bg-ink`, `text-steel`, `rounded-control`...). Tailwind's default palette is disabled on purpose.
- Every screen has loading, empty, error and success states. No control that does nothing: a feature's header icon or nav entry ships with the feature.
- Forms: React Hook Form + Zod, then `applyServerErrors` to put API field errors on fields. Pages that need sign-in sit under `RequireAuth`.
- Account e2e specs share `e2e/helpers.ts` (Mailpit links, axe, screenshots, TOTP codes, test-only SQL). Never import one spec from another. Specs that use the shared test product (`e2e-bag-runner`) live in `bag.spec.ts`; `orders.spec.ts` uses the seeded demo orders BS-DEMO000x. `fulfilment.spec.ts` writes its own paid test orders with SQL (numbers are `BS-` plus 8 capitals or digits) and marks their refund tasks sent at the end, so nothing reaches Stripe.
- Admin pages live in `pages/admin` and `features/admin`, lazy-loaded under `/admin` inside `AdminLayout`. Admin strings go in `src/i18n/admin.en.json` (loaded with the admin chunk), not `en.json`. A new page goes in `ADMIN_NAV` (`features/admin/nav.ts`) and its permission in `ADMIN_PAGE_PERMISSIONS` (`access.ts`). `RequirePermission` takes one permission or a list (any of them). Summary tiles use `StatCard` from `features/admin/components.tsx`. `e2e/admin.spec.ts` deletes what it creates (the add-a-shoe journey archives its product, since stocked products cannot be deleted).
- Product changes go through `ProductAdminService`/`ColourwayAdminService`/`ProductImageAdminService`; call `ProductAdminSupport.guardLive` after any edit that could break the publish rules of a live product (`PublishRule.checklist`). Delete stored files only after commit (`deleteFilesAfterCommit`). CSV goes through `shared/csv/Csv` (formula guard on write).
- Staff stock changes (adjustments, transfers, purchase-order receiving) go through `inventory/StockLedger.change`: it locks the row, refuses going below the held units and writes the movement. Lock several sizes in variant-id order. Check `cost.view` with `CurrentUser.has`; never send costs to staff without it. PDFs use `shared/pdf/PdfWriter`.
- Private files (support attachments) never use `StorageService` or `/media`: `support/AttachmentStore` writes under `SUPPORT_FILES_ROOT` and controllers stream them with `no-store` and `nosniff` after an ownership check. The browser loads them with `fetchAttachment` (Blob + object URL), never an `<img src>` to the API.
- In-app notifications: call `InAppNotificationService.notify` inside the same transaction as the service email (it skips guests and switched-off topics). Optional emails check `emailAllowed` first; only RELEASE emails are optional (D100). Notification links are site paths.
- Marketing email (Phase 15) lives in `campaign`: consent only through `SubscriptionService` (`signUp` for footer and guest checkout with double opt-in, `optIn`/`update` for accounts, `leave`/`unsubscribe`), which writes `consent_event` (append-only) on every change. Check `canSend`/`CAN_SEND` again right before queueing anything marketing. Marketing email goes through `OutboxService.enqueueMarketing` (priority 1, `List-Unsubscribe`), never `enqueue`. Campaign HTML comes only from `CampaignContent.render` (escaped plain text, store paths only). Field labels on storefront pages must not start with "Email" except the main email field: the footer sign-up and the opt-in box are worded so `getByLabel`/`/^Email/` lookups stay unique.
- Accessibility: labelled fields, `role="alert"` errors, visible focus, keyboard support, never colour alone.
- Admin date and time fields use the store-time helpers in `features/admin/products/options.ts`. Data that belongs to a signed-in person must be covered by `features/auth/personalData.ts`, which clears it at sign-out.
- `e2e/teardown.ts` cleans up after every browser run. A second run at the same time needs its own database and `REDIS_DB`.

### Security headers, page tags and first load (Phase 16b)
- Site headers live in `frontend/security-headers.ts` only. After changing them, regenerate `frontend/nginx-security-headers.conf` to match (a unit test fails until they agree), and every nginx `location` that sets its own `add_header` must `include` that file.
- New storefront routes: add fixed public pages to `SeoPages.PUBLIC` (title and description in both languages, matching the page's own title) or private ones to `SeoPages.PRIVATE` and `DISALLOW`.
- `frontend/public/early.js` starts the first page's main request before the app loads; its paths must match the app's query paths exactly (`/content/home`, `/products?category=…&page=1`, `/products/{slug}`), or the answer is simply not used.
- Never put anything in `index.html` between the `<!--# block … endblock -->` and its `<!--# include … -->` (the local filler in `seo-head.ts` expects them together).

### Production (Phases 17b, 17c)
- `deploy/backup.sh`, `restore.sh` and `update.sh` share `common.sh` (settings, lock, `job`). Their services in `compose.prod.yaml` sit behind the `backup` profile, so `up` never starts them. Try changes on the rehearsal shop, whose `s3` service stands in for Amazon; in Git Bash set `MSYS_NO_PATHCONV=1` and a relative `COMPOSE_ENV_FILES` first.
- New work that sends something or costs money in the background must stop with `app.jobs.enabled=false`, and anything waiting in the database must be held by `restore.sh` (D139).
- `compose.prod.yaml` + `deploy/` is the real shop, `compose.yaml` is local only. A new setting goes in `application.yml` with a safe default, in `compose.prod.yaml` and in `deploy/env.example` (and `.env.example` if developers need it). If a wrong value would be dangerous, add it to `ProductionGuard` with a test. Messages name the variable, never the value.
- Containers have a read-only file system: write only to `/data/media`, `/data/private` or `/tmp`.
- nginx limits uploads (`client_max_body_size`) as well as Spring: raise both. Never log the part of an address after "?".
- Base images and GitHub Actions are pinned; update version and digest (or commit) together.

### Traps we already fell into
- Migrations: write PL/pgSQL bodies with a named tag (`AS $fn$ … $fn$`).
- Scripts in Node: `String.replace` treats `$$` and `$'` in the new text as patterns. Use `split(a).join(b)`.
- Windows treats file names that differ only in case as the same file. Do not run the frontend unit tests beside `./mvnw verify`: they time out.
- `cn()` only joins classes. To hide a component on phones, put `hidden sm:flex` on a wrapper. Grids inside grids need `[&>*]:min-w-0`.
- React Hook Form field names cannot contain dots. Translation keys are typed: ``t(`orders.status.${x}`)`` needs `x` to be a union type.
- Leaving an account page while clearing the session: use `useForgetAccountOnLeave`, or the old page sends people to sign-in.
- nginx: inside `location = /index.html`, `$uri` is `/index.html`. Take the page address from `$page_path`, and test changes in the real image.
- A long word in a big heading can split on phones, French words first. The browser tests check for it (`brokenWords`).

## Key business rules (summary; the spec wins)

- PostgreSQL is the source of truth for carts, orders, stock and points. Redis never holds the only copy.
- The server calculates all totals; ignore prices from the browser.
- Payments: a webhook event is recorded only after it was fully processed, so every step must be safe to repeat (D142). Only `OrderService.markPaid` confirms an order, called from a verified webhook or a server-side check (`PaymentService`). Provider calls never run in a transaction; cancel/refund are outbox tasks (`OutboxService.enqueueTask`). A new checkout replaces the customer's own unpaid order (`OrderService.replace`), so the bag, totals and release limits must not count that order against them (D143). Tests use `FakePaymentProvider` (test sources only).
- Stock: `available = on_hand - reserved`; reserve only when payment starts (15 min); last pair = exactly one reservation. Several sizes in one transaction: always in variant order (D144).
- Gift cards: codes only through `GiftCardService` (hash + last 4; never log, return or audit a code); balance changes only through its ledger methods (`redeem`, `release`, `refund`, `issue`). Reports and the dashboard live in `analytics` with their definitions in D72.
- Refunds: staff refunds, single-item cancels and returns go through `OrderService.issueRefund`; cancelling a whole paid order records its CANCELLED refund in `OrderService.cancel`. Both split card first, then gift card, and queue a REFUND outbox task. The paid amount per item, with its tax share, comes from `RefundMath`; every refund of items stores its amount per line, and `RefundMath.left` takes earlier refunds off (D143). Money for a replaced gift card goes to the newest card. Returns live in `returns` and only read order tables; their writes go through `OrderService`, `StockService` and `StockLedger` (D75, D76).
- Pricing order (spec section 9): sale price, promotion, one coupon, rewards, delivery, tax (half-up per tax type on the order), gift card. Everything goes through `PricingService`/`PriceCalculator`; coupon uses only through `CouponService.claim`/`release`.
- Rewards: points change only through `RewardsService` (`post` locks the account row; the ledger is append-only and repeats are no-ops by unique keys). Order hooks: `redeem` on place, `release` on unpaid cancel or expiry, `refunded` after any refund, `orderCompleted` on DELIVERED/COLLECTED. Only CUSTOMER accounts take part (D79, D80).
- Releases: one `product_release` per colourway; whether it can be bought is decided only by `ReleaseService` with the injected `Clock` (bag add and change, checkout summary, and `claim` inside order placing, which locks the release rows and writes `release_purchase` for limits by account, email hash and address hash). Never trust the browser clock. Reminders go out through `ReleaseAlertService.sendDue` (outbox, once each). Draws (`DrawService`, D87–D91): entries per account, one locked run with `SecureRandom` per size (never weight or choose entries), 24-hour holds as `DRAW-<entry>` reservations that move into the order on placing (only sizes on that order), waitlist and closing settled by `ReleaseJob`; every step writes `draw_event` (append-only).
- Only a verified webhook marks an order paid. Checkout needs an `Idempotency-Key`.
- Cancelling: whole order only, until packed (`OrderService.cancel`). Paid orders put stock back with `StockService.restockSold` and refund in full through the outbox. Another account's order or review is a 404, never 403.
- Support (D94–D98): tickets live in `support`; every change goes through `Tickets` (`addMessage`, `setStatus`, `event`) so the history (`support_event`, append-only) stays complete. Another customer's ticket, a wrong guest token or an attachment from another ticket is a 404. Guest tokens are only stored as SHA-256 hashes and travel in the URL fragment or request body, never a query string. Staff writes are audited (`support.reply`, `support.note`, `support.update`).
- Marketing consent (D101–D107): never pre-tick a box; guests and footer sign-ups confirm by email; accounts need a verified email; every marketing email carries the sender's name, mailing address and support email (Settings) and an unsubscribe link; staff choose an audience with filters but never see or pick individual recipients. The campaign job (`CampaignJob`) is the only sender (300 a minute).
- Stores (D93): public store data only for `listed` stores; hours are worked out in each store's own `time_zone` by `StoreHours` (holiday hours win). Checkout pickup and pickup tax only use stores with `offers_pickup`.
- Reviews: "verified purchase" is computed on read from a DELIVERED/COLLECTED order; never store it or accept it from the browser. Writing needs `review.write` (confirmed email); tests use `AuthTestSupport.signUpVerified`.
- Reference images in `docs/references/` are for study only and are git-ignored. Never ship or copy them.
- Based on Foot Locker Canada for features only: never use its name, branding, photos, wording or code.

## Workflow

One phase at a time (spec section 21). After each phase: build, run all tests, update `PROJECT.md` and the documents it touches, list changed files, say how to see the result, suggest a commit message, and stop for "next". Do not commit or push until the owner says so.
