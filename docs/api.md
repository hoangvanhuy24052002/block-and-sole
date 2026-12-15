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
