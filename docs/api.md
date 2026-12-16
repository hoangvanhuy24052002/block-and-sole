# API

REST under `/api/v1`. JSON in and out. Interactive docs with the `dev` profile: http://localhost:8080/swagger-ui.html (OpenAPI JSON at `/v3/api-docs`).

## Conventions
- **Success** returns the resource directly (no envelope). Lists are paginated with a maximum page size (from Phase 2).
- **Timestamps** are UTC ISO 8601 (`2026-12-15T03:25:14Z`).
- **Money** is exact to the cent (`BigDecimal` server-side); the JSON format is fixed in Phase 5. Currency comes from `GET /site` (CAD).
- **Auth** is a session cookie (`BSSESSION`, HttpOnly). Unsafe methods (POST, PUT, PATCH, DELETE) need the `X-XSRF-TOKEN` header set to the `XSRF-TOKEN` cookie value. Any response issues the cookie.
- **Request IDs**: every response has `X-Request-Id`. Send your own (8–64 of `A-Z a-z 0-9 -`) to correlate.
- **Idempotency**: checkout requires `Idempotency-Key` (Phase 5).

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
| `POST /api/v1/auth/register` | public | `{email, password, firstName, lastName}` | 202, also when the email already has an account (the owner gets an email instead) |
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

Errors: 422 `COUPON_REJECTED` with the reason in `detail` (unknown, expired, not started, used up, sign in needed, already used, not for these items, minimum spend, more items needed, empty bag); 429 after 10 tries in 10 minutes; 400 `VALIDATION_FAILED` for an unknown province or delivery method.

`CartView` also has `coupon?`, `discount`, `shipping` (standard delivery), `shippingDiscount`, `freeShippingRemaining` and `estimatedTotal` (before tax). `coupon`: `{code, description, problem?, amount?}`; `problem` is one of `NOT_ELIGIBLE`, `MIN_SPEND` (`amount` to spend), `NEEDS_MORE_ITEMS` (`amount` items), `EXPIRED`, `NOT_STARTED`, `INACTIVE`, `USED_UP`, `SIGN_IN_REQUIRED`, `LIMIT_REACHED`.

`EstimateView`: `{province, delivery, subtotal, discount, shipping, shippingDiscount, taxes: [{type, rate, amount}], tax, total, freeShippingRemaining}`; `rate` is a fraction (0.09975 is 9.975%).

### Checkout (Phase 5b): public, same bag as above

| Endpoint | Body | Returns |
|---|---|---|
| `GET /api/v1/checkout/options` | | `{paymentsAvailable, standardPrice, freeThreshold, expressPrice, stores: [{id, name, city, province}]}` |
| `POST /api/v1/checkout/quote` | `{delivery, address?: {line1, line2, city, province, postalCode}, storeId?}` | `{subtotal, discount, couponCode?, shipping, shippingDiscount, taxes, tax, total, taxProvince}` |
| `POST /api/v1/checkout` + header `Idempotency-Key` (8–100 of `A-Z a-z 0-9 _ -`) | `{email, firstName, lastName, phone?, delivery, address?, storeId?}` | `{orderNumber, clientSecret?, publishableKey, total, currency, expiresAt, status}` |
| `POST /api/v1/checkout/{orderNumber}/confirm` | | `OrderView` after checking the payment with Stripe |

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

### Payment webhook (Phase 5b)
`POST /api/v1/payments/stripe/webhook`: raw Stripe event with `Stripe-Signature`. No session or CSRF token; the signature is checked instead (400 if wrong or older than 5 minutes). Handles `payment_intent.succeeded` and `payment_intent.payment_failed`; each event id once.

`POST /api/v1/wishlist/items/{id}/move-to-bag` (`wishlist.manage`): puts one pair of the saved size in the bag and removes it from the wishlist; 409 `CONFLICT` when the item has no size. Returns the wishlist.
