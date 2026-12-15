# Progress

Legend: `[x]` done and verified · `[~]` partly done · `[ ]` not started.

## Foundation

### Phase 1: Repository, infrastructure, design system ✅ (2026-12-15)
- [x] Repository layout, `.gitignore` (references excluded), `.gitattributes`, `.env.example`
- [x] Docker Compose: PostgreSQL 17, Redis 8, Mailpit; `app` profile runs backend and frontend in containers
- [x] Spring Boot 3.5.16 backend: Web MVC, Security, JPA, Validation, Actuator, Mail, Cache, Redis, Spring Session, Flyway, OpenAPI
- [x] Flyway `V1__foundation.sql`: `pg_trgm`, `setting` table with store details
- [x] First vertical slice: `GET /api/v1/site` (settings → service with Redis cache → controller → storefront header/footer)
- [x] Error handling: RFC 9457 Problem Details with `code`, `requestId`, field `errors`; safe 500s
- [x] Security baseline: closed by default, SPA CSRF cookie, HttpOnly/SameSite=Lax session cookie, Problem Details for 401/403
- [x] Request ID filter (`X-Request-Id`, MDC); structured ECS logs outside dev
- [x] Redis outage falls back to PostgreSQL (verified manually by stopping Redis)
- [x] React + TypeScript strict + Vite + Tailwind 4 + Router + Query + i18n
- [x] Design system: tokens, type, spacing, buttons, inputs, select, checkbox, badges, cards, dialog/drawer, dropdown menu, toasts, skeleton, empty and error states, block-grid size picker (`/design-system` in dev)
- [x] Original logo: block-grid wordmark and square mark, light and dark, favicon
- [x] Storefront layout: skip link, announcement bar (from API), black header that slims on scroll, footer; 404 and 500 pages
- [x] Homepage: light split campaign hero (off-white headline panel, curb brand panel) and "Built on the block" brand section
- [x] CI: GitHub Actions for backend (`mvnw verify` with Testcontainers) and frontend (types, lint, tests, build)
- [x] Docs: AGENTS.md, README, architecture, database, API, setup, design system, decisions
- [x] Tests: backend 14 integration tests; frontend 17 tests
- [x] Checked in the browser at 1440px and 360px; console clean; dialog keyboard flow checked

## Priority 1: Storefront
- [ ] Phase 2: Catalogue, image storage, image manifest and seed images, homepage, navigation, product lists, filters, smart search, product page
- [ ] Phase 3: Registration, login, verification, reset, profile, addresses, permissions, staff MFA, wishlist
- [ ] Phase 4: Locations, stock, reservations, cart, guest cart merge
- [ ] Phase 5: Pricing, tax, coupon engine, shipping, Stripe, webhooks, orders, order email
- [ ] Phase 6: Order history, tracking, invoices, reviews and ratings

## Priority 2: Business management
- [ ] Phase 7: Admin shell, products, categories, brands, add-a-shoe flow, image manager, CSV, audit log
- [ ] Phase 8: Inventory, warehouses, transfers, suppliers, purchase orders
- [ ] Phase 9: Orders, picking, packing, shipping, pickup queue, refunds, customers, staff
- [ ] Phase 10: Promotions, gift cards, homepage content, settings, dashboard, analytics

## Priority 3: Advanced
- [ ] Phase 11: Returns and exchanges
- [ ] Phase 12: Rewards program
- [ ] Phase 13: Releases, reminders, purchase limits, draws
- [ ] Phase 14: Store locator, support tickets, in-app notifications
- [ ] Phase 15: Email campaigns, sales reports

## Launch
- [ ] Phase 16: French, accessibility, security, performance, SEO, full end-to-end run
- [ ] Phase 17: Production Dockerfiles, deployment guide, backup and restore, Spring Boot 4 upgrade decision, launch checklist

## Carried forward (open items from earlier phases)
- [ ] Playwright (screenshots at 1440/360 saved to `docs/screenshots/`, axe checks) starts in Phase 2 with the first reference-matched pages. Needs a one-time browser download.
- [ ] Redis outage adds up to ~4 s per cached call (2 s get + 2 s put timeouts). Add a short-circuit for repeated cache failures before launch (Phase 16).
