# Architecture

A modular monolith: one Spring Boot application organised **by feature**, one React SPA, PostgreSQL as the source of truth, Redis for sessions, rate limits and caches.

```
Browser ──► one site ──┬─ /        React SPA (Vite dev server, or nginx in containers)
                       └─ /api/**  Spring Boot (:8080)
                                      ├── PostgreSQL 17  (all business data, Flyway)
                                      ├── Redis 8        (sessions, caches; never the only copy)
                                      └── SMTP (Mailpit locally)
```

### In production (`compose.prod.yaml`, D126–D137)
```
Internet ──► Caddy (80, 443: certificates, HTTP/2, HTTP/3) ──► nginx (site files, Brotli, page tags, headers)
                                                                └─ /api, /media ──► Spring Boot ──► Stripe, Amazon SES
                                                                                        └── private network: PostgreSQL, Redis
```
One server. Only Caddy can be reached from outside; PostgreSQL and Redis have no internet access.

## Backend (`backend/src/main/java/com/blockandsole`)

| Package | Contents |
|---|---|
| `shared/config` | `SecurityConfig`, `CacheConfig` + `CacheNames`, `AppProperties` (`app.*`), `TimeConfig` (UTC `Clock`) |
| `shared/error` | `ErrorCode`, `ApiException`, `Problems`, `GlobalExceptionHandler` |
| `shared/web` | `RequestIdFilter` |
| `settings` | `Setting` entity, repository, `SettingService` (cached `SiteInfo`), `SiteController` |
| `shared/storage` (Phase 2) | `StorageService` with `LocalStorageService` (resized JPEG copies, served at `/media/**`) and `CloudinaryStorageService`; `ImageInspector` (type sniffing, size and pixel limits, metadata stripping) |
| `catalog` (Phase 2) | Read models over `JdbcClient`: navigation, brands, size chart, product lists with facets (`ProductListSql`, `ProductFilter`), product detail and live availability; `ProductImageService`, `PublishRule` |
| `search` (Phase 2) | Full-text plus trigram search, suggestions, popular searches |
| `content` (Phase 2) | Homepage sections and rails, campaign media assets |
| `devseed` (Phase 2, dev only) | Demo catalogue and campaign seeders; `--app.verify-images=true` check |

Feature packages from the spec (`catalog`, `search`, `inventory`, `cart`, `checkout`, `order`...) are created by the phase that needs them, each with its own controller, service, repository, entity, DTO and mapper.

**Rules:** controllers are thin; services own transactions; DTOs are records; entities never leave their package; features talk through services.

### Request flow
1. `RequestIdFilter` assigns or keeps `X-Request-Id` and puts it in the logging context.
2. Spring Session loads the session from Redis, but only when a `BSSESSION` cookie is present.
3. Spring Security: CORS, CSRF (`XSRF-TOKEN` cookie / `X-XSRF-TOKEN` header), authorisation. Failures become Problem Details.
4. Controller → service (`@Transactional`, `@Cacheable`) → repository.
5. Exceptions → `GlobalExceptionHandler` → `application/problem+json`.

### Caching
Redis cache manager, JSON values, prefix `bs:cache:`. Every cache has a TTL from its `CacheDefinition` bean (usually 10 min; the homepage 1 min so scheduled sections appear on time). The cache manager is transaction-aware, so evictions happen after commit. `CacheErrorHandler` logs failures and falls through to PostgreSQL.

### Observability
Actuator `health` (liveness/readiness probes; db and redis), `metrics`, `prometheus`. ECS-structured JSON logs (with `requestId`) by default; readable logs in the `dev` profile.

## Frontend (`frontend/src`)

| Folder | Purpose |
|---|---|
| `app/` | Router (data router, React Router 8), QueryClient |
| `components/ui/` | Design system components |
| `components/brand/` | Logo geometry and components |
| `features/<name>/` | API hooks and feature components (`site/useSiteInfo`) |
| `layouts/` | `StorefrontLayout`, header, announcement bar, footer |
| `pages/` | Route pages, 404/500 |
| `lib/` | `api.ts` (fetch client), `cn`, `usePageTitle` |
| `i18n/` | i18next setup and `en.json` |
| `styles/` | Tailwind 4 theme tokens and base styles |

Data flow: component → TanStack Query hook → `lib/api.ts` (`/api/v1`, same-origin cookies, CSRF header, Problem Details → `ApiError`). Zustand only for UI state (toasts).

The admin interface (Phase 7) is a separate bundle under `/admin`.
