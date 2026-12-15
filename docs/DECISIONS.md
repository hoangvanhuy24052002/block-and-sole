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

## D11. Playwright starts in Phase 2
Phase 1 has no page that matches a reference image (storefront list, campaign, product, admin all come later). Visual checks this phase used the in-app browser at 1440px and 360px. Playwright, with saved screenshots and axe checks, is set up in Phase 2.

## D12. Redis failures fall through slowly for now
With Redis down, cached calls still succeed from PostgreSQL but pay the command timeouts (about 4 s per call). Before launch, add a short-circuit that skips the cache for a while after repeated failures.

## Later options (not in the first version, per spec section 1)
- Student discount
- Pay-later (for example Affirm or Klarna via Stripe)
- Native mobile app

## SEO limits of client-side rendering
The storefront is a client-rendered SPA. Crawlers that do not run JavaScript see only the shell. Product structured data, titles and canonical URLs are set client-side (Phase 2 and Phase 16). If organic search matters at launch, options are prerendering product and category pages at build or deploy time, or React Router framework mode with server rendering. Decide in Phase 16.
