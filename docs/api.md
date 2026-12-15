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
| `UNSUPPORTED_MEDIA_TYPE` | 415 | |
| `RATE_LIMITED` | 429 | Too many attempts (from Phase 3) |
| `INTERNAL_ERROR` | 500 | Unexpected; quote `requestId` to support |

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
  "currency": "CAD"
}
```
`announcement` is omitted when the bar is switched off.

### `GET /actuator/health`: public
`{"status":"UP"}`; probes at `/actuator/health/liveness` and `/actuator/health/readiness`.
