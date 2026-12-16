# Decisions

Each entry: the choice, why, and what would change it. Newest last.

## D1. Spring Boot 3.5.16 now; Spring Boot 4 decision before launch
Spec requires Boot 3.5.x at its latest patch (3.5.16 on Maven Central, December 2026). Free OSS support for 3.5 ended 2026-06-30. The version is set once (`backend/pom.xml` parent), deprecated APIs are avoided, and springdoc 2.10.2 is the release built against Boot 3.5.16. **Launch checklist item:** upgrade to Boot 4 (and springdoc 3.x) or buy commercial support.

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
The storefront is a client-rendered SPA. Crawlers that do not run JavaScript see only the shell. Product structured data, titles and canonical URLs are set client-side (Phase 2 and Phase 16). If organic search matters at launch, options are prerendering product and category pages at build or deploy time, or React Router framework mode with server rendering. Decide in Phase 16.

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
