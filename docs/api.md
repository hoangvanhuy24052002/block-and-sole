# API

REST under `/api/v1`. JSON in and out. Interactive docs with the `dev` profile: http://localhost:8080/swagger-ui.html (OpenAPI JSON at `/v3/api-docs`).

## Conventions
- **Success** returns the resource directly (no envelope). Lists are paginated with a maximum page size (from Phase 2).
- **Timestamps** are UTC ISO 8601 (`2026-12-15T03:25:14Z`).
- **Money** is exact to the cent (`BigDecimal` server-side); the JSON format is fixed in Phase 5. Currency comes from `GET /site` (CAD).
- **Auth** is a session cookie (`BSSESSION`, HttpOnly). Unsafe methods (POST, PUT, PATCH, DELETE) need the `X-XSRF-TOKEN` header set to the `XSRF-TOKEN` cookie value. Any response issues the cookie.
- **Request IDs**: every response has `X-Request-Id`. Send your own (8–64 of `A-Z a-z 0-9 -`) to correlate.
- **Idempotency**: checkout and gift card purchases require `Idempotency-Key`. The same key with other details → 409 `CHECKOUT_CHANGED`; a new key replaces the customer's earlier unpaid order (D143).
- **Language** (Phase 16a, D110, D117): send `Accept-Language: fr-CA` (the storefront does on `/fr/…` pages) for French text, messages, money (`1 234,50 $`) and dates; anything else is English. Admin-written content in French falls back to English field by field, and those items carry `lang: "en"` (FAQ items, footer links, homepage sections, policy pages; `descriptionLang` on product pages). The admin API stays English.

## Errors: RFC 9457 Problem Details
`Content-Type: application/problem+json`

```json
{
  "type": "https://blockandsole.ca/problems/validation-failed",
  "title": "Bad Request",
  "status": 400,
  "detail": "Some fields are not valid.",
  "instance": "/api/v1/...",
  "code": "VALIDATION_FAILED",
  "requestId": "e1278450-ac76-4577-89a2-864d3afdca6c",
  "errors": [
    { "field": "email", "code": "Email", "message": "must be a well-formed email address" }
  ]
}
```

Clients branch on `code`, never on `detail`. Codes (`ErrorCode.java`) are stable:

| Code | Status | Meaning |
|---|---|---|
| `VALIDATION_FAILED` | 400 | Field errors in `errors[]` |
| `MALFORMED_REQUEST` | 400 | Unreadable body or bad parameter |
| `UNAUTHENTICATED` | 401 | Sign in needed |
| `ACCESS_DENIED` | 403 | Missing permission |
| `CSRF_INVALID` | 403 | Missing or stale CSRF token: reload and retry |
| `NOT_FOUND` | 404 | No such resource |
| `METHOD_NOT_ALLOWED` | 405 | |
| `CONFLICT` | 409 | Concurrent edit or constraint conflict |
| `PAYLOAD_TOO_LARGE` | 413 | Upload over 10 MB |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | |
| `IMAGE_REJECTED` | 422 | Image refused; reason in `errors[]` (type, size, corrupt, too small, needs rotation) |
| `PUBLISH_BLOCKED` | 422 | A product cannot go (or stay) live; each missing item in `errors[]` as `{field: editor step, code: rule, message}` (Phase 7b) |
| `RATE_LIMITED` | 429 | Too many attempts (from Phase 3) |
| `INTERNAL_ERROR` | 500 | Unexpected; quote `requestId` to support |
| `STORAGE_UNAVAILABLE` | 503 | Image storage is down; retry later |

## Endpoints

### `GET /api/v1/site`: public
Store details for the storefront shell. Cached 5 minutes.

```json
{
  "storeName": "Block & Sole",
  "slogan": "THE CULTURE. THE COMFORT. THE SOLE.",
  "announcement": "Free standard shipping on orders of $99 or more",
  "supportEmail": "support@blockandsole.ca",
  "country": "CA",
  "currency": "CAD",
  "deliveryNote": "Standard delivery in 3–7 business days..."
}
```
`announcement` is omitted when the bar is switched off.

### `GET /actuator/health`: public
`{"status":"UP"}`; probes at `/actuator/health/liveness` and `/actuator/health/readiness`.

### Catalogue (Phase 2): all public, `GET`

Money is a JSON number in CAD (two decimals). Only ACTIVE and COMING_SOON products are visible; anything else is 404.

| Endpoint | Cache | Returns |
|---|---|---|
| `/navigation` | 10 min | Departments with sub-categories that have products, featured brands |
| `/brands` | 10 min | Brands with at least one listed product, with counts |
| `/size-chart` | 1 h | Size conversion rows |
| `/products` | 2 min | One page of product cards, total, facets with counts, heading and breadcrumbs |
| `/products/{slug}` | 5 min | Product detail: colourways, images, sizes, specs, breadcrumbs, up to 8 related |
| `/products/{slug}/availability` | none (`no-store`) | Per SKU: `IN_STOCK`, `LOW` with `remaining` (3 or fewer), or `SOLD_OUT` |
| `/search?q=` | | Same shape as `/products` plus `search`: `didYouMean` and popular searches when nothing matches. Page 1 queries are counted |
| `/search/suggest?q=` | 2 min | Up to a few products, brands, categories and matching searches (2+ characters) |
| `/search/popular` | 5 min | Searches made at least 3 times |
| `/content/home` | 2 min | Homepage sections (with photo and credit when set), new, trending, upcoming and sale rails, category tiles, featured brands |
| `/media/**` | 1 year, immutable | Stored images (local storage only) |

**`/products` and `/search` parameters.** Multi-value filters are comma-separated. Bad values return 400 `VALIDATION_FAILED` with field errors; an unknown `category` returns 404.

| Parameter | Example | Notes |
|---|---|---|
| `category` | `men/running` | Category path, includes sub-categories |
| `brand` | `northline,halden` | Brand slugs |
| `gender` | `MEN` | |
| `size` | `US_M:10,US_M:10.5` | `SYSTEM:label` |
| `width` | `WIDE` | |
| `colour` | `black,white` | Filter colours |
| `material`, `activity` | `leather`, `running` | |
| `price` | `100-150` | Min inclusive, max exclusive |
| `sale`, `available` | `true` | On sale; in stock online |
| `collection` | `new`, `sale`, `under-100`, `coming-soon` | |
| `sort` | `recommended`, `relevance`, `newest`, `price-asc`, `price-desc`, `discount` | |
| `page`, `pageSize` | `2`, `24` | Page 1–200; size up to 48 (default 24) |

### Auth (Phase 3a)

Sessions use the `BSSESSION` cookie (HttpOnly, SameSite=Lax, Secure outside localhost) and the `XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN` on every `POST`, `PUT`, `PATCH` and `DELETE`. No response ever reveals whether an email address has an account.

| Endpoint | Access | Body | Returns |
|---|---|---|---|
| `GET /api/v1/auth/session` | public | | `SessionView`, always 200 (`no-store`) |
| `POST /api/v1/auth/register` | public | `{email, password, firstName, lastName, marketingOptIn?}` (`marketingOptIn`: the unticked news box; topics start once the email is verified, D101) | 202, also when the email already has an account (the owner gets an email instead) |
| `POST /api/v1/auth/login` | public | `{email, password, rememberMe}` | `SessionView`; new session ID |
| `POST /api/v1/auth/logout` | public | | 204 |
| `POST /api/v1/auth/verify-email` | public | `{token}` | `SessionView` (permissions refreshed if this browser is that user) |
| `POST /api/v1/auth/verify-email/resend` | signed in | | 202; 3 per hour |
| `POST /api/v1/auth/password/forgot` | public | `{email}` | 202 always |
| `POST /api/v1/auth/password/reset` | public | `{token, password}` | 204; ends every session of the account |
| `POST /api/v1/auth/email/confirm` | public | `{token}` | `SessionView`; applies an email change (link sent to the new address) |

```json
{
  "authenticated": true,
  "user": {
    "id": 42, "email": "avery@example.com", "firstName": "Avery", "lastName": "Stone",
    "emailVerified": false, "permissions": ["account.manage", "returns.request", "support.use", "wishlist.manage"],
    "mfa": "NOT_REQUIRED"
  }
}
```

`mfa` is `NOT_REQUIRED` for customers. For staff it is `SETUP_REQUIRED` or `CODE_REQUIRED` until the code step is done (staff permissions are held back), then `VERIFIED`.

Tokens arrive in email links as a URL fragment (`/verify-email#token=...`, `/reset-password#token=...`) so they never reach server logs. They are single-use; verification links last 48 hours, reset links 30 minutes.

| Code | Status | When |
|---|---|---|
| `INVALID_CREDENTIALS` | 401 | Wrong email or password (same answer for both) |
| `RATE_LIMITED` | 429 | Too many attempts, or the account is paused after 10 wrong passwords (15 minutes) |
| `ACCOUNT_DISABLED` | 403 | Correct password, but the account is suspended or closed |
| `TOKEN_INVALID` | 400 | Email link expired, already used or unknown |
| `VALIDATION_FAILED` | 400 | Field errors. Password codes: `TooShort`, `TooLong`, `Common`, `TooSimple`, `ContainsEmail` |

Rate limits (Redis, per 15 minutes unless stated): sign-in 30 per IP and 10 per email; registration 10 per IP per hour; forgot password 10 per IP and 3 emails per address per hour; password change 5 per user.

### Account (Phase 3a): needs permission `account.manage`

Every call works on the signed-in user only. Another customer's address id answers 404, exactly like a missing one.

| Endpoint | Body | Returns |
|---|---|---|
| `GET /api/v1/account/profile` | | `{email, emailVerified, firstName, lastName, phone?, birthDate?}` |
| `PUT /api/v1/account/profile` | `{firstName, lastName, phone, birthDate}` | profile |
| `POST /api/v1/account/password` | `{currentPassword, newPassword}` | 204; other sessions end, this one gets a new ID |
| `GET /api/v1/account/addresses` | | addresses, default first |
| `POST /api/v1/account/addresses` | address | 201 address; at most 10 (`LIMIT_REACHED`, 409) |
| `PUT /api/v1/account/addresses/{id}` | address | address |
| `POST /api/v1/account/addresses/{id}/default` | | address |
| `DELETE /api/v1/account/addresses/{id}` | | 204; deleting the default promotes the newest remaining address |

Address body: `{firstName, lastName, company?, line1, line2?, city, province, postalCode, phone?, makeDefault}`. `province` is a two-letter code (AB … YT); `postalCode` accepts any spacing or case and is stored as `A1A 1A1`. Country is always `CA` for now.

### Staff two-step sign-in (Phase 3b): signed in, staff roles only

Customers get 403 `ACCESS_DENIED`. Responses are `no-store`.

| Endpoint | Body | Returns |
|---|---|---|
| `GET /api/v1/auth/mfa` | | `{mfa, enrolled, recoveryCodesLeft}` |
| `POST /api/v1/auth/mfa/setup` | | `{key, uri}`: base32 key and `otpauth://` URI for the QR code. First set-up: within 10 minutes of the password sign-in. Replacing: session must be `VERIFIED` (else 403) |
| `POST /api/v1/auth/mfa/setup/confirm` | `{code}` | `{codes, session}`: 10 recovery codes, shown once, and the session with staff permissions |
| `POST /api/v1/auth/mfa/verify` | `{code}` or `{recoveryCode}` | `SessionView` with staff permissions; new session ID |
| `POST /api/v1/auth/mfa/recovery-codes` | | 10 new codes; the old ones stop working. Session must be `VERIFIED` |

A wrong code is 400 `VALIDATION_FAILED` on field `code` or `recoveryCode` (code `Incorrect`). 10 tries per 15 minutes per account, then 429.

### Email change (Phase 3b)

| Endpoint | Access | Body | Returns |
|---|---|---|---|
| `POST /api/v1/account/email` | `account.manage` | `{newEmail, currentPassword}` | 202, also when the address has an account (it gets a notice instead); 3 per hour. Field codes: `currentPassword` `Incorrect`, `newEmail` `Unchanged` |
| `POST /api/v1/auth/email/confirm` | public | `{token}` | `SessionView`; 400 `TOKEN_INVALID`, or 409 `CONFLICT` if the address was taken meanwhile |

### Wishlist (Phase 3b): needs permission `wishlist.manage`

| Endpoint | Body | Returns |
|---|---|---|
| `GET /api/v1/wishlist` | | `{items, limit}`, newest first |
| `POST /api/v1/wishlist/items` | `{styleCode, sku?}` | the list; saving the same colour and size again changes nothing. 404 for hidden products or a size of another colour; 409 `LIMIT_REACHED` at 100 |
| `DELETE /api/v1/wishlist/items/{id}` | | 204; another customer's item is 404 |

Item: `{id, slug?, name, brand, colourway, styleCode, sku?, size?, price?, regularPrice?, discountPercent, currency?, state, image?, addedAt}`. `state` is `AVAILABLE`, `SIZE_SOLD_OUT`, `SOLD_OUT`, `COMING_SOON` or `UNAVAILABLE`; an unavailable item has no `slug`, price or image.

### Bag (Phase 4): public; signed in uses the account's bag, otherwise the `BSCART` cookie

Responses are `no-store` and every write returns the whole bag.

| Endpoint | Body | Returns |
|---|---|---|
| `GET /api/v1/cart` | | `CartView`; an empty bag when there is none (reading never creates one) |
| `POST /api/v1/cart/items` | `{sku, quantity?}` (1–10) | `CartView`; adds to a line of the same size. Sets the guest cookie on a guest's first add |
| `PATCH /api/v1/cart/items/{id}` | `{quantity?, sku?, savedForLater?}` | `CartView`; `sku` switches to another size or colour of the same product (combines with a line already holding it) |
| `DELETE /api/v1/cart/items/{id}` | | `CartView` |
| `POST /api/v1/cart/notice/dismiss` | | `CartView` without `notice` |

Errors: 409 `OUT_OF_STOCK` (more than is left), 409 `LIMIT_REACHED` (10 per size, 50 lines), 409 `CONFLICT` (not released yet), 404 for unknown or hidden products and for another visitor's line, 429 for too many new guest bags.

`CartView`: `{items, savedForLater, itemCount, subtotal, savings, currency, readyForCheckout, notice?, maxQuantity, maxLines}`. `notice` is `MERGE_CAPPED` after sign-in combined two bags and lowered a quantity.

Line: `{id, sku, size, sizeSystem, width, slug?, name, brand, colourway, styleCode, image?, unitPrice?, regularPrice?, discountPercent, priceSeen, lineTotal?, quantity, maxQuantity, remaining?, state, savedForLater}`. `state` is `AVAILABLE`, `NOT_ENOUGH_STOCK`, `SOLD_OUT` or `UNAVAILABLE` (no longer sold: no link, price or image). `remaining` is set when 3 or fewer are left. Totals count only lines in the bag that can be bought.

### Promo code and estimate (Phase 5a): public, same bag as above

| Endpoint | Body | Returns |
|---|---|---|
| `PUT /api/v1/cart/coupon` | `{code}` (case and spaces ignored) | `CartView` with `coupon`; replaces any other code |
| `DELETE /api/v1/cart/coupon` | | `CartView` without `coupon` |
| `GET /api/v1/cart/estimate?province=ON&delivery=STANDARD` | | `EstimateView` (`delivery`: `STANDARD` or `EXPRESS`) |
| `PUT /api/v1/cart/reward` | `{points}` (whole steps, at most the balance) | `CartView` with `reward`. Guests and staff → 403; not a whole step or more than the balance → 400 (Phase 12) |
| `DELETE /api/v1/cart/reward` | | `CartView` with no points used |

Errors: 422 `COUPON_REJECTED` with the reason in `detail` (unknown, expired, not started, used up, sign in needed, already used, not for these items, minimum spend, more items needed, empty bag); 429 after 10 tries in 10 minutes; 400 `VALIDATION_FAILED` for an unknown province or delivery method.

`CartView` also has `coupon?`, `discount`, `shipping` (standard delivery), `shippingDiscount`, `freeShippingRemaining` and `estimatedTotal` (before tax). `coupon`: `{code, description, problem?, amount?}`; `problem` is one of `NOT_ELIGIBLE`, `MIN_SPEND` (`amount` to spend), `NEEDS_MORE_ITEMS` (`amount` items), `EXPIRED`, `NOT_STARTED`, `INACTIVE`, `USED_UP`, `SIGN_IN_REQUIRED`, `LEVEL_REQUIRED`, `NOT_FIRST_ORDER` (a paid order exists for this account or email), `LIMIT_REACHED`, `BETTER_OFFER`.

`EstimateView`: `{province, delivery, subtotal, discount, shipping, shippingDiscount, taxes: [{type, rate, amount}], tax, total, freeShippingRemaining}`; `rate` is a fraction (0.09975 is 9.975%).

### Checkout (Phase 5b): public, same bag as above

| Endpoint | Body | Returns |
|---|---|---|
| `GET /api/v1/checkout/options` | | `{paymentsAvailable, standardPrice, freeThreshold, expressPrice, stores: [{id, name, city, province}]}` |
| `POST /api/v1/checkout/quote` | `{delivery, address?: {line1, line2, city, province, postalCode}, storeId?}` | `{subtotal, discount, couponCode?, shipping, shippingDiscount, taxes, tax, total, taxProvince}` |
| `POST /api/v1/checkout` + header `Idempotency-Key` (8–100 of `A-Z a-z 0-9 _ -`) | `{email, firstName, lastName, phone?, delivery, address?, storeId?, giftCardCode?, marketingOptIn?}` (`marketingOptIn`: signed in → News at once; guest → confirmation email after the order, D101) | `{orderNumber, clientSecret?, publishableKey, total, currency, expiresAt, status}` |
| `POST /api/v1/checkout/{orderNumber}/confirm` | | `OrderView` after checking the payment with Stripe |
| `POST /api/v1/checkout/{orderNumber}/pay` | | After a failed payment: `StartView` for the same order and payment; no `clientSecret` when the order no longer waits for payment. 404 for someone else's order |

`delivery` is `STANDARD`, `EXPRESS` or `PICKUP` (needs `storeId`). The same `Idempotency-Key` from the same bag returns the same order and payment. The browser passes `clientSecret` to Stripe's Payment Element. `OrderView`: `{orderNumber, status, paymentStatus, email, firstName, deliveryMethod, address[], pickupStore?, items: [{sku, name, brand, colourway, size, quantity, unitPrice, discount, lineTotal}], subtotal, discount, couponCode?, shipping, taxes, tax, total, currency, createdAt, paidAt?, expiresAt}`; only the account or guest bag that placed the order can read it (404 otherwise).

Errors: 400 `VALIDATION_FAILED` (missing key, address fields, postal code not in the province, no store); 409 `CHECKOUT_CHANGED` (empty bag, lines need attention, total under $0.50); 409 `OUT_OF_STOCK`; 422 `COUPON_REJECTED`; 503 `PAYMENTS_UNAVAILABLE` (no Stripe keys, or Stripe unreachable); 429 after 20 starts in 10 minutes.

### Order history (Phase 6): needs `account.manage`

| Endpoint | Returns |
|---|---|
| `GET /api/v1/account/orders?page=1&pageSize=10` (max 50) | `{items: [{orderNumber, status, paymentStatus, createdAt, total, currency, itemCount, firstItem?}], page, pageSize, total}`; orders that expired unpaid are left out |
| `GET /api/v1/account/orders/{orderNumber}` | `OrderView` plus `cancelledAt?, cancellable, invoiceAvailable, history: [{field, status, at, note?}], shipments: [{id, carrier, carrierName, trackingNumber, trackingUrl?, status, shippedAt, deliveredAt?, items: [{sku, name, size, quantity}]}]`; items gain `productSlug?` (visible products only) |
| `POST /api/v1/account/orders/{orderNumber}/cancel` | the updated order; 409 `ORDER_NOT_CANCELLABLE` once packed or already cancelled |
| `GET /api/v1/account/orders/{orderNumber}/invoice` | `application/pdf` attachment `invoice-{number}.pdf`; 404 until paid |

Another account's order number answers 404.

### Order tracking (Phase 6): public
`POST /api/v1/orders/track`, `POST /api/v1/orders/track/cancel`, `POST /api/v1/orders/track/invoice`, each with body `{orderNumber, email}` (number case-insensitive, email case-insensitive). Same responses as the account endpoints. A wrong pair gets one 404 text; 429 after 10 tries in 10 minutes.

### Reviews (Phase 6)

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/v1/products/{slug}/reviews?sort=newest\|helpful\|highest\|lowest&rating=1-5&photos=true&page&pageSize` (max 20) | public | `{summary: {average, count, distribution: [{stars, count}], fit: {small, trueToSize, large}}, items: [ReviewView], page, pageSize, total, myReview?, canWrite}` |
| `POST /api/v1/products/{slug}/reviews` | `review.write` | `{rating 1-5, title ≤100, body 10-5000, fit? SMALL\|TRUE\|LARGE, size?}`; 409 if already reviewed |
| `PUT` / `DELETE /api/v1/reviews/{id}` | author | 404 for anyone else |
| `POST /api/v1/reviews/{id}/photos` (multipart `file`) / `DELETE /api/v1/reviews/{id}/photos/{photoId}` | author | 422 `IMAGE_REJECTED`; 409 after 4 photos |
| `POST` / `DELETE /api/v1/reviews/{id}/helpful` | `review.write` | `{helpfulCount}`; 409 on your own review |
| `POST /api/v1/reviews/{id}/report` | `review.write` | `{reason: SPAM\|OFFENSIVE\|OFF_TOPIC\|PERSONAL_INFO\|OTHER, note?}`; once per person |
| `GET /api/v1/account/reviews` | `review.write` | the author's reviews with `status` and `hiddenReason?` |
| `GET /api/v1/admin/reviews?filter=reported\|hidden\|all`, `POST /api/v1/admin/reviews/{id}/hide {reason}`, `/restore`, `/dismiss-reports` | `review.moderate` | moderation queue with reports |

`ReviewView`: `{id, rating, title, body, fit?, size?, author, verifiedPurchase, demo, helpfulCount, votedHelpful, mine, createdAt, edited, photos: [{id, url, srcSet, width, height}]}`. Writes 10 per hour, photos 20 per hour, reports 20 per hour per user.

Catalogue `sort` also accepts `best-sellers` and `top-rated`.

### Admin: brands and categories (Phase 7a): needs `product.manage` (staff permissions arrive only after two-step sign-in)

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/brands?q&page&pageSize` (max 100) | `{items: [AdminBrand], page, pageSize, total}`; `q` matches name or slug |
| `GET /api/v1/admin/brands/{id}` | `AdminBrand` |
| `POST /api/v1/admin/brands` | `{name ≤120, slug ≤80 (a-z, 0-9, single hyphens), description? ≤1000, featured, active}` → 201 |
| `PUT /api/v1/admin/brands/{id}` | same body plus `version` (required); 409 `STALE_VERSION` if someone saved in between |
| `DELETE /api/v1/admin/brands/{id}` | body `{version}`; 409 `IN_USE` while it has products or a coupon names it |
| `GET /api/v1/admin/categories` | the whole tree as a flat list in menu order: each department, then its sub-categories |
| `POST /api/v1/admin/categories`, `PUT /api/v1/admin/categories/{id}` | `{name, slug, parentId? (a department), description?, featured, active, version (PUT)}`; two levels only (field error on `parentId`) |
| `POST /api/v1/admin/categories/{id}/move` | `{direction: UP\|DOWN}` swaps with the neighbouring sibling; returns the tree |
| `DELETE /api/v1/admin/categories/{id}` | body `{version}`; 409 `IN_USE` with sub-categories, products or a coupon |

`AdminBrand`: `{id, slug, name, description?, featured, active, productCount, liveProductCount, logo?: {url, width, height, permission}, version, updatedAt}`. `AdminCategory`: `{id, parentId?, slug, path, name, description?, position, featured, active, productCount, childCount, version, updatedAt}`. Slug or name taken: 400 with a field error on `slug` / `name`. Every change clears the catalogue caches after commit and writes an audit entry.

### Admin: products (Phase 7b): needs `product.manage`

Every change below answers with the whole `AdminProduct` and writes an audit entry; saves send the `version` they loaded (409 `STALE_VERSION`). Catalogue caches are cleared and search text rebuilt after commit.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/products?q&status&brandId&page&pageSize` (max 100) | `{items: [ProductRow], page, pageSize, total}`; `q` matches name, slug or style code |
| `GET /api/v1/admin/products/{id}` | `AdminProduct` with colours, photos, sizes, stock per location, the publish `checklist` and `deletable` |
| `POST /api/v1/admin/products` | `ProductInput` → 201, status `DRAFT`; empty `slug` is made from the name |
| `PUT /api/v1/admin/products/{id}` | `ProductInput` with `version`; a live product that would break the rules → 422 `PUBLISH_BLOCKED` |
| `POST /api/v1/admin/products/{id}/status` | `{status: DRAFT\|COMING_SOON\|ACTIVE\|DISCONTINUED\|ARCHIVED, version}`; going live runs the checklist (422 `PUBLISH_BLOCKED`) |
| `POST /api/v1/admin/products/{id}/duplicate` | 201, a draft copy without photos, barcodes or stock |
| `DELETE /api/v1/admin/products/{id}` | body `{version}`; only drafts never published or stocked, otherwise 409 `IN_USE` |
| `POST /api/v1/admin/products/{id}/colourways` | `ColourwayInput` → 201 |
| `PUT /api/v1/admin/colourways/{id}`, `DELETE …` (body `{version}`) | changing a saved price needs `pricing.manage` (403); `costPrice` is kept unless the caller has `cost.view`; delete → 409 `IN_USE` if a size has stock history or orders |
| `POST /api/v1/admin/colourways/{id}/sizes` | `{sizeSystem, from, to, width, weightGrams?}` adds every missing size in the range with SKU `STYLE-SIZE[-N\|-W\|-XW]`; 409 if none is new |
| `PUT /api/v1/admin/variants/{id}`, `DELETE …` | `{barcode? (8–14 digits, unique), weightGrams?, active, version}` / `{version}` |
| `PUT /api/v1/admin/colourways/{id}/stock` | also needs `stock.manage`; `{locationId, quantities: [{variantId, onHand, seenOnHand}]}`; `seenOnHand` is the number that was on screen, and if a size has another number now → 409 `STALE_VERSION`, nothing saved; below reserved → 400; writes stock movements |
| `GET /api/v1/admin/size-systems`, `GET /api/v1/admin/locations` | lookups for the editor |
| `POST /api/v1/admin/colourways/{id}/images` | multipart `file` (+ optional `imageType`) → 201; checked by `ImageInspector` (422 `IMAGE_REJECTED`); 12 per colour (409 `LIMIT_REACHED`); the first photo becomes primary |
| `PUT /api/v1/admin/images/{id}` | `{imageType, altText?, source?, licence?, credit?, illustrative, version}` |
| `POST /api/v1/admin/images/{id}/primary` | one primary per colour, safe under concurrent requests |
| `PUT /api/v1/admin/colourways/{id}/images/order` | `{imageIds}`: every live photo of the colour, in the new order; a different set → 409 `STALE_VERSION` |
| `POST /api/v1/admin/images/{id}/replace` | multipart `file`; keeps position, type, alt text and primary |
| `DELETE /api/v1/admin/images/{id}` | body `{version}`; hidden at once, file removed by a job after 24 h; the primary of a live active colour → 409 |
| `POST /api/v1/admin/images/{id}/transfer` | `{colourwayId, mode: COPY\|MOVE}` within the same product |
| `GET /api/v1/admin/image-issues?page&pageSize` | colours with no ready primary photo with alt text, photos without alt text, failed uploads |
| `POST /api/v1/admin/products/bulk-price` | also needs `pricing.manage`; `{productIds (≤100), mode, value?, saleStartsAt?, saleEndsAt?, apply}` → `{applied, changed, rows: [{…, before, after, error?}]}`; applying with any row error → 400, nothing saved |
| `GET /api/v1/admin/products/export.csv` | `text/csv` attachment, one row per size, formula-guarded |
| `POST /api/v1/admin/products/import?apply=false\|true` | multipart `file` (≤2 MB, ≤5,000 rows) → `{applied, rows, counts, errors: [{line, column?, message}], errorsTruncated}`; nothing is saved while errors exist |

Brand logos (`product.manage`): `POST /api/v1/admin/brands/{id}/logo` (multipart `file` and `permission`, required, ≤300 characters; at least 200 px) and `DELETE /api/v1/admin/brands/{id}/logo`; both return `AdminBrand`. The public brand directory (`GET /api/v1/brands`) now includes `logoUrl` when a logo is set.

### Admin: inventory (Phase 8)

From Phase 9, staff without `stock.manage` (store staff) see only their assigned store in the list, report, locations and movements.

Saves send the `version` they loaded (409 `STALE_VERSION`); every change writes an audit entry. Absent values are left out of the JSON.

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /api/v1/admin/inventory?q&status&brandId&page&pageSize` | `stock.view` | `{items: [StockRow], …}`: each size with `levels` per active location (onHand, reserved, available), totals and `status` OUT / LOW / OK (sellable sizes only). `q` matches product name, style code or SKU; `status` is LOW or OUT |
| `GET /api/v1/admin/inventory/alerts` | `stock.view` | `{threshold, low, out}` |
| `GET /api/v1/admin/inventory/report` | `stock.view` | Totals per active location, alerts, units in transit and on order; `stockValue` (per location and overall) only with `cost.view` |
| `POST /api/v1/admin/inventory/adjustments` | `stock.manage` | `{variantId, locationId, mode: ADD\|REMOVE\|SET, quantity, reason: COUNT\|DAMAGED\|LOST\|FOUND\|OTHER, note?}` → the updated `StockRow`; below the held units → 400 on `quantity` |
| `GET /api/v1/admin/inventory/movements?variantId&locationId&reason&from&to&page&pageSize` | `stock.view` | Newest first, with the staff member's name (never a customer's) and the reference |
| `GET /api/v1/admin/inventory/export.csv` | `stock.view`; 403 for staff limited to one store (Phase 9) | One row per size: on hand and held per location, available, status; UTF-8 BOM and formula guard |
| `GET /api/v1/admin/inventory/locations` | `stock.view` or `warehouse.manage` | All locations with units on hand and held |
| `POST /api/v1/admin/inventory/locations`, `PUT …/{id}` | `warehouse.manage` | `{code, name, type: WAREHOUSE\|STORE, shipsOnline, city, province, active, version}`; the code cannot change; switching off a location with units or open transfers/orders → 409 `IN_USE` |
| `GET /api/v1/admin/transfers?status&locationId&page`, `GET …/{id}` | `transfer.manage` | A draft's lines include `availableAtSource` |
| `POST /api/v1/admin/transfers`, `PUT …/{id}` | `transfer.manage` | `{fromLocationId, toLocationId, note, lines: [{variantId, quantity}], version}`; drafts only (409 otherwise) |
| `POST /api/v1/admin/transfers/{id}/send` | `transfer.manage` | `{version}`; not enough available on any line → 409 `OUT_OF_STOCK` with an error per line, nothing moves |
| `POST /api/v1/admin/transfers/{id}/receive` | `transfer.manage` | `{lines: [{lineId, quantity}], version}` for every line, 0 to the quantity sent |
| `POST /api/v1/admin/transfers/{id}/cancel` | `transfer.manage` | `{version}`; in transit, the units go back to the source |

### Admin: suppliers and purchase orders (Phase 8): needs `supplier.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/suppliers` | All suppliers with open and total order counts |
| `POST /api/v1/admin/suppliers`, `PUT …/{id}` | `{name, contactName, email, phone, address, leadTimeDays, notes, active, version}`; duplicate name (any case) → 400 on `name` |
| `DELETE /api/v1/admin/suppliers/{id}` | body `{version}`; a supplier with orders → 409 `IN_USE` |
| `GET /api/v1/admin/purchase-orders?status&supplierId&page`, `GET …/{id}` | `totalCost` and line `unitCost` only with `cost.view` (`costVisible` says which) |
| `POST /api/v1/admin/purchase-orders`, `PUT …/{id}` | `{supplierId, locationId, expectedOn, note, lines: [{variantId, quantity, unitCost?}], version}`; drafts only; `unitCost` is ignored without `cost.view` and saved costs are kept |
| `POST /api/v1/admin/purchase-orders/{id}/send` | `{version}`; records the sent date (no email) |
| `POST /api/v1/admin/purchase-orders/{id}/receive` | Also needs `stock.manage`. `{lines: [{lineId, quantity}], version}`; at most what is still due; status becomes PARTLY_RECEIVED or RECEIVED |
| `POST /api/v1/admin/purchase-orders/{id}/cancel` | `{version}`; draft, sent or partly received |
| `GET /api/v1/admin/purchase-orders/{id}/pdf` | `application/pdf` named after the PO number; costs only with `cost.view` |

### Admin: orders (Phase 9): needs `order.view` or `pickup.manage`

Store staff (`pickup.manage` without `order.view`) see and act on pickup orders of their assigned store only; other orders answer 404. Every step returns the updated order and writes status history and an audit entry; a step in the wrong state → 409 `ORDER_STATE` with the reason. `actions` in the order says which steps this person may take now.

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /api/v1/admin/orders?q&status&payment&delivery&storeId&from&to&page&pageSize` | either | `q` matches number, email or name; `delivery` is SHIP or PICKUP; dates are store-time days, inclusive; work statuses list oldest first. Rows: number, statuses, delivery, customer, item count, total, `refundedTotal`, pickup store |
| `GET /api/v1/admin/orders/queue` | either | `{toPick, picking, toShip, readyForPickup, shipped}` |
| `GET /api/v1/admin/orders/{number}` | either | Customer, address or pickup store, items with units `shipped` and `cancelledQuantity`, totals and taxes, `refundedTotal`, `refundable`, shipments with their items, refunds, notes, history, `actions` (adds `cancelItems`), `exchangeFor?` (return number of an exchange replacement order), `heldForReturn` (held orders cannot be started) |
| `POST …/{number}/start`, `…/pack` | `order.manage`, or `pickup.manage` for own-store pickups | CONFIRMED → PROCESSING → PACKED |
| `POST …/{number}/shipments` | `order.manage` | 201. `{carrier: CANADA_POST\|PUROLATOR\|UPS\|FEDEX\|DHL\|OTHER, trackingNumber, trackingUrl?, items: [{itemId, quantity}]}`; packed shipped orders only; at most the units not yet shipped; OTHER needs an https `trackingUrl`. SHIPPED once every unit is in a box. Emails the customer |
| `POST …/{number}/shipments/{id}/status` | `order.manage` | `{status: OUT_FOR_DELIVERY\|DELIVERED}`; DELIVERED once every box is delivered (emails the customer) |
| `POST …/{number}/ready` | as start | Packed pickup → READY_FOR_PICKUP; emails the customer |
| `POST …/{number}/collect` | as start | `{identityChecked: true}` (false → 400) → COLLECTED |
| `POST …/{number}/cancel` | `order.manage` | `{reason}` (5–300 characters, sent to the customer); a paid order is refunded what is left. Exchange replacement orders → 409 (cancelled through their return) |
| `POST …/{number}/cancel-items` | `order.manage` | `{items: [{itemId, quantity}], reason}` (Phase 11, D77): CONFIRMED or PROCESSING only; units go back in stock and their paid share is refunded (reason ITEM_CANCELLED); all remaining units → the whole order is cancelled; emails the customer |
| `POST …/{number}/refunds/{id}/retry` | `refund.issue` | Sends a FAILED refund again; 409 `ORDER_STATE` when it has not failed (D143) |
| `POST …/{number}/refunds` | `refund.issue` | 201. `refundedSoFar` (required) is the order's `refundedTotal` as staff saw it; another total by now → 409 `STALE_VERSION`. Items only count units not cancelled. `{amount, refundedSoFar, reason: PRICE_ADJUSTMENT\|DAMAGED\|LATE_DELIVERY\|MISSING_ITEM\|GOODWILL\|OTHER, note?, items?: [{itemId, quantity}]}`; more than `refundable` → 400 on `amount`; sent to Stripe by the outbox; stock unchanged |
| `POST …/{number}/notes` | as start | 201. `{body}` (up to 1000 characters), staff only |
| `GET …/{number}/packing-slip` | either | PDF without prices |
| `GET …/{number}/invoice` | `order.view` | PDF, with refunds |

### Returns (Phase 11): customers need `returns.request`; guests use the tracking endpoints

Another account's order or return → 404. Amounts are the server's (D75). Request body `NewReturn {type: RETURN|EXCHANGE, method: MAIL|STORE, reason: TOO_SMALL|TOO_BIG|CHANGED_MIND|NOT_AS_DESCRIBED|DAMAGED|WRONG_ITEM|OTHER, comment? (≤ 500), items: [{orderItemId, quantity, exchangeSku?}] (1–20)}`; an exchange needs `exchangeSku` (same colourway, another size, in stock).

| Endpoint | Notes |
|---|---|
| `GET /api/v1/account/orders/{orderNumber}/return-options` | `{orderNumber, eligible, notEligibleReason?, deliveredAt?, deadline?, windowDays, items: [{orderItemId, name, brand, colourway, size, quantity, returnable, paidPerUnit, exchangeSizes: [{sku, size, available}]}], returns: [ReturnSummary]}` |
| `POST /api/v1/account/orders/{orderNumber}/returns` | 201 `ReturnView`. Not eligible (not delivered, window ended, fully refunded, exchange order) → 409 `ORDER_STATE`; more units than left, unknown item or size, or a size sold out → 400 with field errors. Emails the customer |
| `GET /api/v1/account/returns?page&pageSize` | `{items: [{returnNumber, orderNumber, type, status, units, refundAmount?, createdAt}], page, pageSize, total}`, newest first |
| `GET /api/v1/account/returns/{returnNumber}` | `ReturnView {returnNumber, orderNumber, type, method, reason, comment?, status, decisionNote?, items: [{id, name, brand, colourway, size, quantity, exchangeSize?, condition?, inspectionNote?, refundAmount?, refundNote?}], refundAmount?, deliveryRefunded, replacementOrderNumber?, returnAddress?, createdAt, history: [{status, note?, at}]}` |
| `POST /api/v1/orders/track/return-options` | Public. `{orderNumber, email}` → the same options; shares the tracking limit (10 per 10 minutes per address) |
| `POST /api/v1/orders/track/returns` | Public. `{orderNumber, email, request: NewReturn}` → 201 `ReturnView` |

### Admin: returns (Phase 11): needs `returns.manage` or `returns.receive`

Store staff (`returns.receive` without `returns.manage`) see store drop-off returns that are approved or were received at their store; others → 404 (D78). Every step returns the updated return, writes history and an audit entry; a wrong step → 409 `ORDER_STATE`.

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /api/v1/admin/returns?status&q&page&pageSize` | either | `q` matches return or order number, email or name. Rows: `{returnNumber, orderNumber, type, method, status, reason, customerName, email, guest, units, refundAmount?, createdAt}` |
| `GET /api/v1/admin/returns/counts` | either | `{requested, approved, received, completed, rejected}` |
| `GET /api/v1/admin/returns/{number}` | either | Items with `maxRefund`, `suggestedRefund`, condition and notes; `deliveryRefund`, `orderRefundable`, replacement order and its status, `receivedAt`, `assignedStore`, `locations`, history, `actions {approve, reject, receive, refund}` |
| `POST …/{number}/approve` | `returns.manage` | REQUESTED → APPROVED; an exchange places the held /usr/bin/bash replacement order (409 `OUT_OF_STOCK` if a size sold out). Emails the instructions |
| `POST …/{number}/reject` | `returns.manage` | `{reason}` (5–300, sent to the customer); REQUESTED or APPROVED; cancels an exchange's replacement order |
| `POST …/{number}/receive` | `returns.manage`, or `returns.receive` at own store | `{locationId?, items: [{returnItemId, condition: SELLABLE|NOT_SELLABLE|REFUSED, note?}]}`; every item once; REFUSED needs a note; SELLABLE adds stock (movement RETURNED). An exchange completes here |
| `POST …/{number}/refund` | `refund.issue` | `{items: [{returnItemId, amount, note?}]}`, every item: at most `maxRefund`, 0 for refused, a note when less; delivery added when the reason is ours; total ≤ what is left on the order. RECEIVED → COMPLETED; emails the customer |

### Rewards (Phase 12)

Levels STARTER, STREET, GOLD, ELITE. `ActivityView {id, kind (EARN, EARN_REVERSAL, REDEEM, REDEEM_RETURN, SIGNUP, BIRTHDAY, REVIEW, ADJUST, EXPIRE), points, balanceAfter, note?, orderNumber?, createdAt}`. `SummaryView {level, balance, value, spend, nextLevel?, spendToNext?, pointsPerDollar, expiresAt?, birthdayOnFile}`.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/rewards/program` | Public, cached 5 minutes. `{levels: [{code, name, spend, pointsPerDollar, freeStandard, freeExpress}], redeemPoints, redeemValue, redeemMaxPercent, signupBonus, birthdayBonus, reviewBonus, reviewMonthlyLimit, expiryMonths, earlyReleaseMinutes}` |
| `GET /api/v1/account/rewards?pageSize` | Needs `rewards.use`. `{summary, history: {items, page, pageSize, total}}` |
| `GET /api/v1/account/rewards/history?page&pageSize` | Needs `rewards.use`. A page of history, newest first |

The bag adds `reward {level, balance, requested, points, discount, maxPoints, stepPoints, stepValue, freeShipping}` for members (absent for guests and staff); `discount` includes the points. The estimate and checkout quote add `rewardDiscount` (quote also `rewardPoints`) and `shippingPerk` (a level made delivery free). Orders (customer and admin) add `rewardPoints`, `rewardDiscount` and `pointsEarned` (after refunds; absent until delivered or collected). Reviews add `rewarded`. A code for a higher level has problem `LEVEL_REQUIRED`.

### Releases and reminders (Phase 13a)

Release status: UPCOMING, AVAILABLE, SOLD_OUT, DELAYED, CANCELLED (D81). Reasons a release cannot be bought: NOT_OPEN, DELAYED, CANCELLED, MEMBERS_ONLY, OVER_LIMIT, SOLD_OUT.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/releases?view=upcoming\|past&page&pageSize` (max 240) | Public, not cached. Upcoming and delayed releases by time; `past` = released in the last 90 days and cancelled ones. `{items: [{slug, productName, brand, colourway, styleCode, image, price, currency, releaseAt, status, membersOnly, purchaseLimit, note?}], page, pageSize, total}` |
| `GET /api/v1/products/{slug}/release` | Public, `no-store`, personal when signed in. `{releases: [{styleCode, status, releaseAt, opensAt, earlyAccess, canBuy, reason?, membersOnly, purchaseLimit, bought, reminderSet, note?}], restockAlerts: [sku], serverTime}`; `opensAt` is the visitor's own opening (earlier for Elite Collectors, D84) |
| `GET /api/v1/account/reminders` | Needs `wishlist.manage`. `{items: [{id, kind (RELEASE, RESTOCK), slug?, productName, brand, colourway, styleCode, sku?, size?, image?, releaseAt?, status?, createdAt}]}` (waiting ones only) |
| `PUT` / `DELETE /api/v1/account/reminders/releases/{styleCode}` | Release reminder on or off (204). Only while upcoming or delayed (409); at most 100 waiting; 60 changes an hour |
| `PUT` / `DELETE /api/v1/account/reminders/restock/{sku}` | Back-in-stock email for a sold-out size (409 if in stock) |
| `DELETE /api/v1/account/reminders/{id}` | Removes one (404 if not yours) |

Bag, checkout and order placing refuse releases with `RELEASE_CLOSED` (409, "This release opens …"), `MEMBERS_ONLY` (403) or `PURCHASE_LIMIT` (409). Bag lines can have state NOT_RELEASED, MEMBERS_ONLY or OVER_LIMIT (not ready for checkout). Product cards in the coming-soon collection use the colourway release time.

### Draws (Phase 13b)

Releases now have `method` (FIRST_COME, DRAW), `entryOpensAt?` and `drawPhase?` (NOT_OPEN, OPEN, DRAWING, RESULTS, CLOSED) in the calendar items and the product release panel; the panel also has `entry?`, the customer's own `{id, status (ENTERED, WON, WAITLIST, OFFERED, PURCHASED, EXPIRED, NOT_SELECTED), sku, size, payBy?, waitlistPosition?}`. A release reason can be DRAW (sold by draw until it closes). Bag lines can have state DRAW_ONLY.

| Endpoint | Notes |
|---|---|
| `PUT /api/v1/releases/{styleCode}/entry` | Needs `wishlist.manage`. `{sku}` → the entry. Enters or changes the size while entries are open (409 `RELEASE_CLOSED` before or after), confirmed email (403 `MEMBERS_ONLY`), not at the limit (409 `PURCHASE_LIMIT`). Rate limit 20 an hour |
| `DELETE /api/v1/releases/{styleCode}/entry` | Withdraws while entries are open (204; 404 with no entry) |

### Stores (Phase 14): public

`StoreSummary {slug, name, addressLine1, addressLine2?, city, province, postalCode, phone?, offersPickup, timeZone, today {date, opensAt?, closesAt?, openNow, note?}, directionsUrl, image?}`. Times are `HH:mm` in the store's own time zone; holiday hours win over weekly hours (D93). `directionsUrl` opens the address in the visitor's map app; no map key is used.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/stores?q` | Listed stores only; public cache 1 minute. `q` (≤ 80): empty → all (`matchedBy` ALL); a postal code → stores in the same area (first 3 characters, POSTAL_AREA), else the same first letter (POSTAL_REGION); other text → city, name or province (TEXT). `{stores, matchedBy}`; no match → `NONE` with an empty list |
| `GET /api/v1/stores/{slug}` | `{store, description?, week [{day 1–7, opensAt?, closesAt?}], upcomingHolidays [{id, date, opensAt?, closesAt?, note}] (next 60 days), images [{id, url, srcSet, width, height, alt}]}`; unlisted → 404 |
| `GET /api/v1/stores/{slug}/stock?product={productSlug}` | `no-store`. Live products only (404 otherwise). `{productSlug, productName, brand, colours [{name, styleCode, sizes [{sku, size, level (IN_STOCK, LOW ≤ 2, OUT)}]}]}`; never exact counts |

### Support tickets (Phase 14)

Categories ORDER, PAYMENT, SHIPPING, RETURNS, PRODUCT, ACCOUNT, OTHER; statuses OPEN, WAITING_ON_US, WAITING_ON_CUSTOMER, RESOLVED, CLOSED; priorities LOW, NORMAL, HIGH, URGENT (D96–D98). Text is plain (no `<` or `>`, D69). Attachments: up to 3 JPG, PNG or WebP images of 5 MB each per message, checked by contents (SVG and others → 422, too many → 400, too large → 413), location data stripped, kept in private storage and served only through the API below with `no-store` and `nosniff` (D95). Multipart requests send JSON part `data` and file parts `files`.

`TicketView {number (SR-XXXXXXXX), subject, category, status, orderNumber?, store? {id, name, city}, createdAt, messages [{id, fromStaff, author, message, createdAt, attachments [{id, mediaType, width, height, size}]}], canReply}`. Internal notes are never in it.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/support/contact-options` | Public. `{stores [{id, name, city}], maxFiles, maxFileMegabytes}` |
| `POST /api/v1/support/contact` (multipart) | Public, rate limited (5 an hour per IP and per email → 429). `data {name?, email?, category, subject, message, orderNumber?, storeId?}`. Signed in with `support.use`: the ticket goes to the account (`name`, `email` ignored). Guests need name and email; replies go to that email with a private link `/help/contact/ticket#token=…` (D94). → `{number, account}` |
| `POST /api/v1/support/guest/ticket` | `{token}` → `TicketView`. Unknown or expired token → 404. Only the token's SHA-256 hash is stored; each email carries a new token (180 days) |
| `POST /api/v1/support/guest/messages` (multipart) | `data {token, message}` → `TicketView`. Closed ticket → 409 `TICKET_CLOSED` |
| `POST /api/v1/support/guest/attachments/{id}` | `{token}` → the image (404 when it is not on the token's ticket) |
| `GET /api/v1/account/support/tickets?page&pageSize` | Needs `support.use`. `{items [{number, subject, category, status, createdAt, lastMessageAt}], page, pageSize, total}`, latest activity first |
| `POST /api/v1/account/support/tickets` (multipart) | `data {category, subject, message, orderNumber?, storeId?}` → 201 `TicketView`. The order must be the customer's own (field error otherwise) |
| `GET /api/v1/account/support/tickets/{number}` | Another customer's ticket → 404 |
| `POST /api/v1/account/support/tickets/{number}/messages` (multipart) | `data {message}`; 30 an hour. Reopens a resolved ticket (WAITING_ON_US); closed → 409 `TICKET_CLOSED` |
| `GET /api/v1/account/support/tickets/{number}/attachments/{id}` | The image; 404 for other customers' tickets and internal notes |

Emails: ticket received, new reply (with the reply text, never internal notes), resolved. Each also makes an in-app notification for account tickets.

### Notifications (Phase 14): needs `account.manage`

Topics ORDER, SUPPORT, RELEASE, DRAW (D99). Kept 90 days. Made next to the matching service emails, never instead of them.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/account/notifications?page&pageSize` (max 50) | `{items [{id, topic, title, body, link?, read, createdAt}], unread, page, pageSize, total}`, newest first. `link` is a site path |
| `GET /api/v1/account/notifications/unread` | `{unread}` (the header bell checks it every minute) |
| `POST /api/v1/account/notifications/{id}/read` | → `{unread}`; another account's id → 404 |
| `POST /api/v1/account/notifications/read-all` | → `{unread: 0}` |
| `GET /api/v1/account/notification-preferences` | `[{topic, inApp, email, emailOptional}]`; only RELEASE emails are optional (D100) |
| `PUT /api/v1/account/notification-preferences` | `{topics [{topic, inApp, email}]}` → the list; `email` is kept on for topics whose email is not optional |

### Language, data download and account deletion (Phase 16a): needs a signed-in account

| Endpoint | Notes |
|---|---|
| `PUT /api/v1/account/language` | `{locale: "en" \| "fr"}` → 204. Saved on the account so emails follow it (the header and footer switch call it) |
| `POST /api/v1/account/data-export` | `{password}` → JSON file (`Content-Disposition: attachment`, `no-store`): account, addresses, orders and returns with items, reviews, wishlist, reminders, draw entries, gift card purchases, rewards, support tickets (no staff notes), notifications and settings, marketing subscription, topics and consent history. Wrong password → 400 field `password` `Incorrect`; 3 an hour → 429 (D114) |
| `GET /api/v1/account/deletion` | `{allowed, staff, orders [orderNumber], returns [returnNumber]}`: what stands in the way now (orders unpaid, being prepared or on their way; returns open; staff accounts) |
| `POST /api/v1/account/delete` | `{password, confirm: "DELETE"}` → 204 and every session ends. Wrong word → 400 field `confirm` `Mismatch`; wrong password → 400 `password` `Incorrect`; staff → 403; something in progress → 409 `ACCOUNT_DELETE_BLOCKED`. Audited as `account.delete` with counts only (D113) |

Admin customer lists accept `status=DELETED`; deleted accounts show without a name.

### Admin: stores (Phase 14): needs `warehouse.manage`

Store rows come from `location` (type STORE); new stores are still added under Locations.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/stores` | `[{id, code, name, city?, province?, slug?, listed, offersPickup, active, images}]` |
| `GET /api/v1/admin/stores/{id}` | `{id, code, name, active, slug?, addressLine1?, addressLine2?, city?, province?, postalCode?, phone?, description?, timeZone, offersPickup, listed, week, holidays (from a week ago to a year ahead), images, version}` |
| `PUT /api/v1/admin/stores/{id}` | `{slug, addressLine1, addressLine2?, city, province, postalCode, phone?, description?, timeZone (Canadian America/… zones), offersPickup, listed, version}`. Slug taken → field error; listing needs an active store; stale version → 409. Turning pickup off removes the store from checkout pickup choices. Audited `store.update` |
| `PUT /api/v1/admin/stores/{id}/hours` | `{days [7 × {day, opensAt?, closesAt?}], version}`; no times = closed; opening before closing. Audited `store.hours` |
| `POST /api/v1/admin/stores/{id}/holidays` | `{date, opensAt?, closesAt?, note}` → 201 store; one per date (409). `DELETE …/holidays/{holidayId}`. Audited `store.holiday-add`, `store.holiday-remove` |
| `POST /api/v1/admin/stores/{id}/images?alt=` (multipart `file`) | → 201 store. At most 4; image rules as product images, at least 600 px on the short side. `PUT …/images/{imageId}` `{alt}`, `DELETE …/images/{imageId}`. Audited `store.image-add`, `store.image-update`, `store.image-remove` |

### Admin: support inbox (Phase 14): needs `support.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/support/tickets?status&category&priority&storeId&assigned&q&page&pageSize` | `status` ACTIVE (open and waiting) or one status; `assigned` me or none; `q` (≤ 100) matches number, subject, name or email. Most urgent first, then latest message. Rows `{number, subject, category, priority, status, customerName, email, guest, store?, assignee? {id, name}, createdAt, lastMessageAt}` |
| `GET /api/v1/admin/support/counts` | `{open, waitingOnUs, waitingOnCustomer, resolved, closed}` |
| `GET /api/v1/admin/support/tickets/{number}` | `{…row, customerId?, orderNumber?, resolvedAt?, messages [{…, internal}], history [{event, from?, to?, by?, at}], staff, stores, version}` |
| `POST /api/v1/admin/support/tickets/{number}/messages` (multipart) | `data {message, internal}`. A reply is emailed and sets WAITING_ON_CUSTOMER (audited `support.reply`); an internal note is staff-only (audited `support.note`) |
| `PUT /api/v1/admin/support/tickets/{number}` | `{status?, priority?, assignedTo? (0 removes), storeId? (0 removes), version}`; only changed fields count; stale version → 409. RESOLVED emails the customer. Audited `support.update` |
| `GET /api/v1/admin/support/tickets/{number}/attachments/{id}` | The image, internal notes included |

### Admin: releases (Phase 13a): needs `product.manage`

`AdminRelease {id, productId, productName, productStatus, brand, colourway, styleCode, image?, price, releaseAt, state (SCHEDULED, DELAYED, CANCELLED), status, purchaseLimit, membersOnly, earlyMinutes?, effectiveEarlyMinutes, note?, reminders, pairsOrdered, opened, version, method, entryOpensAt?, drawPhase?, drawnAt?, drawClosedAt?}`.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/releases?view=upcoming\|live\|cancelled\|all&q&page&pageSize` | A page of releases |
| `GET /api/v1/admin/releases/colourways?q` | Colourways without a release (draft, coming soon or live products), for scheduling |
| `GET /api/v1/admin/releases/{id}` | One release |
| `POST /api/v1/admin/releases` | `{styleCode, releaseAt, purchaseLimit (1–10), membersOnly, earlyMinutes? (0–1440), method? (FIRST_COME, DRAW), entryOpensAt? (draws: at least 15 minutes before releaseAt)}` → 201. Time at least a minute ahead; a colourway with a release → field error `TAKEN` |
| `PUT /api/v1/admin/releases/{id}` | `{releaseAt, purchaseLimit, membersOnly, earlyMinutes?, version, method?, entryOpensAt?}`. Times and method locked once opened (for a draw: once entries open); on a delayed release a new time reschedules it and emails reminders |
| `POST …/{id}/delay`, `POST …/{id}/cancel` | `{note?, version}` (plain text, 300 characters). Delay only before opening; cancel cannot be undone. Both email waiting reminders |
| `DELETE …/{id}?version=` | Only when no order used it as a release and nobody entered its draw (409 `IN_USE`) |
| `GET …/{id}/draw` | Draws only. `{phase, entryOpensAt, closesAt, drawnAt?, drawnBy?, closedAt?, entries, sizes: [{sku, size, entries, won, offered, purchased, expired, waitlist, notSelected, available}], events: [{id, event, entryId?, entrant? (first name and initial), detail?, actor?, at}]}` (newest 300 events) |
| `POST …/{id}/draw` | Runs a draw whose entries closed → `{ran, entries, winners, waitlisted}`; already run → `ran: false`, nothing changes; before the time → 409. Audited `release.draw` |

### Admin: customers (Phase 9): needs `customer.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/customers?q&status&page&pageSize` | Accounts with the customer role and no staff role; `q` matches name or email; rows with order count, spend, last order |
| `GET /api/v1/admin/customers/{id}` | Profile, status with reason, totals, addresses, 20 recent orders, notes; `canSeeOrders` (holds `order.view`) |
| `POST …/{id}/suspend` | `{reason}` (3–300 characters); ends their sessions; sign-in → 403 `ACCOUNT_DISABLED` |
| `POST …/{id}/reinstate` | back to ACTIVE |
| `POST …/{id}/notes` | 201. `{body}` |
| `GET …/{id}/rewards?pageSize` | Phase 12. The customer's `{summary, history}`; a staff account → 404 |
| `GET …/{id}/rewards/history?page&pageSize` | A page of history |
| `POST …/{id}/rewards/adjustments` | `{points (−10,000 to 10,000, not 0), reason (≤ 200, no < or >)}` → `{summary, history}`; below 0 → 400 on `points`; audited `rewards.adjust` |

### Admin: staff (Phase 9): needs `staff.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/staff?q&status&page&pageSize` | Rows: name, email, status (INVITED, ACTIVE, DISABLED) and reason, roles, store, two-step on, last sign-in, invitation expiry, `self`, `version`; disabled last |
| `GET /api/v1/admin/staff/roles` | Staff roles with permissions; `grantable` when the signed-in admin holds all of them |
| `GET /api/v1/admin/staff/{id}`, `GET …/{id}/activity?page` | One person; their audit entries, newest first |
| `POST /api/v1/admin/staff/invitations` | 201. `{email, firstName, lastName, roles, storeId?}`; email in use → 409 on `email`; STAFF needs an active store (400 on `storeId`) |
| `POST …/{id}/invitation` | A new link for an INVITED account (the old one stops working) |
| `PUT …/{id}` | `{roles, storeId?, version}`; not yourself; the last active administrator keeps the role (409); role changes end their sessions |
| `POST …/{id}/disable` | `{reason}` (3–300); not yourself or the last active administrator; ends sessions and any open invitation |
| `POST …/{id}/two-step/reset` | `{reason}` (3–300); not yourself; takes the authenticator and recovery codes away, ends sessions and emails the person (D149) |
| `POST …/{id}/enable` | ACTIVE, or INVITED if the invitation was never accepted |

`POST /api/v1/auth/invitations/accept` (public): `{token, password}` sets the password and confirms the email; a used or expired link → 400 `TOKEN_INVALID`. Sign-in follows, with two-step set-up.

### Admin: coupons and promotions (Phase 10a): needs `pricing.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/coupons?q&status&page&pageSize`, `GET /api/v1/admin/promotions?…` | Rows with rule, dates, `status` (LIVE, SCHEDULED, PAUSED, ENDED, USED_UP for codes), `timesUsed`, `paidUses`, `discountGiven` (promotions) |
| `GET …/coupons/{id}`, `GET …/promotions/{id}` | Everything the editor needs, with `targets` `[{type, id, name, excluded}]` and `deletable` |
| `POST …/coupons`, `PUT …/coupons/{id}` | `{code, description, type (PERCENT, FIXED, FREE_SHIPPING, BUY_X_GET_Y), value?, buyQuantity?, getQuantity?, startsAt?, endsAt?, totalLimit?, perCustomerLimit?, minSpend?, firstOrderOnly, membersOnly, includeReleases, stackable, active, targets, version?}`; duplicate code → 400 on `code` |
| `POST …/promotions`, `PUT …/promotions/{id}` | Same rule fields with `name` and optional `description`; no limits or stacking. Phase 12: `earlyLevel?` and `earlyStartsAt?` (both or neither, before `startsAt`) |
| `DELETE …/coupons/{id}`, `DELETE …/promotions/{id}` | `{version}`; used → 409 `IN_USE` |
| `GET /api/v1/admin/offer-targets?type=PRODUCT\|BRAND\|CATEGORY&q` | Up to 20 matches for the picker |

Phase 12: coupons and promotions take `minLevel?` (STARTER, STREET, GOLD, ELITE). Bag, estimate and checkout quote now include `promotion {name, discount}` (or `promotionName`, `promotionDiscount`) and `couponDiscount`; `discount` stays the total of both. Orders add `promotionName` and `promotionDiscount`. A code beaten by a promotion has problem `BETTER_OFFER`.

### Admin: homepage, FAQ and footer (Phase 10a): needs `content.manage`

Phase 16a (D112): sections take an optional `fr {eyebrow, headline, verticalText, panelTitle, body, ctaLabel}`; FAQ entries `questionFr`, `answerFr`; footer links `labelFr`; policy pages `titleFr`, `bodyFr` (both or neither); categories `nameFr`, `descriptionFr`; products `fr {description, fitNote, seoTitle, seoDescription}` (leave `fr` out to keep the saved French). Settings `store.slogan.fr`, `store.announcement.fr`, `store.delivery-note.fr` are optional.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/content/sections` | In page order, with `status` (LIVE, SCHEDULED, ENDED, HIDDEN), `primary` photo and `deletable` (product lists: false) |
| `POST …/sections`, `PUT …/sections/{id}`, `DELETE …/sections/{id}` | Create HERO (one), EDITORIAL or BANNER; fields not used by the type are cleared; `ctaHref` a store path; delete a product list → 409 |
| `PUT …/sections/order` | `{ids}`: every section, in the new order |
| `GET …/content/media`, `POST …/content/media` (multipart `file`, `alt`, `source`, `licence`, `credit?`, `creditUrl?` https) | Photo library (60 newest) and upload |
| `GET/POST …/content/faq`, `PUT/DELETE …/content/faq/{id}`, `PUT …/content/faq/order` | `{topic (ORDERS, SHIPPING, PAYMENT, RETURNS, SIZING, PRODUCTS, ACCOUNT), question, answer, visible, version?}`; order is within one topic |
| `GET/POST …/content/footer-links`, `PUT/DELETE …/{id}`, `PUT …/footer-links/order` | `{column (SHOP, HELP, ABOUT), label, href, visible, version?}`; at most 12 per column |

Public: `GET /api/v1/content/faq` (topics with visible entries), `GET /api/v1/content/footer` (columns with visible links), `GET /api/v1/content/pages/{slug}` (`{slug, title, body, legalReviewed, updatedAt}`, unknown → 404). `GET /api/v1/site` adds `phone`, `address`, `returnWindowDays` and `social [{network, url}]`.

### Admin: settings and policy pages (Phase 10a): needs `settings.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/settings` | `settings [{key, group, kind, value, description, required, maxLength, min?, max?, version}]` and `integrations` (states only, no secrets) |
| `PUT /api/v1/admin/settings` | `{changes: [{key, value, version}]}`; all or nothing; errors use the key as `field`; stale → 409 |
| `GET /api/v1/admin/pages`, `PUT /api/v1/admin/pages/{slug}` | `{title, body, legalReviewed, version}` |

### Page tags, sitemap and robots.txt (Phase 16b): public
For crawlers (D115, D123). nginx serves `/sitemap.xml` and `/robots.txt` from the last two and includes `/head` in every page; `vite` and `vite preview` do the same locally.

| Endpoint | Notes |
|---|---|
| `GET /api/v1/seo/head?path=/fr/products/x` | HTML for the page's head: `<title>`, description, `noindex` for private and unknown pages, canonical, `hreflang` en-CA, fr-CA and x-default, Open Graph, and for products a `application/ld+json` Product (offers per colour in CAD, availability, review average). The language comes from the path. Old addresses get the new canonical and `<meta http-equiv="refresh">`. Tags other than the title carry `data-seo` |
| `GET /api/v1/seo/redirect?path=…` | `{path}`: where an old product, brand or category address lives now (with `/fr` kept); 404 when it is not an old address. The shop's 404 page uses it |
| `GET /api/v1/seo/sitemap.xml` | Every indexable address in both languages with `xhtml:link` alternates: fixed pages, live categories, brands, products, stores and help pages |
| `GET /api/v1/seo/robots.txt` | Keeps crawlers out of private pages (both languages) and `/api/`; points to the sitemap |

Every API answer carries `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin` and a `Permissions-Policy` (D124).

### Gift cards (Phase 10b): public

| Endpoint | Notes |
|---|---|
| `GET /api/v1/gift-cards/options` | `{presets [25, 50, 100, 150, 200], min 10, max 500, paymentsAvailable}` |
| `POST /api/v1/gift-cards/purchases` | Header `Idempotency-Key` (16–100 characters); `{amount (whole dollars), recipientName, recipientEmail, senderName, message?, buyerEmail}`, plain text (no `<` or `>`); returns `{purchaseNumber (GC-XXXXXXXX), clientSecret, publishableKey, amount, currency}`; the same key returns the same purchase; 10 per IP per 10 minutes |
| `POST /api/v1/gift-cards/purchases/{number}/confirm` | Same `Idempotency-Key` header (otherwise 404); asks the payment provider and returns `{purchaseNumber, status (AWAITING_PAYMENT, PAID), paymentStatus, amount, currency, recipientName, recipientEmail (masked), paidAt?}` |
| `POST /api/v1/gift-cards/balance` | `{code}` → `{last4, balance, currency, status (ACTIVE, DISABLED)}`; unknown code → 400 with field `code` `NOT_FOUND`; 30 lookups per IP per 15 minutes (shared with checkout) → 429 |

Checkout: `QuoteRequest` and `CheckoutRequest` accept `giftCardCode`; the quote adds `giftCard {last4, balance, applied}` and `amountDue` (what the card pays). A bad code → 400 on `giftCardCode` (`NOT_FOUND`, `DISABLED`, `EMPTY`). The start answer adds `amountDue`; when the gift card pays everything it has `status: CONFIRMED` and no `clientSecret`. Orders (account, tracking, confirmation, admin) add `giftCardLast4` and `giftCardAmount`; admin refunds add `giftCardAmount` and the reason `CANCELLED` (set by the system when a paid order is cancelled; staff cannot choose it).

### Admin: gift cards (Phase 10b): needs `pricing.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/gift-cards?q&status&page&pageSize` | `q` matches the last 4, recipient name or email, or purchase number; rows `{id, last4, status, source (PURCHASE, ADMIN, REISSUE), initialAmount, balance, recipientName, recipientEmail, purchaseNumber, createdAt}` |
| `GET /api/v1/admin/gift-cards/summary` | `{activeCards, outstanding}` |
| `GET /api/v1/admin/gift-cards/{id}` | Detail with `version`, replacement links and `ledger [{id, kind, amount, balanceAfter, orderNumber?, note?, by?, at}]`; never the code |
| `POST /api/v1/admin/gift-cards` | `{amount (1–1000), recipientName, recipientEmail, message?, reason}` → 201 detail; the code is emailed |
| `POST …/{id}/disable` `{reason, version}`, `POST …/{id}/enable` `{version}` | Stale version → 409; a replaced card cannot be enabled |
| `POST …/{id}/reissue` | `{recipientName?, recipientEmail?, reason, version}` → 201 with the new card; the old one is disabled with balance 0 |

### Marketing email (Phase 15): public unless noted

Consent and leaving (D101, D102). Topics: `NEWS`, `RELEASES`, `PRICE_DROPS`.

| Endpoint | Notes |
|---|---|
| `POST /api/v1/email/subscribe` | `{email}` → 202 whatever the address's state; sends "Confirm your Block & Sole emails" (link `/newsletter/confirm#token=…`, 7 days). 5 an hour per IP and per email |
| `POST /api/v1/email/confirm` | `{token}` → `{topics}`; a bad, used or expired link → 400 `TOKEN_INVALID` |
| `POST /api/v1/email/unsubscribe/lookup` | `{token: key}` (a subscriber's or a campaign recipient's key) → `{email (masked), topics, campaignTopic?}`; unknown → 404. Changes nothing |
| `POST /api/v1/email/unsubscribe` | `{key, topic?, all}` → the view after leaving. 60 link requests per 10 minutes per IP |
| `POST /api/v1/email/one-click?key=&topic=` | RFC 8058 one-click (form body `List-Unsubscribe=One-Click`), the address in every marketing email's `List-Unsubscribe` header; no CSRF token; leaves the campaign's topic |
| `GET /api/v1/email/c/{recipientKey}/{linkId}` | Counts a click and answers 302 to the store page (`Referrer-Policy: no-referrer`); an unknown link goes to `/` |
| `GET /api/v1/account/marketing` | `account.manage`: `{email, emailVerified, topics [{topic, label, subscribed, waiting}]}` |
| `PUT /api/v1/account/marketing` | `account.manage`: `{topics: [...]}`, the full set wanted; confirmed at once (the account is signed in) |

### Admin: email campaigns and subscribers (Phase 15): needs `campaign.manage`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/campaigns?status` | `{items [{id, name, topic, subject, status, scheduledAt?, startedAt?, finishedAt?, recipients, sent, updatedAt}], counts {DRAFT, SCHEDULED, SENDING, PAUSED, SENT, CANCELLED}}` |
| `POST /api/v1/admin/campaigns` | `{name, topic (NEWS, RELEASES), subject, preheader?, blocks, audience}` → 201 view. Field errors are keyed `blocks[i].field` |
| `GET`, `PUT`, `DELETE /api/v1/admin/campaigns/{id}` | View `{…, blocks, audience, status, version, results, links [{path, clicks}], senderReady}`; PUT with `version` (DRAFT or SCHEDULED only); DELETE `?version=` (drafts only) |
| `POST /api/v1/admin/campaigns/audience` | `{topic, audience}` → `{people}`, the live count |
| `POST /api/v1/admin/campaigns/preview` | Campaign input → `{subject, html, text}` with the real footer |
| `GET /api/v1/admin/campaigns/products?q` or `?ids=1,2` | Colours to pick `[{colourwayId, productName, brandName, colourName, price, imageUrl?, live}]` (20 newest matches, or the named ones) |
| `POST …/{id}/test` | Sends "[Test] subject" to the staff member's own address → `{to (masked)}`; 10 an hour |
| `POST …/{id}/schedule` | `{at?, version}`: a time at least a minute away → SCHEDULED; no time → sending starts now. Refused without the Settings mailing address (`sender`) or with nobody in the audience (`audience`) |
| `POST …/{id}/unschedule`, `/pause`, `/resume`, `/cancel` | `{version}` → view; a wrong state → 409 `CONFLICT` |
| `GET /api/v1/admin/subscribers?q&topic&page` | 25 a page, people who left included: `{items [{id, email, account, topics, waiting, createdAt}], total, topicCounts}` |
| `GET /api/v1/admin/subscribers/{id}` | `{subscriber, history [{topic?, action (GRANTED, CONFIRMED, WITHDRAWN), source, campaign?, at}]}` |
| `POST /api/v1/admin/subscribers/{id}/remove` | Leaves every topic (source ADMIN; audited `subscriber.remove`) |

Blocks: `HEADING {text}`, `TEXT {text}`, `IMAGE {mediaId, alt}` (photo library), `BUTTON {label, path}` (a store page starting with `/`), `PRODUCTS {colourwayIds}` (1–4; live when sending). Audience: `{provinces, levels (STARTER, STREET, GOLD, ELITE), boughtWithinDays? (1–730), neverBought, brandIds}`; empty filters mean everyone on the topic (D103). Audited: campaign.create, update, delete, test, schedule, send, unschedule, pause, resume, cancel.

The analytics menu (`GET /api/v1/admin/analytics`) gains `campaigns`: campaigns started in the range with recipients, sent, unsubscribed, people who clicked, clicks, orders and sales within 7 days of a click (D105).

### Admin: dashboard and analytics (Phase 10b): needs `analytics.view`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/dashboard?from&to` | Dates YYYY-MM-DD in the store time zone (default last 30 days, at most 731 days; `from` after `to` → 400). `{range {from, to, previousFrom, previousTo, timeZone}, sales [Kpi], work [Kpi], chart {bucket (DAY, WEEK, MONTH), points [{start, netSales, orders}]}, topProducts, lowStock, lowStockThreshold}`; `Kpi {key, kind (MONEY, COUNT), value?, previous?}` (D72) |
| `GET /api/v1/admin/analytics` | Report menu `[{key, title, grouped}]`: sales, products, brands, categories, sizes, customers, discounts, refunds, returns, inventory, gift-cards, campaigns (Phase 15). The dashboard work row has `returnsOpen` instead of `refunds` (D78) |
| `GET /api/v1/admin/analytics/{key}?from&to&groupBy` | `{key, title, range, groupBy?, columns [{key, label, kind (TEXT, DATE, COUNT, MONEY, PERCENT, DECIMAL)}], rows, totals, notes}`; `groupBy` (sales only): day, week, month, year; unknown key → 404 |
| `GET /api/v1/admin/analytics/{key}.csv?…` | The same table as `text/csv` (BOM, formula guard), file `{key}-{from}-to-{to}.csv` |

### Admin: audit log (Phase 7a): needs `audit.view`

| Endpoint | Notes |
|---|---|
| `GET /api/v1/admin/audit?entityType&entityId&actorId&from&to&page&pageSize` (max 100) | newest first; `from`/`to` are dates (YYYY-MM-DD) in the store time zone, inclusive |
| `GET /api/v1/admin/audit/entity-types` | types that have entries, for the filter |

Entry: `{id, occurredAt, actorId, actorName, action (for example brand.update), entityType, entityId, summary, before?, after?}`. There is no endpoint that changes or deletes an entry. Review moderation (above) writes `review.hide`, `review.restore` and `review.dismiss-reports` entries.

### Payment webhook (Phase 5b)
`POST /api/v1/payments/stripe/webhook`: raw Stripe event with `Stripe-Signature`. No session or CSRF token; the signature is checked instead (400 if wrong or older than 5 minutes). Handles `payment_intent.succeeded` and `payment_intent.payment_failed`; each event id once.

`POST /api/v1/wishlist/items/{id}/move-to-bag` (`wishlist.manage`): puts one pair of the saved size in the bag and removes it from the wishlist; 409 `CONFLICT` when the item has no size. Returns the wishlist.
