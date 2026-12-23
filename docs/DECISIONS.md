# Decisions

Each entry: the choice, why, and what would change it. Newest last.

## D1. Spring Boot 3.5.16 now; Spring Boot 4 decision before launch
Spec requires Boot 3.5.x at its latest patch (3.5.16 on Maven Central, December 2026). Free OSS support for 3.5 ended 2026-06-30. The version is set once (`backend/pom.xml` parent), deprecated APIs are avoided, and springdoc 2.10.2 is the release built against Boot 3.5.16. **Replaced by D131:** upgraded to Boot 4.2.1 in Phase 17a.

## D2. Newer frontend majors than most examples online
`npm install` resolved React 19.3, React Router 8, Vite 8, TypeScript 6, Vitest 5, Zod 4, i18next 27. Code follows these versions' own docs and changelogs (for example, React Router 8 removed `react-router-dom`). Node 26 LTS is required locally and in CI.

## D3. Session cookie plus SPA CSRF cookie, same site
Spring Session in Redis; cookie `BSSESSION` is HttpOnly, SameSite=Lax, Secure except on plain-HTTP localhost (`COOKIE_SECURE=false`). CSRF uses Spring Security's documented SPA pattern: readable `XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`. No tokens in `localStorage`. Anonymous visitors get no session (none is created until needed). CORS is off unless `CORS_ALLOWED_ORIGINS` is set. Frontend and API must be served from one site (Vite proxy locally, nginx in containers).

## D4. Closed-by-default security
Anything not explicitly opened needs authentication under `/api/**` and is denied elsewhere. Consequence: an unknown `/api` path returns 401 to anonymous users and 404 to signed-in ones. This hides route existence from anonymous callers and is intended.

## D5. Mail health indicator off
SMTP outages must not take the API out of the load balancer: email goes through the outbox with retries (Phase 5), and outbox backlog gets its own metric. `management.health.mail.enabled=false`.

## D6. Store settings in PostgreSQL from Phase 1
The spec lists `Setting` among required tables and admin settings come in Phase 10. Phase 1 adds the `setting` table early so the storefront shell (announcement bar, footer contact) reads real data instead of hardcoded strings. Only rows marked `is_public` are exposed. It lives in a `settings` feature package, which the spec's package list does not name.

## D7. No control ships before its feature
The spec forbids dead buttons and placeholder screens. So the Phase 1 header shows only the logo; search, account, wishlist, bag and the mega-menu row arrive with Phases 2–4. The Phase 1 homepage follows the campaign reference's composition (two edge-to-edge panels, vertical type, short title top right) in type and brand colour only, plus a brand section on white, because there is no photography until the Phase 2 image process. The first version was all dark with a large grid graphic and read as a placeholder; it was redesigned on 2026-12-15 to the lighter layout. Admin manages homepage sections from Phase 10.

## D8. Design-system page is dev-only and English-only
`/design-system` is developer documentation (spec: "documented design system"). It is left out of production builds and is not translated. `docs/design-system.md` holds the written rules.

## D9. Logo is drawn on a cell grid
The wordmark and mark are built from squares (the spec's "block grid" signature), with a curb-yellow block in place of "&". This makes the logo font-independent and original. Geometry is defined once (`frontend/src/components/brand/geometry.ts`), and the static SVGs are generated from it (`npm run brand`).

## D10. Native `<dialog>` for dialogs and drawers
`showModal()` gives focus trapping (the rest of the page goes inert), Escape and focus return without a library. Verified in Chromium.

## D11. Playwright starts in Phase 2 (done)
Phase 1 has no page that matches a reference image (storefront list, campaign, product, admin all come later). Visual checks this phase used the in-app browser at 1440px and 360px. Playwright, with saved screenshots and axe checks, is set up in Phase 2.

## D12. Redis failures fall through slowly for now
With Redis down, cached calls still succeed from PostgreSQL but pay the command timeouts (about 4 s per call). Before launch, add a short-circuit that skips the cache for a while after repeated failures.

## D13. Catalogue reads are SQL read models, not JPA entities
Product lists need faceted counts, price windows, availability and ranking in one query. These are written as SQL over `JdbcClient` (`ProductListSql`, views `colourway_listing` and `variant_online_availability`) and returned as records. Hibernate still validates the schema. Admin writes in Phase 7 may add entities where they help.

## D14. Typed Redis caches, declared per cache
Each cache is a `CacheDefinition` bean (name, time to live, value type) and gets its own typed JSON serializer, so cached values never carry class names and a renamed class cannot break deserialisation. Unknown cache names fail at startup. Writes to the catalogue evict all catalogue caches; stock is never cached (`/availability` is `no-store`).

## D15. Invented brands only
All 16 demo brands and 62 products are invented. Product images are AI-generated by the owner from `docs/IMAGE_PROMPTS.md`, with no real logos or recognisable designs, and the product page says "Illustrative image".

## D16. Campaign photos: Unsplash, checked at full size for logos
Homepage photos come from Unsplash under the Unsplash License and are credited on the image (`seed-images/campaign/credits.json`). Shoes in such photos often carry real brand marks. Two of the first three picks (Puma, Asics) showed marks visible only at full size and were removed, so every photo is now checked at full resolution before use. A section without a photo shows the block-grid design.

## D17. Images are validated and normalised on upload
Type is sniffed from the bytes. Uploads over 10 MB or 50 megapixels, under 1000 px on the short side, or not fully decodable are refused. Metadata is stripped without re-encoding. JPEGs with an EXIF rotation flag are refused (rotating them would mean re-encoding; the error tells the uploader to save the image upright). Local storage also writes JPEG copies at 320–1600 px for `srcset`.

## D18. Cloudinary adapter not yet checked against a live account
`CloudinaryStorageService` signs requests as Cloudinary documents (tested against their published example signature) but has not been run against a real account. Local storage is the default. Check it before using Cloudinary in production.

## D19. Popular searches appear after 3 searches
A query shows in "popular searches" only once it has been searched at least 3 times. This stops one person's typo or private search from being shown to everyone.

## D20. Phase 2 storefront leaves out features owned by later phases
No control ships before it works (D7), so these wait for their phases: bag, add to bag and buy now (Phase 4); wishlist (Phase 3); notify me and release reminders (Phase 13); ratings and reviews (Phase 6); store availability (Phase 14); rewards (Phase 12); newsletter (Phase 15); best sellers and "frequently bought together", which need order data (Phase 5 onward). Sold-out sizes stay selectable so notify-me can attach to them later; the page then says the size is sold out online.

## D21. Password rules (owner's choice)
12 to 64 characters with no forced character types. Refused: common passwords and anything built on a common word (`Password2026!`), passwords with very few different characters, and passwords containing the email name. The blocklist is `auth/common-passwords.txt`, written for this project (no download). BCrypt reads at most 72 bytes, so longer UTF-8 input is refused rather than cut.

## D22. Unverified customers can sign in (owner's choice)
A new account can sign in before confirming its email. The account pages show a banner with "Send the link again". Permissions that need a confirmed email (`review.write`, `rewards.use`) are left out of the session until it is confirmed. Opening a password reset link also counts as confirming the email.

## D23. Sessions: 2 hours idle, or 30 days with "Keep me signed in" (owner's choice)
Sessions stay in Redis (Spring Session, indexed repository so a password change can end the user's other sessions). Without "Keep me signed in" the cookie ends with the browser. With it, the session idles out after 30 days and the cookie persists (Spring Session sets `Max-Age` to its maximum; the server-side 30 days is what counts). Sign-in always starts a new session ID and CSRF token.

## D24. Wrong passwords: rate limits plus a 15-minute pause (owner's choice)
Redis fixed-window limits per IP and per email (hashed in the key). After 10 wrong passwords in a row the account is paused for 15 minutes in PostgreSQL and the owner gets an email. A paused account and an over-limit email get the same `RATE_LIMITED` answer, whether or not the email exists. If Redis is down the limiter lets requests through and logs a warning; the PostgreSQL pause still works. No CAPTCHA.

## D25. BCrypt now, Argon2id later
The spec allows Argon2id or BCrypt. Spring's Argon2 encoder needs the BouncyCastle library, which would be a new download; BCrypt (cost 12) ships with Spring Security. Hashes are stored with a `{bcrypt}` prefix behind a delegating encoder, and sign-in re-hashes when the encoder's settings change, so moving to Argon2id later needs no reset.

## D26. Registration never reveals an existing account
`POST /auth/register` always answers 202. A new address gets a confirmation link; an existing one gets "You already have an account" (at most 3 per hour) and nothing changes. The account is not signed in automatically: the page says to check the inbox and offers "Sign in". Wrong email and wrong password give the same 401 and cost the same BCrypt check.

## D27. Email outbox from Phase 3a
The spec puts the outbox in Phase 5, but account emails need it now and must not be sent inside a transaction. `outbox_message` rows are written in the same transaction as the change; a scheduled job claims them with `FOR UPDATE SKIP LOCKED` and sends with retries (1 min up to 4 hours, then `FAILED` after 8 attempts). Bodies are cleared once sent. Order emails in Phase 5 reuse it.

## D28. Email links carry the token in the fragment
Links look like `/reset-password#token=...`. Browsers never send the fragment to a server or in the Referer header, so tokens stay out of access logs. The page reads the token, removes it from the address bar and posts it. Only a SHA-256 of each token is stored.

## D29. Staff permissions wait for MFA (Phase 3b)
Roles marked `is_staff` give their permissions only to a session that passed multi-factor sign-in. That arrives in Phase 3b, so for now a staff account signs in with its customer permissions only (an ADMIN-only account gets none). The rules "nobody grants a permission they lack" and "the last active ADMIN stays" are in `RoleAssignmentService` with tests; the staff screens that call it come in Phase 9.

## D30. Not in Phase 3a
- Changing the email address, wishlist and staff MFA: done in Phase 3b (D31 to D33).
- Notification preferences, download my data, delete account (spec section 8): listed for Phase 16, with the privacy review.
- Language choice: French arrives in Phase 16, so no language picker yet (`customer_profile.preferred_language` exists).
- Server error messages are English; the storefront shows its own translated text for every known error code.

## D31. Staff two-step sign-in: authenticator app (owner's choice)
Every account with a staff role (`role.is_staff`) enters a 6-digit code from an authenticator app (TOTP, RFC 6238: SHA-1, 30 seconds, 6 digits) after the password. Until then the session has only its customer permissions, and the account pages send the person to the code step.
- Written on the JDK's own crypto: no new backend library. The QR code is drawn in the browser by `uqr` 0.1.3 (MIT, about 79 KB, approved by the owner), so the secret never goes to a third party.
- The secret is stored encrypted with AES-256-GCM. The key comes from `MFA_ENCRYPTION_KEY` (32 random bytes, base64), not the database. Production has no default and refuses to start without it; the dev profile has a public development key.
- Codes from one step before or after are accepted (phone clocks drift). The last accepted step is stored, so a code cannot be used twice. 10 tries per 15 minutes per account.
- Ten single-use recovery codes (`xxxxx-xxxxx`, 50 bits), shown once and stored as SHA-256. Using one emails the owner.
- A first set-up is only allowed within 10 minutes of entering the password, so a stolen session cookie cannot attach someone else's app. Replacing the app needs a session that already passed the step; the old app keeps working until a code from the new one is accepted.
- Every staff role now has `account.manage` (own name, password, authenticator). Like all staff-role permissions it arrives only after the code step.
- Customers cannot turn it on yet. Admins resetting another person's authenticator comes with the staff screens (Phase 9).
- Sign-in now sends the new CSRF token cookie in its own response: the code step posts straight after sign-in, with no page load in between.

## D32. Changing the email address
Needs the current password. A single-use link (24 hours) goes to the new address, and the old address is told a change was requested. Nothing changes until the link is opened, on any device. If the new address already has an account, the answer is the same and that address gets a notice instead, so the form cannot be used to find accounts. After the change the old address gets a final notice. 3 requests per hour.

## D33. Wishlist (owner's choices)
- Signed-in customers only (`wishlist.manage`). A visitor who taps "Save to wishlist" signs in and comes back to the product, and the item is saved then (`?wish=1` in the return address).
- An item is a colour, or a colour in one size. Saving the same thing twice keeps one row. Limit 100 items.
- Each item shows its state now: in stock, size sold out, sold out, coming soon, or no longer available. A product taken off sale stays in the list with its name, without link or price.
- Price-drop and back-in-stock email opt-ins are hidden until the phases that send them (prices and stock change in the admin, Phases 7 and 8). "Move to bag" was added with the bag in Phase 4 (D35).

## D34. Stock: one conditional update per change
Available = `on_hand - reserved`, per variant and location; the database refuses negatives and `reserved > on_hand`.
- Reserving is a single `UPDATE inventory SET reserved = reserved + q WHERE ... AND on_hand - reserved >= q`. Two checkouts racing for the last pair: the second update matches no row, so exactly one wins. Proven with 8 parallel buyers on real PostgreSQL (StockServiceTest).
- A reservation comes from one warehouse that ships online (the one with the most left). Splitting one line across warehouses waits for real multi-warehouse stock (Phase 8).
- Every change writes a `stock_movement` row in the same transaction. A database trigger makes that table append-only. Existing seed stock got an opening entry (`OPENING_BALANCE`) in V6.
- Reservations last 15 minutes. A job every 30 seconds releases expired ones (`FOR UPDATE SKIP LOCKED`, so several app instances are safe) and counts them in the metric `stock.reservations.expired`. Checkout (Phase 5) is the first caller of reserve, release and sell.
- Catalogue caches are cleared only when a size sells out online or comes back, not on every reservation.

## D35. Bag (owner's choices)
- Up to 10 of each size, and never more than the stock left when adding or raising a quantity. Lowering is always allowed. At most 50 lines.
- Guests: a random 32-byte ID in an HttpOnly, SameSite=Lax cookie (`BSCART`, sent only to `/api`); the database stores only its SHA-256. Reading never creates a bag. Guest bags unused for 30 days are deleted hourly; the cookie lasts 30 days from the last visit. New guest bags: 30 per hour per network address.
- At sign-in the guest bag is combined into the account's bag: quantities of the same size add up, capped at 10 and at the stock left (never below what either bag had), with a message the customer dismisses. A failure here never stops the sign-in.
- Adding to the bag opens a drawer with the item and the bag total. The header shows the count.
- Prices are always read from the catalogue. Each line remembers the price when the customer last changed it, so the bag can say "Price dropped from $140.00 to $119.99". Lines whose size sold out, has too little stock, or is no longer sold say so and stop "ready for checkout".
- Change colour or size in a dialog on the bag page; save for later; "Move to bag" on the wishlist (one pair of the saved size).
- Not yet, because their phases do not exist: checkout button, "Buy now", coupon, gift card, rewards, delivery and tax (Phases 5 and 12). The bag says delivery and tax are added at checkout.

## D36. Pricing and tax (Phase 5a)
- One pure `PriceCalculator` follows spec section 9's order; `PricingService` loads rates and settings. The browser never sends a price.
- Tax is rounded half-up to the cent once per tax type on the whole order, not per line. Delivery is taxed in the same share as the goods it carries (so BC PST is charged on delivery for an adult shoe, not for an exempt children's shoe). This reproduces the spec's three cases exactly.
- Rates and exemptions have effective dates (store time zone, America/Toronto). NS HST is 14% from 2025-04-01 as the spec says. **An accountant must verify every rate and exemption before launch** (README).
- Free standard delivery is judged on merchandise after discounts. A free-delivery code makes standard delivery free; express is still charged.
- The bag shows standard delivery and, when a province is chosen, a tax estimate. The province is remembered in the browser only (a convenience). Checkout (5b) taxes the real address, or the store's province for pickup.

## D37. Coupons (Phase 5a)
- Types: `PERCENT`, `FIXED`, `FREE_SHIPPING`, `BUY_X_GET_Y` (value = percent off the free items; buy one get one is 1 + 1 at 100). Product, brand, category (including sub-categories) and member-only offers are conditions on any type.
- Minimum spend is on the bag subtotal after sale prices. Free items are the cheapest eligible units. A fixed discount never exceeds the eligible items, so totals never go below zero.
- One code per bag. A code is refused when applied if it is unknown, not usable now, or gives nothing on this bag, with the reason. A code already on the bag stays and explains why it gives nothing (for example "Spend $20.00 more").
- Uses are counted in `coupon.times_used` by one conditional update when payment starts (`claim`, called by checkout in 5b). The row lock it takes also serialises the per-customer count, so neither limit can be passed by simultaneous checkouts. `release` gives a use back when a checkout fails or expires unpaid; a paid use is never given back.
- Per-customer limits count accounts and, for guests, the SHA-256 of the lower-cased email (no second copy of the address).
- Releases are excluded unless the coupon allows them; nothing is a release until Phase 13 adds them. "Stackable" means combinable with automatic promotions (Phase 10), never with a second code.
- Tries are rate-limited to 10 per 10 minutes per network address.

## Later options (not in the first version, per spec section 1)
- Student discount
- Pay-later (for example Affirm or Klarna via Stripe)
- Native mobile app

## SEO limits of client-side rendering
The storefront is a client-rendered SPA. Decided in Phase 16b (D115, D123): the server fills in each address's head (title, description, canonical, English and French alternates, Open Graph tags and product structured data), so crawlers and link previews that do not run JavaScript see them. What remains true:
- The page body is still empty until JavaScript runs. Crawlers that do not run it (most link previews, some search engines) index the tags but not the text, the product grid or the reviews. Google runs JavaScript, but later and not always.
- Unknown and removed addresses answer 200 with `noindex` and "Page not found", not a real 404 ("soft 404"). Old product, brand and category addresses lead to the new ones with a canonical link and an instant refresh in the head, and in the page itself, not a real 301.
- Filters and sort are not separate pages for crawlers: their canonical is the plain list address.
- If organic search becomes important, the next step is prerendering or server rendering (React Router framework mode), which would also give real 404 and 301 answers.

## D38. Orders and their statuses (Phase 5b)
- An order copies everything it needs (names, sizes, prices, discounts, taxes, address) so later catalogue or price changes never alter it. Totals are checked in the database: total = subtotal - discount + delivery + tax.
- Two separate statuses: the order (`AWAITING_PAYMENT` → `CONFIRMED` → … with `EXPIRED` and `CANCELLED`) and the payment (`PENDING`, `PAID`, `FAILED`, `PARTIALLY_REFUNDED`, `REFUNDED`). Returns get their own record (Phase 11). Allowed moves live in `OrderStatuses`; every move is written to `order_status_history`.
- Order numbers are `BS-` plus 8 random characters (no I, L, O, U) so they cannot be guessed or counted.
- A guest sees an order only from the bag cookie it was bought with; a customer only their own. Order history and guest lookup by email come in Phase 6.
- Pickup orders reserve stock from the online stock for now and are taxed at the store's province; per-store stock comes with store management.

## D39. Payments through Stripe (Phase 5b)
- `PaymentProvider` hides the provider. `StripePaymentProvider` uses PaymentIntents with automatic payment methods and the Payment Element, so card details go from the browser to Stripe only. A fake provider exists only in the test sources.
- An order is marked paid only by (a) a webhook whose `Stripe-Signature` is verified with the webhook secret (5-minute tolerance), or (b) the server asking Stripe for the PaymentIntent when the customer returns, with the amount checked against the order. Both run the same idempotent `markPaid`.
- Each webhook event id is stored in `payment_event` before it is handled; a repeat is answered 200 and ignored. The webhook is the only CSRF-exempt endpoint.
- Checkout needs an `Idempotency-Key` header. The key and the bag owner map to one order (`checkout_request`), and Stripe gets `pi-<order number>` as its idempotency key, so retries and double-clicks never create a second order or charge.
- Stripe is never called inside a database transaction. Payment creation runs after the order transaction commits; cancellations and refunds are outbox tasks (`PAYMENT_CANCEL`, `PAYMENT_REFUND`) retried with backoff.
- Without keys the store stays up and checkout says payment is unavailable; there is no fake success outside tests.

## D40. Expiry and late payments (Phase 5b)
- An order waits 15 minutes for payment, the same as its stock hold. A job every 30 seconds expires unpaid orders: stock hold released, coupon use given back, the Stripe payment cancelled through the outbox.
- A payment that succeeds after expiry (or just as the hold lapsed) is not lost: the order tries to hold the same stock again and is confirmed. If any of it is gone, the order is cancelled, refunded in full automatically through the outbox, and the customer gets an email saying so.
- A failed card attempt does not end the order; the customer can try again until it expires.

## D41. Order cancellation and guest tracking (Phase 6)
- A customer cancels the whole order while it is awaiting payment, confirmed or processing. Once packed it is a return (Phase 11). Single items are not cancelled on their own yet.
- Unpaid: the stock hold and coupon use are given back and the Stripe payment is cancelled through the outbox. Paid: the sold stock is put back (movement reason `CANCELLED`) and the full amount is refunded through the outbox; payment status becomes `REFUNDED` at once (the provider task retries). A paid coupon use is not given back.
- A payment that lands after the customer cancelled is refunded automatically (same path as D40).
- Guests track with order number and email sent in a POST body (never a URL). Any wrong pair gets the same 404 text, limited to 10 tries per 10 minutes per IP. Another account's order is a 404, never 403.

## D42. Invoices (Phase 6)
- Generated on request with Apache PDFBox 3 (pure Java, Apache 2.0), not stored. Only for paid orders. Shows the store's GST/HST number from the `store.tax-number` setting and each tax line as charged; a refunded order says so.
- Standard Helvetica fonts: characters they cannot draw become "?". A font with full French coverage comes with French in Phase 16.

## D43. Reviews and verified purchase (Phase 6)
- One review per customer per product, needs `review.write` (a confirmed email, D22). Reviews publish at once; low ratings are never hidden for being negative.
- "Verified purchase" is computed when reading (the author has a delivered or picked-up order of that product), never stored or sent by the browser, so it follows refunds and returns later.
- The author shows as first name and last initial. Demo reviews from the dev seeder have no author account and carry a "Demo review" label.
- Helpful votes: one per person, not on your own review. Reports: one per person; the review stays up until a moderator acts. Moderators (`review.moderate`) hide with a reason the author sees, restore, or dismiss reports.

## D44. Review photos (Phase 6)
- Up to 4 per review, checked like product images (real JPEG/PNG/WebP, size limit, at least 1000 px on the short side, metadata such as GPS stripped) and stored through `StorageService`. Files are removed after the review or photo is deleted, outside the transaction.

## D45. Categories have two levels (Phase 7a)
Departments and their sub-categories. The storefront's navigation and addresses (`/women/running`) have two levels, so the admin refuses a third (field error on `parentId`) and a department with sub-categories cannot become a sub-category. A category's `path` is its parent's path plus its slug; changing a department's slug moves its sub-categories' paths in the same transaction. Order within a level is `position`, changed with "Move up/down" buttons (keyboard-friendly, no drag library); positions are rewritten 0..n-1 under a row lock on the siblings.

## D46. The admin area (owner's choices, Phase 7a)
- Phase 7 is split: 7a (admin shell, audit log, brands, categories, review moderation screen) and 7b (products, add-a-shoe, image manager, bulk price edit, CSV).
- `/admin` is part of the same Vite app but has its own layout and lazy-loaded chunks, so none of it is in the storefront bundle ("its own bundle", spec section 14). Admin strings are in `i18n/admin.en.json` and are added when the admin layout loads; the storefront file keeps only the "Admin" menu link.
- Entry needs a session with two-step sign-in done (D31) and at least one admin permission; each page also checks its own permission, and the API checks again on every request. Customers see "No access".
- The sidebar lists only built pages, grouped as the spec says (Catalogue, System now; Sales, Inventory, Marketing, Customers and Reports appear with their first page). The top bar has "View store" and the user menu; search and alerts wait until they work (D7). The overview dashboard with KPI cards and the sales chart from `admin.png` is Phase 10, when its numbers exist; `/admin` opens the first permitted page until then.
- A dev-only `demo.admin@blockandsole.test` (role ADMIN) was added; `demo.staff` stays STAFF.
- No new libraries in Phase 7 (CSV and drag-and-drop are written in-house in 7b).

## D47. Audit log (Phase 7a)
- One `audit_log` row per admin change, written by `AuditService.record` inside the transaction that makes the change (propagation MANDATORY), so a rolled-back change leaves no entry and a committed one always has one. Database triggers refuse UPDATE, DELETE and TRUNCATE; the API is read-only.
- Each entry keeps who (user id and the name at the time, never the email), what (action such as `brand.update`, record type and id, a one-line summary), when, the request id, and JSON snapshots before and after. The screen lists only fields that changed.
- Snapshots hold what the admin edited, nothing more: moderation entries keep status, reason and report count, never the review text or its author. Never put secrets, passwords or customers' addresses in a snapshot.
- Accounts with audit entries are not hard-deleted (`ON DELETE RESTRICT`); account deletion in Phase 16 will anonymise.

## D48. Brands and categories in the admin (Phase 7a)
- Managed with `product.manage` (no separate permission). Every save sends the `version` it loaded; a stale save gets 409 `STALE_VERSION` and the form says to reload, never overwrites.
- A brand or category can be deleted only while nothing uses it (products, sub-categories, coupon targets); otherwise the answer is 409 `IN_USE` and the admin deactivates it instead. Deactivating a brand takes its products out of the shop (the form warns with the count of live products).
- Changing a slug changes the shop address; old addresses are not redirected yet (redirects come with SEO work in Phase 16). Renaming re-indexes the search text of the affected products. Every change clears the catalogue caches after commit.
- Brand logos are uploaded in 7b (same `ImageInspector`/`StorageService` rules, D51).

## D49. Publishing rules and the add-a-shoe flow (Phase 7b)
- Publishing (`ACTIVE` or `COMING_SOON`) needs: a name, an active brand, at least one active category, at least one active colour, and for every active colour a price, a ready primary photo with alt text and at least one active size. "Coming soon" also needs a release date in the future. The server refuses with 422 `PUBLISH_BLOCKED`, listing each problem with the editor step that fixes it; the review step shows the same list.
- A live product must keep meeting the rules: an edit that would break them (removing the last category, deactivating the last colour, clearing alt text of a primary photo) is refused the same way. Unpublish first to make such changes.
- Prices live on each colour, not on the product, so "price" from the spec's step 2 is entered in step 3 with the colour.
- Each step saves to the server on "Save and continue"; there is no client-side draft. The first save creates the product as `DRAFT`, with a web address made from the name.
- Permissions: products, colours, sizes and photos need `product.manage`. Setting a new colour's first price needs only that; changing a saved price needs `pricing.manage`; cost prices are shown and saved only with `cost.view`; stock needs `stock.manage`.

## D50. Duplicate, archive and delete (Phase 7b)
- Duplicate makes a draft "(copy)" with new style codes (`-C2`, `-C3` …) and SKUs; photos, barcodes and stock are not copied (they belong to the real product).
- Only a draft that was never published and has no stock movements, reservations or order lines can be deleted (its files are removed after commit). Everything else is archived, which keeps orders, the stock ledger and the audit log whole.

## D51. Photos go through the server (owner's choice, Phase 7b)
- The browser sends each photo to the API, which checks the real bytes (`ImageInspector`: JPEG, PNG or WebP, at most 10 MB, at least 1000 px on the short side, metadata removed) and stores it through `StorageService`. A renamed non-image file is refused and nothing is stored.
- Direct signed uploads to Cloudinary wait until the Cloudinary adapter has been checked against a real account (D18).
- The browser checks type and size first only to save a wasted upload; the server decides. Uploads run one at a time so the first photo of a colour reliably becomes its primary photo.
- Replace keeps the position, type, alt text and primary flag. Deleting hides a photo at once; `ImageCleanupJob` removes the file after `app.storage.deleted-image-grace` (default 24 h) unless another live row uses it. The primary photo of a live, active colour cannot be deleted; make another primary or replace it. Copy and move work only between colours of the same product. At most 12 photos per colour (`LIMIT_REACHED`).
- Brand logos follow the same checks with a 200 px minimum (`app.storage.logo-min-short-side`) and need a note saying where the permission to use the logo comes from. The shop shows a logo only once it is uploaded with that note.

## D52. Bulk price changes (Phase 7b)
- Applies to every colour of the selected products (up to 100). Modes: percent off (1–90, sets a sale price), fixed sale price, end the sale, set the regular price, change the regular price by a percent (−90 to 100). Optional sale start and end dates.
- The screen always shows a preview first. Applying is all-or-nothing: if any colour would end up invalid (for example a sale price not below the regular price) nothing is saved (400). Each changed colour gets a `colourway.price` audit entry. Needs `pricing.manage`.

## D53. CSV import and export (Phase 7b)
- One row per size, with product, colour and size columns; `cost_price` only for staff with `cost.view`. Export starts with a UTF-8 BOM so spreadsheets read accents, and prefixes `'` to any cell starting with `=`, `+`, `-`, `@`, tab or carriage return (formula injection); import removes that prefix again.
- Import matches rows by product web address, style code and SKU. New products start as drafts. Descriptions, photos, stock and status are not imported. An empty sale price clears the sale; an empty cost leaves it unchanged. A saved SKU's size cannot change. Up to 5,000 rows or 2 MB.
- Import always previews first, with every error by line and column. Nothing is saved while any error exists; changing saved prices needs `pricing.manage`. Applying writes one `product.import` audit entry and re-checks the publishing rules for live products.
- The reader and writer are in-house (RFC 4180), as decided in D46.

## D54. Low stock is one store-wide number (owner's choice, Phase 8)
- A sellable size (product live or coming soon, colour and size active) is **out** when nothing is available across active locations, and **low** when 1 to `inventory.low-stock-threshold` units are (default 5). Discontinued, archived and draft products raise no alerts.
- Available = on hand − held for checkouts. The storefront's "only X left" message keeps its own number (3, Phase 4).
- The setting is edited in the database until the Settings screen in Phase 10.

## D55. Adjustments and the stock ledger (Phase 8)
- Every staff change to units on hand goes through `StockLedger`: it locks the inventory row, refuses a result below the units held for checkouts (or below zero) and writes the append-only `stock_movement` in the same transaction.
- Adjustments carry a reason (count, damaged, lost, found, other) and an optional note, are audited as `stock.adjust`, and clear the catalogue cache so the shop shows the new availability.
- A location's code never changes once created; a location can be switched off only when it holds no units and no open transfer or purchase order uses it, and one active location must always ship online orders.

## D56. Transfers are in transit between send and receive (Phase 8)
- Sending takes every line out of the source at once (TRANSFER_OUT); if any line lacks available units, nothing moves (409 `OUT_OF_STOCK` listing each line). Rows are locked in a fixed order, so two transfers sent at once cannot oversell or deadlock.
- While in transit the units count at neither location (the Stock page shows the total in transit). Receiving enters what arrived per line (TRANSFER_IN at the destination); fewer than sent is kept on the line as a shortfall and named in the audit entry, and is not added back anywhere.
- Only drafts can be edited. Cancelling a draft moves nothing; cancelling in transit returns the units to the source.

## D57. Purchase-order costs only with cost access (owner's choice, Phase 8)
- Lines have an optional unit cost. Only staff with `cost.view` (administrators) see or set it, in the screens, the list total, the stock value and the PDF. An inventory manager's save leaves saved costs as they were.
- Audit snapshots of purchase orders hold quantities per SKU, never costs.

## D58. Purchase orders are sent by the staff, not by the store (owner's choice, Phase 8)
- "Mark as sent" records the date; staff download the PDF (built with the shared `PdfWriter`, also used by invoices) and send it themselves. The store sends no email to suppliers.
- Receiving (needs `supplier.manage` and `stock.manage`) can happen over several deliveries; the order is partly received until every line is complete. Cancelling stops further receiving; units already received stay.
- A supplier with purchase orders is switched off instead of deleted; a switched-off supplier cannot get new orders or have a draft sent.

## D59. Store staff stock lookup covers every location for now (Phase 8)
- The spec limits store staff to their assigned store, but staff are assigned to stores only in Phase 9. Until then `stock.view` shows all locations, read-only. Phase 9 narrows it.
- Size search for transfer and purchase-order lines uses the stock list, so it needs `stock.view` (every role that manages transfers or suppliers has it).

## D60. Order fulfilment steps and emails (Phase 9)
- Shipped orders: CONFIRMED → PROCESSING (picking) → PACKED → one or more boxes. Each box has a carrier, a tracking number (4–60 letters, digits or dashes) and the units in it; "Other carrier" needs an https tracking link, known carriers get theirs built. The order becomes SHIPPED when every unit is in a box, and DELIVERED when every box is delivered. A box can be marked out for delivery first.
- Pickups: CONFIRMED → PROCESSING → PACKED → READY_FOR_PICKUP → COLLECTED. Handing over needs a tick that staff checked who is collecting (the API refuses without it).
- The customer gets an email when a box ships (with its tracking link), when a pickup is ready, when the order is delivered and for each refund (owner's choice: email at each step). Account orders link to the order page, guest orders to Track order.
- Every step locks the order, refuses a wrong state with 409 `ORDER_STATE` (the message says why), writes status history with the staff member and an audit entry (`order.*`). The packing slip has no prices; the invoice shows refunds.

## D61. Staff refunds: full or partial amount (owner's choice, Phase 9)
- Staff with `refund.issue` refund any amount up to what is left (total − refunded so far), with a reason (price adjustment, damaged, late delivery, missing item, goodwill, other; a note is needed for other). Choosing units is optional: it records which items and suggests an amount (what was paid per unit plus its tax share), which staff can change.
- The refund is recorded at once (payment PARTIALLY_REFUNDED or REFUNDED, `refunded_total` updated, under a row lock so two refunds at once cannot exceed the total) and sent to Stripe by the outbox with the idempotency key `bs-refund-{id}`, retried on failure. It shows as "Sending" until Stripe accepts it.
- Refunds never change stock: items coming back are returns (Phase 11). A staff cancel of a paid order refunds what is left, so a partly refunded order can still be cancelled.

## D62. Staff invitations by email link (owner's choice, Phase 9)
- An administrator enters name, email, roles and (for store staff) the store. The account starts INVITED with an unusable password; the email link (`/accept-invitation#token=…`) works for 7 days (`app.auth.invite-ttl`) and once. Accepting sets the password and confirms the email; the first sign-in then requires two-step set-up like any staff account.
- A new invitation retires the old link. Disabling an invited account retires its link; enabling one that never accepted puts it back to INVITED.
- Admins can give or take only roles whose permissions they hold. Store staff must have an active store. Nobody changes their own roles or disables themselves, and the last active administrator cannot be disabled or lose the role. Changing roles or disabling ends that person's sessions so it applies at once; a new store applies from their next request (the store is read on every request).

## D63. Store staff work for their own store (Phase 9, closes D59)
- Each staff account can be assigned one store. Store staff (`pickup.manage` without `order.view`) see and handle only pickup orders for that store; order managers see every order.
- Stock for staff without `stock.manage` is limited to their store: list, report, locations and movement history. The CSV export needs `stock.manage`. A store staff account without a store sees nothing.

## D64. Customer suspension and notes (Phase 9)
- The Customers screen lists accounts with the customer role and no staff role. Suspending needs a reason (3–300 characters, staff only), signs the customer out everywhere and stops sign-in ("contact customer support"); reinstating makes the account active again. Orders are not changed.
- Staff notes on customers and orders are visible only to staff and are append-only. Order links on a customer page need `order.view`.

## D65. Admin menu: Sales and People (Phase 9)
- New groups: Sales (Orders, Pickup queue) first, then Catalogue, Inventory, People (Customers, Staff), System. The admin opens the first page a person may use, so administrators and order managers land on Orders and store staff on the pickup queue.
- The order page is open to `order.view` or `pickup.manage`; the server decides which orders each person may see.

## D66. Automatic promotions and coupons together (Phase 10a)
- Pricing order stays as in spec section 9: sale price, then at most one automatic promotion, then one code, then delivery, then tax. Among running promotions the bag gets the one that saves the most (item discount plus delivery discount).
- A code that is not stackable is never combined with a promotion: the customer gets whichever saves more, and a tie goes to the code. When the promotion wins, the code stays in the bag with the message `BETTER_OFFER`, and checkout goes ahead with the promotion only. A stackable code applies to what the promotion left of each line.
- A code's minimum spend is judged on the subtotal after sale prices, before the promotion. Promotions have no usage limits. Discounts are spread over lines by value, with the leftover cent on the last line. Orders store the promotion's id, name and discount; a promotion used by an order cannot be deleted.

## D67. Coupon and promotion admin (Phase 10a)
- Both share one rule editor (type, value, buy X get Y, minimum spend, dates, members only, include releases, targets). Targets are products, brands or categories, each either "only these" or "never these"; none means the whole store.
- Status is worked out from the dates, the active flag and (codes) the total limit: live, scheduled, paused, ended, used up. A "scheduled campaign" is a dated promotion plus dated homepage sections; there is no separate campaign object.
- An offer that was ever used by a checkout or an order cannot be deleted (409 `IN_USE`); untick Active to pause it. "Paid orders" and "customers saved" count paid orders only. Needs `pricing.manage`.

## D68. Homepage sections (Phase 10a)
- The homepage is the ordered list of `content_section` rows. Admins add a hero (at most one), editorials and banners. The product lists (new arrivals, categories, trending, upcoming, brands, sale) are rows too: they can be renamed, given an intro, scheduled, hidden or moved, but not deleted, and still hide themselves when empty. Their titles moved from the translation files into the database.
- Each section has an optional start and end; the home cache lasts one minute so scheduled sections appear on time. Button links must be store paths (`/sale`); campaign photos need alt text, a source and a licence. Needs `content.manage`.

## D69. Plain-text content (Phase 10a)
- Homepage text, FAQ answers, footer labels and policy pages are plain text; `<` and `>` are refused, and the storefront renders text only, so admin content can never inject markup. Policy pages use two conventions: a line starting with "## " is a heading and "- " is a list item. Footer links are store paths or https addresses.

## D70. Settings screen and policy pages (Phase 10a, closes D54)
- Settings has fixed groups (store, delivery, returns, stock, social). Each key has a kind (text, email, phone, https link, money, whole number, read-only) checked on the server; a save is all or nothing, with errors on the fields and a version check per key. Country, currency and time zone are read-only.
- Service status shows only states: Stripe configured and test or live mode, webhook secret present, mail host present with failures in the last week and messages waiting over an hour, image storage. Keys never reach the browser.
- Policy pages are edited from Settings (`settings.manage`) because they are store policy; FAQ and footer are content (`content.manage`). A page shows "DRAFT: needs legal review" until someone ticks that a legal adviser reviewed it.

## D71. E-gift cards (Phase 10b)
- Owner's choices: e-gift cards only (no physical cards), sold online and emailed to the recipient once payment succeeds, no tax on the sale; staff can issue them too. Amounts: presets $25, $50, $100, $150, $200, or any whole-dollar amount from $10 to $500. Staff issue $1 to $1,000 with a reason.
- Codes: 16 characters from an alphabet without look-alikes (`23456789ABCDEFGHJKLMNPQRSTUVWXYZ`), shown as XXXX-XXXX-XXXX-XXXX, from `SecureRandom`. Only the SHA-256 of the normalised code and the last 4 characters are stored. The code exists only in the recipient's email (the outbox body is cleared after sending); the buyer's receipt, the admin, the audit log and the logs never see it. A lost email is fixed by "reissue": the old card is disabled and its whole balance moves to a new code.
- Every balance change is a row in the append-only `gift_card_transaction` ledger (ISSUE, REDEEM, RELEASE, REFUND, TRANSFER_OUT, TRANSFER_IN, signed amounts) under a row lock on the card. Cards do not expire.
- Each code lookup (balance check, and checkout quote or start with a code) counts against one limit: 30 per IP per 15 minutes.
- At checkout the card pays after tax (spec section 9 order), up to its balance. The amount is held when the order is placed; it goes back to the card when the order expires unpaid or is cancelled before payment. If the card covers everything, the order is confirmed straight away without a card payment. If less than $0.50 would be left for the card, the gift card applies less so the card part is $0.50 (Stripe's minimum).
- Refunds go to the card payment first, then to the gift card (straight back onto its balance). Cancelling a paid order refunds both parts and records a refund with reason CANCELLED.
- A purchase is unlocked by the browser's Idempotency-Key (stored hashed): only the browser that bought the card can see its confirmation page.

## D72. Dashboard and report definitions (Phase 10b)
- Days are counted in the store time zone (`store.time-zone`, America/Toronto). A range is at most 731 days; the default is the last 30 days including today. The previous period is the same number of days just before.
- Net sales: merchandise (subtotal minus discounts, before delivery and tax) of orders paid in the period, minus the merchandise share of refunds made in the period (refund × merchandise ÷ order total). Gift card sales are not sales of goods and are not in net sales (they appear in the gift card report).
- Orders, average order value and units sold count orders paid in the period that are not cancelled. New customers: buyers (by email, ignoring case) whose first paid order falls in the period.
- Work row: orders to fulfil (delivery orders confirmed, processing or packed), pickups in progress (pickup orders not yet collected), sizes at or below the low-stock setting and sizes with none available (across all locations); these describe now and have no previous value. Refunds in the period: total refunded, with the previous period.
- A value that cannot be worked out (an average over no orders, a change from zero) is shown as "Not available" or "No earlier figure", never invented.
- Chart buckets: days up to 62 days, weeks (from Monday) up to 182 days, otherwise months. Inventory turnover = units sold in the period ÷ the average of units on hand at its start and end (both from the stock movement history); empty when that average is 0.
- CSV: same rows and totals as the page, UTF-8 with BOM, CRLF; text cells starting with `=`, `+`, `-`, `@`, tab or carriage return are prefixed with `'`; numbers are written as numbers.

## D73. Admin landing page and menu (Phase 10b, updates D65)
- Administrators land on the Dashboard: a new Overview group comes first in the menu. A Reports group (Analytics) sits before System. Both need `analytics.view` (administrators only). Everyone else still lands on the first page they may use (order managers on Orders, store staff on the pickup queue).
- Gift cards sit in Marketing next to Coupons and Promotions and need `pricing.manage`.
- The sales chart is plain SVG (D46): one series, so one colour, rounded bar tops, a tooltip on hover and a "Show table" view for screen readers and keyboard users.

## D74. Returns and exchanges: owner's choices (Phase 11)
- Items come back by mail at the customer's cost, or free at any Block & Sole store; online orders can be returned in store. The mail address is the business address in Settings (`store.address`); when it is empty the customer is asked to reply to the approval email.
- The delivery charge (with its tax) is refunded only when the reason is ours (arrived damaged or faulty, wrong item sent), once per order, and only with a refund that accepts at least one item. Never for a change of mind, even if everything comes back.
- No restocking fee. Window: `returns.window-days` (30) from the first DELIVERED or COLLECTED step in the order history; items unworn. Gift cards are final sale (D71). Guests use Track order (order number and email, the same "track-ip" limit, D41).
- Exchanges: the same shoe in the same colourway, another size only, so the price never changes and there is no payment step. Anything else is a return and a new purchase.
- The refund goes out after inspection. Staff may refund less than an item's paid amount with a note the customer reads, or refuse an item (no refund) with a note.
- Returns and exchanges shipped as one phase (not split into 11a and 11b).

## D75. Return record, steps and refund amounts (Phase 11)
- A return is its own record (`return_request`, number `RT-` + 8 characters) with its own status and history, never the order status: REQUESTED → APPROVED or REJECTED; APPROVED → RECEIVED or REJECTED; RECEIVED → COMPLETED. A refund return ends at COMPLETED when refunded; an exchange ends at COMPLETED when received. Each step is a row in `return_status_history`, and approve/reject/receive/refund are audited (`return.*`).
- A unit can be in only one open or finished return (rejected ones free it); the request locks the order row so two requests at once cannot take the same units. Exchange replacement orders cannot be returned online.
- Paid amount per item (`RefundMath`): the line total after discounts, plus its share of each tax (taxes the item was exempt from by province and date are left out), rounded half up per line; the delivery share is the delivery charge plus its share of each tax. A refund never goes above what is left to refund on the order. Staff see each item's maximum and a suggestion lowered to what is left.
- Refunds go through the same order refund code as staff refunds (`OrderService.issueRefund`: card first, then gift card, REFUND outbox task, `refund_item` lines) with reason RETURN, so reports and invoices count them like any refund.
- Inspection per item: SELLABLE goes back on hand at the receiving location with a stock movement `RETURNED` (reference = return number); NOT_SELLABLE is refunded but adds no sellable stock; REFUSED is not refunded and needs a note.
- Emails through the outbox: request received, approved (with mail or store instructions), rejected (with the reason), refunded, exchange complete.
- The returns package reads order tables directly for its views; every write to orders, refunds and stock goes through `OrderService`, `StockService` or `StockLedger`.

## D76. Exchanges as a free replacement order (Phase 11)
- Approving an exchange places a linked order (`customer_order.exchange_return_id`) for the new sizes at $0: same customer and address, standard delivery (pickup orders keep their store), CONFIRMED and PAID ("No charge: exchange RT-…"). Its stock is sold at once (reserved and consumed), so the new size is set aside; if a size sold out meanwhile, approval fails with that message.
- The replacement order is `held_for_return` until the returned pair arrives: it is not in the pick queue and cannot be started. On receipt, accepted pairs release it; refused pairs cancel their replacement units (put back in stock), and if all are refused the replacement order is cancelled. Rejecting an approved exchange cancels the replacement order.
- Customers cannot cancel a replacement order, and staff cancel it only through the return. Replacement orders are left out of sales figures (orders, units, average order, new customers, top products, the chart) so a $0 order does not count as a sale.

## D77. Partial cancellation of single items (Phase 11, closes D41's deferral)
- Staff with `order.manage` can cancel some units of an order that is CONFIRMED or PROCESSING (not yet packed) and has more than one unit open: `POST /admin/orders/{number}/cancel-items` with units per line and a reason the customer sees. Cancelling every unit left cancels the whole order instead.
- The units go back in stock (only units that were sold and not already put back, read from the stock movement history, so nothing is restocked twice), `order_item.cancelled_quantity` goes up, and their paid share is refunded (reason ITEM_CANCELLED). The packing slip, units to ship and the customer's order page leave cancelled units out. Customers still cancel only whole orders (D41).

## D78. Store staff receive drop-off returns; dashboard counts returns (Phase 11, updates D72)
- New permission `returns.receive` (STAFF, ORDER_MANAGER, ADMIN). Store staff see returns brought to a store (method STORE) that are approved, or that were received at their own store, and receive them only at their assigned store. Approving, rejecting and refunding stay with `returns.manage` and `refund.issue`. Another store's return, or a mailed one, answers 404 to store staff.
- Customer returns: another customer's return or order answers 404, never 403.
- Dashboard work row: "Returns in progress" (requested, approved or received) replaces "Refunds in the period", which stays in the refunds report (now with "Returned items" and "Cancelled items" reasons). A new "Returns and exchanges" report gives, per reason, returns, exchanges, units, rejected and refunded, with the return rate (units returned ÷ units sold in the period).

## D79. Block & Sole Rewards: ledger, earning, spending, levels, bonuses, expiry (Phase 12)
- Owner's choices: points pay in whole steps of 1,000 points = $5, at most 50% of the items after offers, applied before delivery and tax; points expire after 12 months with no earning or spending; the level follows spend in the last 12 months and can drop; bonuses 500 on email confirmation, 1,000 in the birthday month, 100 per review of a product the customer bought (at most 5 a month); delivered guest orders from the last 12 months join the account when its email is confirmed; staff adjust points with a reason; one phase. All numbers are settings in the Rewards group (`rewards.*`); level spend must rise from level to level.
- Only accounts with the CUSTOMER role take part (staff get no points; the customer endpoints answer 403 and the admin panel 404 for them).
- One append-only ledger (`loyalty_transaction`, trigger blocks UPDATE and DELETE) and a balance row (`loyalty_account`). Every change goes through `RewardsService.post`: it locks the account row, inserts the ledger row (unique keys make repeats a no-op: one EARN per order, one SIGNUP per account, one `ref` per account for reviews and birthdays) and updates the balance, which can never go below 0. Two checkouts spending the same points at once: one wins, the other gets `CHECKOUT_CHANGED`.
- Earning: on DELIVERED or COLLECTED, points per $1 of the level at that moment × the items after all discounts (points included), rounded down; tax and delivery earn nothing; $0 exchange orders earn nothing. The EARN row carries the spend that counts for the level.
- Refunds: `refunded(order)` settles to the order's refunded share each time (idempotent): that share of the points earned and of the spend is taken back (clamped to the balance), and the same share of the points spent is given back. Unpaid cancel or expiry gives every held point back; a payment that arrives after that takes them again, or cancels and refunds the order if the balance no longer covers them.
- Spending: the bag stores the points asked for (`cart.reward_points`); the price calculator takes whole steps within the balance and the cap, spreads the discount over the lines after the promotion and the coupon (so refunds per item stay right), and judges free delivery on the items before points. The order keeps `reward_points` and `reward_discount`; the invoice shows a "Rewards" line.
- Expiry and birthdays run in `RewardsJob` (hourly; birthdays once a year per account, from the 1st of the month, for confirmed active accounts with a date of birth). Review points stay when a review is later hidden or deleted; a second review of the same product earns nothing.
- Account deletion (Phase 15) must anonymise rather than delete: the ledger references the account with ON DELETE RESTRICT.

## D80. Member offers, early sale access, level delivery (Phase 12)
- Promotions and codes have an optional minimum level (`min_level`): only members at that level or higher get them; a code with a level also needs sign-in and otherwise shows "This code is for a higher Block & Sole Rewards level." (`LEVEL_REQUIRED`).
- Early sale access: a promotion can open early (`early_starts_at`, before `starts_at`) for a level and up (`early_level`); both or neither. Early release access waits for Releases (Phase 13) and is not shown anywhere yet.
- Level delivery, on any order size (owner's choice): Street Member and up get free standard delivery, Elite Collector free standard and express. The bag and checkout say "Free (Rewards)" when the level made it free. Pickup is always free.
- Staff with `customer.manage` add or remove up to 10,000 points at a time with a reason (plain text, shown to the customer); never below 0; audited as `rewards.adjust`.
- Storefront: `/rewards` explains the program to everyone; `/account/rewards` shows level, points, spend, the block grid (24 blocks to the top level, level starts marked), expiry, a birthday reminder and history. A REWARDS homepage section (admin can edit or hide it) invites shoppers; members go to their points.


## D81. Releases: one record per colourway, opened by the server clock (Phase 13a)
- Owner's choice: a release is its own record per colourway (`product_release`, one per colourway), not just the product's `release_at`. It holds the release time, a state staff set (SCHEDULED, DELAYED, CANCELLED), the purchase limit, the members-only switch, an optional Elite window and a note customers read. Colourways of one product can release on different dates. The expected price is the colourway's price (no separate field).
- Customers see a status worked out at read time: Upcoming (scheduled, time not reached), Available (time reached, stock left), Sold Out (time reached, no stock), Delayed, Cancelled.
- The API decides with the injected `Clock`: adding to the bag, changing a bag line, the checkout summary and placing the order (payment start) all refuse a release before its time (`RELEASE_CLOSED`, 409, "This release opens …"). Bag lines show NOT_RELEASED, MEMBERS_ONLY or OVER_LIMIT and block checkout until fixed. The product page counts down with the server's time (`serverTime`), so a wrong device clock never shows the wrong count, and refreshes itself at zero.
- A COMING_SOON product opens automatically (status to ACTIVE) when its `release_at` passes or one of its scheduled releases (or the Elite window) opens: `ReleaseService.openDue()`, run by `ReleaseJob` every 15 seconds and before each bag add. Hand publishing (D49) still works.
- The "coming-soon" collection (`/releases` list source, homepage UPCOMING rail) now also holds products with an upcoming or delayed colourway release; their cards show the colourway's release date and a short countdown.
- D37 now applies: a colourway with a release record (any state) is a release for pricing, so coupons and promotions skip it unless "Include releases" is on.

## D82. Notify me: signed-in customers, release and restock emails (Phase 13a)
- Owner's choice: reminders for signed-in customers only (`wishlist.manage`, so not staff-only accounts); a visitor who taps Notify me signs in and comes back with the reminder set (`?notify=release|restock`). Email only for now (in-app later, Phase 14).
- Two kinds (`stock_alert`): RELEASE per colourway (while upcoming or delayed) and RESTOCK per size (only while that size is sold out). One of each per customer and target, at most 100 waiting; rate limit 60 changes an hour. `/account/reminders` lists and removes them.
- `ReleaseJob` sends due reminders through the outbox once each (`sent_at`, rows locked with SKIP LOCKED): "Out now" when the release opens for that customer (Elite members get "Early access" at their window), "Back in stock" when the size has stock again on a live product. Delay, new date and cancellation email everyone still waiting; a cancelled release's reminders are closed.

## D83. Purchase limits per release (Phase 13a)
- Owner's choice: the limit is set per release (1 to 10, default 1) and covers all sizes together. Paid and pending orders count (not cancelled or expired), matched by account, by email (SHA-256 of the lower-cased address) or by delivery address (SHA-256 of the normalised first line and postal code): a second account shipping to the same address is still refused. Nothing readable is stored for the address.
- Checked in the bag (account and account email) and again when the order is placed (`ReleaseService.claim`, inside the order transaction): the release rows are locked in id order, the count is read again and `release_purchase` rows are written, so two checkouts at the same moment cannot both pass. Refusal: `PURCHASE_LIMIT` (409) "This release is limited to N pair(s) per customer, and you already have M."
- Pickup orders count by account and email (the store address is not the customer's).

## D84. Elite Collector early release access (Phase 13a, closes D80's deferral)
- Owner's choice: an early buying window on releases, not extra draw weight (draws keep equal odds, 13b). Elite members can buy a set number of minutes before the release time: store setting `rewards.elite-early-release-minutes` (default 30, 0 turns it off), overridden per release (`early_minutes`, 0 to 1,440). The level is read from Rewards at each check, so it is enforced by the server like the release time.
- Shown on the product page (Elite tag and "Elite Collectors can buy from …") and in the Elite Collector benefits on the rewards pages.

## D85. Members-only releases (Phase 13a)
- Owner's choice: a per-release switch, on by default. Members-only releases need a signed-in account with a confirmed email to add to the bag and to check out (`MEMBERS_ONLY`, 403). Guests see "Sign in to buy"; unconfirmed members are asked to confirm their email.

## D86. Release management (Phase 13a)
- Admin → Catalogue → Releases (`product.manage`): list by Upcoming, Released, Cancelled or All with search; schedule a release for a colourway of a draft, coming-soon or live product that has none; edit the time (not once sales or the Elite window opened), limit, members-only and Elite minutes; delay (before opening), reschedule (save a new time on a delayed release), cancel (cannot be undone) with a note customers read; delete only before anyone ordered it as a release. Every change is audited (`release.create`, `release.update`, `release.reschedule`, `release.delay`, `release.cancel`, `release.delete`) and uses the row version.
- The list shows how many reminders wait and how many pairs were ordered. Draws came in 13b (D87–D91).

## D87. Draws: entries, one random draw, equal odds (Phase 13b)
- A release sells first come (13a) or by draw (`product_release.method` FIRST_COME or DRAW). A draw has an entry window: `entry_opens_at` (at least 15 minutes before) until the release time. Staff set both; the method and times lock once entries open.
- Entering: a signed-in customer account (`wishlist.manage`, so not staff) with a confirmed email, not already at the purchase limit, picks one size. One entry per account and release (`draw_entry` unique), changeable or withdrawn until entries close; withdrawing keeps the row and entering again reuses it. Rate limit `release-draw`, 20 changes an hour per account. Emails: entered, size changed.
- The draw runs once at the release time (`ReleaseJob`, every 15 s) or when staff press "Run draw" after it. It locks the release row: a second run, at the same moment or later, sees `drawn_at` and changes nothing (Testcontainers test "draw run twice"). For each size the entries are put in a uniformly random order with `Collections.shuffle(..., SecureRandom)`: every entry for that size has the same chance, and no level, entry time or staff choice changes it. The first places get a pair while that size has stock; the rest form the waitlist in the same order. No early window for draws (D84 applies only to first-come).
- While a draw runs (entries open, then until it closes) nothing of that colourway sells first-come: bag, checkout and order placing refuse it (`RELEASE_CLOSED`, bag state `DRAW_ONLY`; a size with every pair held reads `OUT_OF_STOCK`) except a winner's own held pair.

## D88. Winners pay through the bag within 24 hours (Phase 13b)
- Owner's choice: winning puts the held pair in the winner's bag and they check out as usual (other items can join the order). The pair is held with a stock reservation `DRAW-<entry>` for 24 hours (`pay_by`, plus an hour of margin so the draw job, not the general expiry, settles it). Bag and checkout count that held pair as available to its owner only.
- Placing the order moves the hold into the order's own reservation (`StockService.transfer`), so the pair is never held twice; payment marks the entry PURCHASED. An order cancelled or expired unpaid gives the hold back for the rest of the 24 hours. Late payments follow the existing late-payment rules.

## D89. Waitlist and closing (Phase 13b)
- Owner's choices: one offer at a time, 24 hours each, in the draw's random order; pairs left after the waitlist sell first-come (purchase limit still applies). Entries can be withdrawn or change size until the draw runs.
- The draw job settles open draws every 15 s: holds past `pay_by` with no order waiting for payment become EXPIRED (emailed, reservation released); free pairs of a size go to the next waitlist entries (OFFERED, emailed, held 24 hours); when no hold is left, everyone still waiting is NOT_SELECTED (emailed), `draw_closed_at` is set and the colourway sells first-come. Restock emails wait until the draw closes.
- Cancelling a release cancels its draw: holds are released, open entries become NOT_SELECTED and are emailed; orders already placed are not changed. A release with entries cannot be deleted.

## D90. Draw reminders and rules (Phase 13b)
- "Notify me" on a draw emails when entries open ("Draw open"), once, instead of at the release time.
- The rules are published at `/help/draws` ("Release draw rules", footer HELP link "Draw rules"), an original draft flagged "needs legal review" like the other policy pages.

## D91. Draw audit trail for staff (Phase 13b)
- `draw_event` is append-only (an update trigger refuses changes): ENTERED, CHANGED, WITHDRAWN, DRAWN, WON, WAITLISTED, OFFERED, PURCHASED, EXPIRED, NOT_SELECTED, CLOSED with time, detail and the staff member for a manual run. A manual run is also audited as `release.draw`.
- Admin → Releases shows the method and draw stage; the draw drawer lists entries and results per size and the trail (entrants as first name and initial). There is no control to choose, add or remove a winner.

## D92. Phase 14 built as one phase (owner's choice)
Store locator, support tickets, in-app notifications and notification preferences are built and tested together, then reported once (the 14a/14b split was offered and declined).

## D93. Store locator without a map provider (Phase 14)
- Owner's choice: list only. Stores are searched by city, province or postal code (the first three characters of a Canadian postal code, the forward sortation area, match stores in that area; otherwise the city list is shown). Each store has a "Directions" link that opens its address in the visitor's own map app (a plain maps URL with the address; nothing is loaded from a map provider on our pages).
- The map sits behind a `StoreMap` interface on the frontend with one implementation that renders nothing; a provider can be added later with a key, and the list stays fully usable without one.
- Hours are shown in each store's own time zone; a holiday-hours entry for a date wins over the weekly hours.

## D94. Who can open support tickets (Phase 14)
- Owner's choice: signed-in customers from their account, and guests through the contact form. A guest ticket is tied to the email given; the guest gets a private link (a random token in the URL fragment, only its SHA-256 stored, like D28) that opens that ticket only, and every reply is emailed. A guest link never shows another ticket. If a signed-in customer uses the contact form the ticket goes to their account.

## D95. Support attachments: images only, private (Phase 14)
- Owner's choice: JPG, PNG and WebP, checked by contents (not the extension, no SVG), up to 3 files of 5 MB per message, location metadata removed by re-encoding. Files are stored in private storage (never on a public URL) and served only through the API to the ticket owner (or the guest link holder) and to staff with `support.manage`.

## D96. Ticket categories and priority (Phase 14)
- Owner's choice: fixed categories Order, Payment, Shipping, Returns and exchanges, Product and sizing, Account, Other. Priority (Low, Normal, High, Urgent) is set by staff; each category gives a starting priority (Payment High; Order, Shipping, Returns and exchanges Normal; Product and sizing, Account, Other Low). Customers do not choose priority.

## D97. Who handles tickets (Phase 14)
- Owner's choice: staff with `support.manage` answer tickets. STAFF and ADMIN already had it (V4); V20 adds ORDER_MANAGER. Customers have `support.use`. Everyone with `support.manage` sees every ticket (store staff included); the inbox can filter by store (a ticket is tied to a store when it is about a pickup order or the customer picks one). Staff can assign a ticket to a staff member. Every staff change is audited.

## D98. Ticket statuses (Phase 14)
- Owner's choice: OPEN → WAITING_ON_CUSTOMER (after a staff reply) → WAITING_ON_US (after a customer reply) → RESOLVED → CLOSED. A resolved ticket closes by itself after 14 days; a customer reply to a resolved ticket reopens it (WAITING_ON_US). A closed ticket takes no new messages; the customer opens a new one. Every change is in the ticket history.

## D99. In-app notifications (Phase 14)
- Owner's choice: a bell in the header for signed-in customers with order updates, ticket replies, release reminders and draw results; read and unread; kept 90 days (removed by the hourly support job). They are created next to the matching service emails, never instead of them.

## D100. Notification preferences (Phase 14, moves this item out of D30)
- Owner's choice: an account page (`/account/notifications/settings`) with an in-app switch for each topic (orders, support tickets, release reminders, draw results) and an email switch where the email is optional. Only release reminders (Notify me, early access, back in stock) are optional emails. Account, security, order, payment, support and draw emails are always sent: a draw email can carry a pay-by deadline, and a support reply is the answer the customer asked for. Download my data and delete account stay in Phase 16 (D30).

## D101. Marketing consent: where and how (Phase 15)
- Owner's choice: people opt in from the footer sign-up (guests too), the account's notification settings, an unticked box at registration and an unticked box at checkout. Nothing is ever pre-ticked.
- A guest or footer sign-up is a `subscriber` waiting for confirmation: a single-use link (7 days, SHA-256 hash stored, token in the URL fragment) confirms it. Signed-in customers count as confirmed once their account email is verified. Until then nothing is sent.
- Every grant, confirmation and withdrawal is written to an append-only `consent_event` with its time and source (FOOTER, ACCOUNT, REGISTRATION, CHECKOUT, EMAIL_LINK, ADMIN). The current state lives in `subscriber_topic`.
- A subscriber linked to an account is emailed at the account's current address. A footer sign-up with an address that already has an account is linked to that account when the account opts in.
- Footer sign-ups: 5 an hour per IP and per address; the answer is the same whether or not the address was already subscribed.

## D102. Topics and unsubscribe (Phase 15)
- Owner's choice: three topics: News and offers (`NEWS`: newsletter and campaigns), Release news (`RELEASES`: release campaigns), Price drops on wishlist items (`PRICE_DROPS`). Each is switched on or off on its own.
- Every marketing email shows the sender (store name, mailing address and contact email from Settings) and a one-click unsubscribe link for its topic, with a link to leave all topics. The email also carries `List-Unsubscribe` and `List-Unsubscribe-Post: List-Unsubscribe=One-Click` (RFC 8058), so mail apps can unsubscribe with one POST.
- Unsubscribe links carry a random key (the subscriber's, or the campaign recipient's), not the email address. These keys are stored as they are, because every email has to rebuild them; they only allow unsubscribing.

## D103. Campaign audiences (Phase 15)
- Owner's choice: a campaign goes to the confirmed subscribers of its topic, narrowed by any of: province (the default address of the account, otherwise the delivery province of the latest paid order), rewards level (worked out as for pricing, D79), bought in the last N days, never bought, bought a given brand (any paid order). Guests without orders match only filters they can meet (topic, never bought).
- The editor shows how many people match before sending. The audience is fixed when sending starts (one `campaign_recipient` row each).

## D104. Campaign content (Phase 15)
- Owner's choice: ordered blocks: heading, text, image from the photo library (with alt text), button to a store page (paths starting with `/` only), and products (1 to 4 colours picked from the catalogue; live name, price and image when rendered). At most 30 blocks. Plain text only (no HTML from staff); everything is escaped and rendered with the branded template, with a plain-text copy.
- Preview shows the email as it will be sent (in a sandboxed frame). A test send goes only to the signed-in staff member's own address, marked "[Test]", 10 an hour.

## D105. Results without tracking pixels (Phase 15)
- Owner's choice: counts for recipients, sent, failed, skipped (consent withdrawn before their turn), unsubscribed from the campaign's links, people who clicked and total clicks, and orders and merchandise sales within 7 days of someone's first click (paid orders on the same account or email, not cancelled; merchandise = subtotal minus discounts). No open tracking.
- Links go through `/api/v1/email/c/{recipientKey}/{linkId}`, which counts the click and redirects to the stored store page. Only links saved with the campaign can be followed, so it cannot redirect anywhere else.
- The Reports area gets a Campaigns report (campaigns that started sending in the date range, with the same numbers and CSV).

## D106. Price-drop digest (Phase 15)
- Owner's choice: once a day (from 10:00 store time), people subscribed to Price drops get one email listing wishlist items whose price is now below the price when they saved them (or when they were last told). Each item is told once per drop. Back in stock stays the Phase 13 Notify me reminder (D82).
- Wishlist items remember the price when saved (`seen_price`); after a digest it becomes the new price. A price that goes up is not remembered, so a later drop is measured from the lower price.

## D107. Scheduling and sending speed (Phase 15)
- Owner's choice: send now, or at a date and time in the store time zone. A campaign job runs every minute and queues up to 300 emails a minute into the outbox, checking consent again for each person just before queuing (anyone who left is skipped). Marketing email waits behind service email in the outbox (lower priority).
- States: DRAFT → SCHEDULED → SENDING ⇄ PAUSED → SENT, or CANCELLED before it finishes. Only drafts and scheduled campaigns can be edited. Every change of state is audited. `campaign.manage` (administrators) is needed.

## D108. Account deletion stays in Phase 16 (Phase 15)
- Owner's choice: download my data and delete account stay in Phase 16 with the privacy and security work. Deleting an account will also delete its subscriber rows; consent events keep only the email's hash.

## D109. Phase 16 in two parts (Phase 16)
- Owner's choice: 16a is French plus "download my data" and "delete account"; 16b is the security pass, performance, SEO and the full end-to-end run. The owner reviews and says "next" between them.

## D110. French for customers, at /fr/ addresses (Phase 16a)
- Owner's choice: everything customers see is in Canadian French (fr-CA): storefront, account, checkout, every customer email, help pages, FAQ, policies, homepage text and footer. The staff admin stays English only.
- French pages live under `/fr/` (for example `/fr/products/…`); English keeps today's addresses. A switch in the header and footer moves to the same page in the other language; links inside a page stay in its language. Nobody is redirected by browser language.
- The language is saved on the account (`app_user.locale`) when a signed-in person switches, and on each order and support ticket, so emails go out in the person's language (guests: the language of the page they used). Marketing email uses the subscriber's language.
- Prices, dates and numbers use French formats on French pages ("1 234,50 $", "20 déc. 2026").

## D111. French text drafted by Claude, reviewed by the owner (Phase 16a)
- Owner's choice: Claude drafts the French for every string, email and content page. French policy pages carry the same "needs legal review" mark as the English ones. PROGRESS lists what a French speaker should check before launch.

## D112. French database content (Phase 16a)
- Content written in the admin (homepage sections, FAQ, footer links, policy pages, help text, product descriptions) gets optional French fields next to the English ones. An empty French field falls back to the English text, marked `lang="en"` for screen readers. Brand and product names are not translated.

## D113. Deleting an account (Phase 16a)
- Owner's choice: deletion happens at once after the person re-enters their password and types DELETE. Sign-in, sessions, addresses, wishlist, reminders, draw entries not yet run, notifications, marketing subscriptions (subscriber rows), points balance and profile go. Reviews stay, shown as "Former customer".
- Orders, invoices, refunds, returns and gift card ledgers are kept for tax records (7 years in Canada) with name, email, phone and address replaced by placeholders. Consent events and the rewards ledger keep only a hash of the email or no link to a person (D79, D108).
- Not allowed while an order is unpaid, being prepared, shipped but not delivered, or a return is open; the page says what to wait for. Staff accounts cannot delete themselves (an administrator disables them). The audit log records `account.delete` without personal details.

## D114. Download my data (Phase 16a)
- Owner's choice: a button on the account page downloads one JSON file at once: profile, addresses, orders, returns, reviews, wishlist, reminders, points history, support tickets (without staff notes), notification and marketing choices, consent history. It asks for the password again and is limited to 3 an hour. Payment card data is never held, so it is not included.

## D115. SEO: the server fills in page tags (Phase 16b)
- Owner's choice: for product, list, brand and content addresses (English and French) the server returns the page shell with the title, description, canonical, hreflang and product structured data already in it, so crawlers and link previews that do not run JavaScript see them. Plus `sitemap.xml`, `robots.txt` and redirects from old brand and category slugs (D48). The storefront stays client-rendered (replaces the open question in "SEO limits of client-side rendering").

## D116. Passwords stay on BCrypt (Phase 16)
- Owner's choice: keep BCrypt (cost 12); the spec allows BCrypt or Argon2id and moving would need a new library. Replaces the "Argon2id later" part of D25.

## D117. Which language each French thing follows (Phase 16a)
- Pages and API answers follow the page's address (`/fr/…` sends `Accept-Language: fr-CA`); caches are kept per language. Emails follow the saved language: the account's (`app_user.locale`, set by the header or footer switch), else the order's, ticket's or subscriber's (the page they used). Invoices follow the page they are downloaded from, so a French customer can still get an English copy for an English-speaking accountant.
- French policy pages show only when both the French title and body are filled in, so a page never mixes languages. Homepage sections, FAQ entries, footer links and category names fall back field by field, and the fallback is marked `lang="en"`.
- Still English on French pages, for now: brand descriptions, product materials and spec values, and the text staff write in campaign emails (campaign headers, footers and product prices are French). The owner can ask for French fields on these later.
- The delete confirmation word stays DELETE for the server; the French page asks for SUPPRIMER and sends DELETE.

## D118. Consent history stays append-only, with one exception (Phase 16a)
- Deleting an account may cut a consent event's link to the subscriber and replace its address with `sha256:` and the hash. The database trigger refuses every other change, as before (D101, D108, D113).

## D119. Content Security Policy: an allow-list (Phase 16b)
- Owner's choice: only the shop's own scripts and Stripe's (`js.stripe.com` for scripts and frames, `api.stripe.com` for requests, `hooks.stripe.com` for 3-D Secure frames); no inline scripts; images from the shop and Cloudinary. The same policy comes from nginx (the site) and the API. Nonces were not chosen: they would mean rewriting `index.html` on every request.

## D120. Dependency checks without new tools (Phase 16b)
- Owner's choice: `npm audit` for the frontend (it sends the package list to the npm registry; nothing is installed) and a hand review of backend libraries against the set Spring Boot manages. The OWASP dependency-check plugin was not added (large download and an NVD key).

## D121. Main bundle under 500 kB (Phase 16b)
- Owner's choice: split rarely used routes and large libraries into their own chunks until Vite's 500 kB warning goes away. Pages people open first (home, lists, product, bag) stay in the first load.

## D122. Speed measured in Playwright (Phase 16b)
- Owner's choice: LCP, INP and CLS measured in the Playwright browser with a phone screen, a slowed CPU (4×) and a slow 4G network, on home, list, product, bag and checkout. No Lighthouse install. Results go in PROGRESS.

## D123. How the page tags are filled in (Phase 16b)
- `index.html` has a server-side include: nginx asks the API (`GET /api/v1/seo/head?path=…`, internal, without the visitor's cookies, 1 s connect and 2 s read timeouts) and puts the answer in the head; if the API does not answer, the default title stays. nginx also sets `<html lang>` from the address. `vite` and `vite preview` do the same locally (`frontend/seo-head.ts`).
- Titles match what each page sets once it has loaded ("Page | Block & Sole"). Category titles come from one shared rule (`ProductListService.categoryTitle`). Private pages (account, checkout, bag, sign-in, links from emails, search, admin) get `noindex` and are listed in `robots.txt`.
- The language comes from the address (`/fr/…`), never from the browser, so crawlers always get the same answer. Product data uses the first colour's photo and every colour as an offer (price in CAD, in stock, sold out or pre-order), plus the published review average.
- Old slugs: a database trigger keeps every old product and brand slug and category path (`slug_redirect`, V24), whichever way it changes (including sub-categories that follow their department). A live item with the same address always wins; chains of renames lead to the newest address.
- The tags the server added are removed once the visitor moves to another page (they describe the first address only).

## D124. Security headers, logs and client addresses (Phase 16b)
- The site's headers are written once (`frontend/security-headers.ts`) and generated into `nginx-security-headers.conf`, which every nginx location includes (a location with its own `add_header` would otherwise drop them); a test keeps the two in step. HSTS is sent always; browsers ignore it over plain HTTP.
- API answers carry `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'` (they are data, never pages), plus frame, referrer and permissions headers.
- Client addresses for rate limits: `server.forward-headers-strategy: native`, so `X-Forwarded-For` counts only when it comes from a private-network proxy (nginx). Before, any visitor could send the header and pick their own address. If the load balancer is not on a private network, Phase 17 lists it in `server.tomcat.remoteip.internal-proxies`.
- Error text from mail servers and the database is masked before it is logged or saved (`LogSafe`: email addresses and the values in "Key (…)=(…)" messages).
- Checked and unchanged: rate limits cover sign-in, password reset, coupons, gift card balance and redemption, order tracking, draws and the contact form; another customer's orders, addresses, returns and tickets answer 404 (tests in each module); signing in gives a new session id (`SecurityHardeningTest`); uploads keep the Phase 7 and 14 checks (JPEG, PNG or WebP told from the bytes, size, pixel and count limits, a full decode, and metadata such as GPS removed).
- Dependencies: `npm audit` found nothing. Everything else in the backend comes from Spring Boot 3.5.16's managed set; the four libraries outside it (Stripe 34.2.0, PDFBox 3.0.8, TwelveMonkeys 3.15.3, springdoc 2.10.2) were reviewed by version only, not against an advisory database (D120), so Phase 17 should re-check them before launch. API docs stay off outside the dev profile; of the actuator only health answers (metrics and Prometheus are refused until Phase 17 sets up scraping), and nginx does not pass `/actuator` on.

## D125. Speed work (Phase 16b)
- Layout shifts: the main area is at least a screen tall, so the footer waits below the fold while a page loads; the product page's placeholder has the same boxes as the loaded page; fresh page loads restore their own scroll position, not the previous page's (React Router keyed every fresh load "default").
- First load: `public/early.js` (outside the bundle, `async`) asks for the one answer the page's main content waits for (home content, the category's first page or the product) as soon as the page arrives; `api()` uses it once. Only one request, because a browser opens at most six connections per site over HTTP/1.1 and more would hold up the app's code. The product and bag pages are in the first download (D121). Preloading the fonts was tried and made things slower on slow 4G (fonts compete with the code), so it was left out.
- nginx compresses code, styles and API answers (about a third of the size). A Redis outage now costs one 2 s timeout, then caches and rate limits skip Redis for 30 s (`RedisBreaker`) instead of waiting on every call.
- Not done, for Phase 17 or later: HTTP/2 and Brotli at the load balancer, and server rendering if first-visit LCP on slow phones must reach 2.5 s (see PROGRESS for the numbers).

## D126. Hosting: one server in Montreal (Phase 17)
- Owner's choice: one AWS Lightsail server in Montreal running Docker Compose. Compared with DigitalOcean Toronto (blocks the usual mail ports) and a managed platform (less upkeep, higher cost, and uploads would have to move off local disk). One server means a short outage when it restarts or fails; D129 covers the data.

## D127. HTTPS: Caddy in front of nginx (Phase 17)
- Owner's choice: Caddy gets and renews the certificates and speaks HTTP/2; nginx stays behind it for the page tags (D123) and serves Brotli files made at build time. Compared with nginx alone, which would need certificate renewal looked after separately.

## D128. Email: Amazon SES in Montreal (Phase 17)
- Owner's choice, over Postmark (simpler set-up, higher price). AWS has to approve the account before it can email real customers.

## D129. Backups: hourly, encrypted, away from the server (Phase 17)
- Owner's choice: database and uploaded files every hour to a separate S3 bucket in Montreal; 24 hourly, 30 daily and 3 monthly copies. Compared with nightly (up to a day of orders lost) and server snapshots only (lost with the account). A deleted account's data can stay in backups for up to about three months: the privacy page should say so.

## D130. Releases: images built by GitHub (Phase 17)
- Owner's choice: GitHub Actions builds versioned private images and the server pulls them; rolling back means starting the previous version. Database migrations only go forward, so each one must keep working with the previous version of the app, or a backup is restored.

## D131. Spring Boot 4.2.1 before launch (Phase 17a)
- Owner's choice, replacing D1. Free support for 3.5 ended on 2026-06-30 and for 4.0 ends on 2026-12-31; 4.1 runs to 2027-07-31 and 4.2 to 2027-12-31. springdoc 3.3.0 is built against Boot 4.2, so 4.1 is not needed as a fallback. Compared with upgrading after launch (opening on unpatched software) and paid 3.5 support.
- What the upgrade changed on purpose or had to put back:
  - **Cached pages:** cache writes and clears are now allowed to happen "later" by default. Our test saw an old value straight after a change, so a new price could have shown late. The cache is set to write immediately, as before.
  - **Session cookie:** defined in code. The settings in `application.yml` are ignored outside Spring Boot's own web server, which gave a cookie that scripts could read in tests. The real server was not affected.
  - **Requests:** a yes/no or number left out still counts as no or 0 (`fail-on-null-for-primitives: false`).
  - **Errors:** `instance` (the request path, documented in api.md) is filled by `ProblemInstanceAdvice`; Spring stopped doing it.
- Accepted differences: a request with extra text after its JSON is refused (400); error fields come in another order; answers have no `Vary: Origin` header while no other site is allowed; the text `title` of 422 and 413 errors follows the current HTTP names. Clients use `code`.
- Sessions made by 3.5 still work, so the upgrade signs nobody out.

## D132. Production refuses unsafe settings (Phase 17b)
- The `prod` profile is the image's default. `ProductionGuard` runs before anything connects and stops the start when demo data is on, the two-step key is missing, public or the wrong length, cookies are not HTTPS-only, the address is not `https://`, a database or Redis password is empty, or Stripe keys are incomplete or mix test and live. The message names the environment variable, never its value.
- `DemoAccountGuard` also refuses a database with demo accounts. Only accounts with a confirmed email count: otherwise a stranger could sign up as `demo.x@blockandsole.test` and stop the next restart.
- Starting without Stripe keys, with Stripe test keys or without mail encryption is allowed, with a warning in the log.
- Email needs an encrypted connection (`MAIL_TLS`, on unless switched off for the local Mailpit) and gives up on a silent server after 5 seconds; before, one could have held up every other email.
- Only the health check is open; metrics stay closed until something collects them.

## D133. The first administrator and the first categories (Phase 17b)
- A command on the server invites the first administrator (`--app.setup.admin-email`, `-first-name`, `-last-name`; docs/setup.md). It works only while there is no active administrator, so it cannot be used later to take the shop over. Run again with another address, it cancels the earlier invitation: a mistyped address must not stay a way in. It never turns a customer account into an administrator.
- It also adds the 88 standard categories in both languages (owner's choice A): the menu and the homepage tiles look for their web names. Existing categories are never changed.

## D134. Redis is kept on disk in production (Phase 17b)
- Owner's choice B: a server restart keeps people signed in. Redis writes every second to its own volume, needs a password, and may use 200 MB; when full, it drops the temporary entries that have gone unused longest. PostgreSQL stays the only source of truth for orders, stock and points.

## D135. Going live with a change (Phase 17b)
- Owner's choice C: a tag such as `v1.0.1` runs every check and stores two private images at GitHub; `./deploy/update.sh v1.0.1` on the server switches to them. A version is never replaced. GitHub Actions are pinned by commit, base images by version and digest.
- An update takes the shop away for about half a minute; Caddy then shows "being updated" in both languages, and Stripe repeats its messages by itself.

## D136. Bounced email (Phase 17b)
- Owner's choice D: Amazon SES keeps its own list of addresses that bounce or complain and stops sending to them. The owner looks at the numbers weekly. The shop itself does not react to bounces yet.

## D137. How production is closed off (Phase 17b)
- Only Caddy opens ports. PostgreSQL and Redis sit on a network without internet access; every container runs without extra privileges and with a read-only file system, and all but Caddy without root.
- Scripts and styles are compressed with Brotli at build time by Node itself, so nginx needs no add-on. nginx looks the backend up again every few seconds, so an update of one does not need a restart of the other. It asks again after 2 seconds when there is no answer; its default of 30 kept the shop away about 20 seconds longer at every full start.
- nginx's log holds the path without what follows "?", which can contain an email address or a token, and hides the personal key in tracked email links. nginx's own error lines contain the full address, so only its most serious ones are kept.
- Uploads: nginx allowed 1 MB until now (its default), so larger product photos and support images would have failed in the containers. It now allows what the API allows.

## D138. How backups are made and guarded (Phase 17c)
- restic encrypts on the server and stores only what changed. One copy holds the database and both upload folders, the database first, so every file it mentions is in the same copy. The database file is read back completely before it counts, and is deleted from the server afterwards.
- Everything from the last 24 hours is kept as well as D129's 24 hourly, 30 daily and 3 monthly copies. With the hourly rule alone, a second backup in the same hour removed the first, which could be the copy made just before an update.
- Owner's choice A: S3 keeps deleted and overwritten files for 30 more days, and the server's key may not remove those. Otherwise whoever takes over the server could erase every backup.
- Owner's choice B: Healthchecks.io emails when the hourly signal stops. The signal goes out only after a complete copy. It holds no shop data.
- An update makes a backup first and stops if that fails. No copy is kept outside AWS.

## D139. After a restore, nothing is sent until a person says so (Phase 17c)
- A copy still holds the emails, refunds and campaigns that were waiting when it was made. They have probably been sent since, and Stripe recognises a repeated refund only for about a day. So `deploy/restore.sh` holds each one, pauses campaigns that were being sent, turns scheduled ones back into drafts, and starts the shop with background work and email off (`SHOP_BACKGROUND_WORK=false`). The owner compares with Stripe, decides on each refund, then runs `resume`.
- Background work is off as a whole because it would also expire orders that were paid after the copy, and draw winners a second time. The switch is not saved: the next normal start turns it on, so it cannot be forgotten for long. The held refunds stay held either way.
- The copy is prepared in a second database beside the running shop and swapped in at the end; the old database is kept until `cleanup`. Uploads are added or repaired, never removed.

## D140. Which review findings stop the opening (Phase 17c)
- Owner's choice C: C1–C3 and the findings about payments, refunds, prices and stock (I1–I21) must be fixed before the first real order; the rest soon after. The list is in docs/launch-checklist.md.

## D141. The privacy page mentions backups (Phase 17c)
- Owner's choice D: both languages say that deleted data can stay in encrypted backups for up to about four months (3 monthly copies, the weekly clean-up and the 30 days of D138). V25 adds it only to unedited text that no lawyer has reviewed yet; the page keeps its "needs legal review" mark.

## D142. The three critical review findings (2026-12-22)
- **Payments (C1).** A Stripe event is recorded in `payment_event` only after it was fully processed, so a delivery that failed halfway is processed when Stripe repeats it. No migration was needed. Two deliveries at the same moment may both be processed: the row locks make the second one change nothing.
- When Stripe refuses to cancel the payment of an expired or cancelled order because the customer has paid, the order is settled as a late payment: confirmed if the stock is still there, otherwise refunded. A payment that is still processing is left to its webhook.
- Every 15 minutes `GiftCardPurchaseJob` asks Stripe about unpaid gift card purchases of the last three days, at most 50 a run, picked at random so abandoned ones cannot block the rest. It stops with the other background work (`app.jobs.enabled=false`).
- Found on the way: the gift card confirmation page answered with an error when the buyer came back before the webhook, because the card was issued outside a transaction. Fixed.
- **Draws (C2).** Only held pairs whose size is on the order move into it. A pair the winner is not buying now stays held until its 24 hours end.
- **Accounts (C3).** A password reset, a password change and a confirmed email change each cancel every open reset link and email-change link of that account.

## D143. Refunds and double charges: review findings I2 to I9 and I16 (2026-12-22)
- **Refund sweep (I2).** The minute job also refunds CANCELLED orders that still hold a payment, not only EXPIRED ones.
- **Checking out again (I3, I4).** A checkout key belongs to one set of details (`details_hash`). The same key with other details is refused (409 `CHECKOUT_CHANGED`); the pages take a new key when the details or the bag change, and keep it for a plain retry. The same rule holds for gift card purchases.
- A new checkout replaces the customer's earlier unpaid order: it is cancelled without an email, marked `replaced` and left out of order lists, so it no longer holds their last pair, release limit, coupon, points, gift card or draw pair. Stripe is asked first: if the earlier order was just paid, it is confirmed and the new checkout is refused. A payment that still arrives later for a replaced order is refunded. The bag and the checkout totals already act as if that order were gone.
- **Refund amounts per line (I5).** `refund_item.amount` (V26) says what each line got back. Cancelling or returning units gives what was paid for them, less earlier refunds of those units (`RefundMath.left`): the refunded units are taken to be the next ones to go. Limit: a staff refund made without choosing items belongs to no line, so it is only limited by what is left on the order.
- **Same refund twice (I6).** Staff refunds send `refundedSoFar`, the refunded total they saw when the window opened. If the order has another total by then: 409 `STALE_VERSION`. Chosen over an idempotency key because it also stops two staff members refunding the same thing at once.
- **Amounts (I7).** A comma counts only between thousands; `1,50` is refused.
- **Cancelled units (I8)** cannot be refunded again and are not in the refund and pickup windows.
- **Failed refunds (I9).** FAILED is worked out from the outbox task, not stored. The order shows it with "Send again" (`refund.issue`, audited), and Settings lists the orders. Refunds held after a restore (D139) are not failed, so "Send again" cannot release them. A full refund that Stripe says was already made counts as done.
- **Replaced gift cards (I16).** Money going back to a card that was replaced goes to the newest card, and emails name that card.

## D144. Checkout and late payments: review findings I1 and I10 to I15 (2026-12-22)
- **Paid as the hold ends (I1).** Marking an order paid locks its stock holds while it counts them, and the expiry job skips locked holds. So a pair counted for an order is still there to sell.
- **Late payments (I10, I12).** A payment for an expired order is honoured only if the order can have back everything expiry gave up: the pair (a draw winner's own held pair first), the coupon use, room under the release limit, the gift card part and the points. If anything is gone, the order is cancelled and refunded in full, and the email says why.
- The customer ordered in time, so a code that has since ended or been turned off still counts. Its limits do not bend: someone else may have taken the last use. A release that was cancelled since is refunded.
- **Points taken again (I11).** V27 lets an order have one more REDEEM entry, with its own ref (`late:<order id>`). If that entry cannot be written, the order is not confirmed.
- **Lock order (I13).** An order's sizes are reserved in variant order, whatever their order in the bag, like every other stock change. The expiry job uses one transaction per order, so it never holds one order's stock while waiting for another's; an order that fails no longer holds up the rest.
- **Failed payments (I14).** The confirmation page says the payment failed and lets the customer pay again there (`POST /checkout/{number}/pay`): same order, same Stripe payment, same 15-minute hold. Chosen over sending them back to checkout, which would replace the order and ask for the address again. The server also learns of a decline by asking Stripe, so the page is right before the webhook arrives.

## D145. Prices and stock: review findings I17 to I21 (2026-12-22)
- **Offers are compared by what the customer pays (I17):** goods after offers plus delivery, not by the discount alone. 5% off a $100 bag would lose free delivery and cost $4.99 more, so it is not applied. A code the customer types is still applied as typed: the bag shows the delivery cost before they pay.
- **First order only (I18)** means no earlier paid order by the same account or to the same email, also as a guest. Orders cancelled before they shipped do not count. Such a code works once per customer even with no limit set, and a late payment is checked again.
- **Leftover cents (I19)** go to the last line that can take them. No line ever gets more off than it is worth, so a free item gets nothing.
- **The stock step sends the number the admin saw (I20)** (`seenOnHand`) with the new one. If a size has a different number by then, nothing is saved (`STALE_VERSION`) and the page shows the current numbers. Chosen over adding the difference silently: the admin may have just counted the shelf. The step now writes through `StockLedger`, sizes in variant order.
- **A turned-off brand (I21)** is left out of the view `colourway_listing` itself (V28), so the bag, checkout and wishlist follow the same rule as the shop pages. Orders already placed are not affected.

## D146. Quick protection: review findings I41, I42, I43 and I50 (2026-12-22)
- **Email has its own thread (I41).** The 5-second mail timeouts (17b) were not enough: all background jobs took turns on one thread, so 20 slow emails could hold up refunds and order expiry for minutes. Email now runs on `mailScheduler`; refunds and payment cancellations from the same outbox run with the other jobs. Those still take turns, so no two of them compete for the same rows.
- **One campaign per click (I43).** The campaign editor does one step at a time and stays locked until the page of the saved campaign opens. Not enforced by the server: two people may well make two campaigns with the same name.
- **Confirmed, with a test each:** nginx lets through every upload the API accepts (I42, 17b; also tried with 3 MB and 18.5 MB through the real nginx image), and a yes/no field left out counts as no (I50, 17a).

## D147. Accounts, privacy and the other Important findings: I22 to I40 and I44 to I49 (2026-12-22)
- **Ended sign-ins stay ended (I32).** `app_user.session_epoch` (V29) goes up whenever every sign-in of an account must end. Each session remembers the number it started with and is checked against it, so an old one stops working even if Redis could not delete it.
- **Staff codes (I33):** wrong two-step codes are counted in PostgreSQL as well as in Redis, so the limit holds while Redis is down.
- **Deleting an account (I35, I36)** also empties the outbox, gift card, audit and return texts that hold the person's details, and ends a newsletter sign-up made with the same address. The audit log keeps who did what and when; only the sentence with the name is replaced, which the database allows for nothing else. Old outbox rows are emptied every night.
- **Consent and support history (I40)** can no longer be deleted or truncated, also not by SQL.
- A newsletter sign-up made without an account joins the account only once its email is confirmed.
- **French messages (I31).** The code keeps throwing English. `i18n/errors.fr.txt` holds the French, looked up for requests from French pages; a test fails when a customer message has none. Chosen over message codes everywhere: one list for the French reviewer, no change to 300 throw sites.
- **Hidden reviews (I27):** a moderator's decision outlives a deleted review (`hidden_review_memory`, V30) and moves to the customer's next review of that product.
- **Photos (I34, I48).** Customers' photos have a lower pixel limit than staff photos. A sideways phone photo is turned upright and saved again instead of refused (this extends D95).
- **Store time (I23):** every date and time field in the admin is read and shown in the store's time zone, whatever the computer's.
- **Signing out (I37, I38):** the browser drops everything saved for that person, and an expired session goes to sign-in.

## D148. Minor order findings (2026-12-22)
- When a whole order is cancelled while a partial refund still waits, the last refund names its own amount, so the order of the two does not matter.
- A guest order placed moments ago goes with its visitor when they sign in, so they can finish paying and see the confirmation.
- Tax: only the newest rate of each tax counts, also when nobody gave the one before it an end date.

## D149. Minor findings on email, staff and the shop pages (2026-12-22)
- **Marketing email is checked again just before it goes out.** If the person has left since it was queued, it is deleted and the campaign shows them as skipped.
- **A paused account answers like a wrong password.** Its owner was told by email; a stranger learns nothing.
- **Staff who lost their phone and recovery codes:** another person with `staff.manage` can reset their two-step sign-in with a reason. It ends their sign-ins, is audited and emails them; the next sign-in sets it up again. Nobody can reset their own.
- **A checkout attempt that has expired** starts a new order by itself instead of locking the page. If Stripe's form cannot load, the page says so and offers another try.
- **Removing** a holiday, store photo or brand logo asks first.
- **Browser tests** clean up after every run, also a failed one (`e2e/teardown.ts`): their staff accounts are disabled and their products, brands, categories and code are not for sale. Customers and orders stay, because histories are append-only.

## D150. Last checks before opening (2026-12-22)
- **Late payments are settled one by one, in random order.** One that keeps failing is logged and tried again; it no longer stops the others.
- **New guest bags: 300 an hour per address instead of 30.** Phone companies put many customers behind one address. Checkout stays at 20 tries per 10 minutes, because each one holds stock.
- **Phone layout:** page titles use a slightly narrower cut of the same typeface below 480 px, any word wider than the screen breaks, and long button labels may take two lines.
- **Children's tax exemptions are not changed** without the accountant's answer (launch checklist, section 4).
- **Browser tests** wait at most 8 s for the network to go quiet, because Stripe's own site can keep a request open.
