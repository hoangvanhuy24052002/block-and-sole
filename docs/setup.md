# Setup

## Requirements
- Java 21 (Temurin recommended). Maven is **not** needed: use `./mvnw`.
- Node 26 LTS (`frontend/.nvmrc`) with npm.
- Docker Desktop (Compose v2). Backend tests use Testcontainers and need Docker running.

## First run

```bash
git clone <repo> block-and-sole && cd block-and-sole
cp .env.example .env
docker compose up -d                 # PostgreSQL :5432, Redis :6379, Mailpit :1025 / :8025

# terminal 1: API on http://localhost:8080
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev

# terminal 2: storefront on http://localhost:5173
cd frontend
npm install
npm run dev
```

Windows PowerShell: use `.\mvnw.cmd` instead of `./mvnw`.

Open http://localhost:5173. In development also:
- http://localhost:5173/design-system: living design system
- http://localhost:8080/swagger-ui.html: API docs
- http://localhost:8080/actuator/health: health with details
- http://localhost:8025: Mailpit inbox

## Everything in containers

```bash
docker compose --profile app up -d --build
```
App on http://localhost:8088 (nginx serves the SPA and proxies `/api` to the backend).

## Tests

```bash
cd backend  && ./mvnw verify
cd frontend && npm run typecheck && npm run lint && npm test && npm run build
cd frontend && npm run e2e     # Playwright: needs the API and dev server running
```

`npm run e2e` needs the API, the dev server and Docker Compose running: the account tests read emails from Mailpit, grant a staff role with `docker compose exec postgres psql`, and clear the local rate-limit counters in Redis first. The inventory tests add a draft "Stockroom Trainer" test shoe and archive it at the end (its stock movements, the supplier and its purchase order stay). The bag tests put a test product ("Bag Test Runner", brand "Testline") on sale and archive it again when they finish; its picture is the site's logo mark. `npm run e2e` saves screenshots at 1440 and 360 px to `docs/screenshots/` and fails on any axe (WCAG 2.2 AA) violation. First time only: `npx playwright install chromium` (about 1 GB on disk).

## Ports in use?
Change `DB_PORT`, `REDIS_PORT`, `MAIL_PORT`, `MAILPIT_UI_PORT` or `APP_PORT` in `.env`. If you move PostgreSQL, update `DB_URL` too.

## Reset the database
```bash
docker compose down -v && docker compose up -d
```
Flyway recreates the schema on the next backend start.

## Demo data
With the `dev` profile the backend seeds a demo catalogue on start (`SEED_ENABLED=true`): 16 invented brands, 62 products, stock at three locations, homepage sections. It is safe to run again: rows are upserted and unchanged images are skipped.

- **Product images** go in `seed-images/products/`, named as in `docs/IMAGE_MANIFEST.csv`. Prompts are in `docs/IMAGE_PROMPTS.md`. A product stays a draft (hidden) until its required images exist; restart the backend after adding images.
- **Campaign photos** go in `seed-images/campaign/`, each with an entry in `credits.json` (file, alt, source, licence, credit, creditUrl). Without one, the section shows the block-grid design.
- To regenerate the catalogue JSON, manifest and prompts after editing `seed/catalogue.ts`: `node seed/build.ts`.
- Check every stored image is present and readable: `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev -Dspring-boot.run.arguments=--app.verify-images=true` (exits 1 on problems).
- Uploaded images are stored under `backend/data/media` (git-ignored). Files of deleted photos are removed by an hourly job after `app.storage.deleted-image-grace` (default `PT24H`); brand logos need at least `app.storage.logo-min-short-side` px (default 200). Set `STORAGE_PROVIDER=CLOUDINARY` and `CLOUDINARY_URL` to use Cloudinary instead.
- Low stock: a size counts as low at or below `inventory.low-stock-threshold` units available (default 5). Change it with `docker compose exec postgres psql -U blockandsole -c "UPDATE setting SET value = '8' WHERE setting_key = 'inventory.low-stock-threshold'"` until the Settings screen arrives (Phase 10).

## Demo promo codes (local only)
With the `dev` profile the backend also adds demo codes, unless they exist: `WELCOME10` (10% off, once per customer), `SAVE20` ($20 off from $100), `FREESHIP` (free standard delivery), `PAIRUP` (second pair half price) and `MEMBER15` (15% off, signed-in members only). Try them in the bag. Coupons get an admin screen in Phase 10.

## Stripe test payments (local only)
Checkout takes payment through Stripe in **test mode**. Without keys the store works and checkout says payment is unavailable.
1. In the Stripe dashboard (test mode), copy the secret key (`sk_test_…`) and publishable key (`pk_test_…`) into `.env` as `STRIPE_SECRET_KEY` and `STRIPE_PUBLISHABLE_KEY`. Never commit `.env`.
2. Restart the backend. Pay with Stripe's test card 4242 4242 4242 4242, any future date and any CVC.
3. Webhooks are optional locally: after paying, the confirmation page asks Stripe directly. To test webhooks too, add a webhook endpoint for `/api/v1/payments/stripe/webhook` (events `payment_intent.succeeded` and `payment_intent.payment_failed`) through a tunnel or the Stripe CLI, and put its signing secret in `STRIPE_WEBHOOK_SECRET`.

## Demo login and email (local only)

With the `dev` profile the backend also creates three verified demo accounts, unless they exist:

- Customer: `demo.customer@blockandsole.test`
- Staff (role STAFF): `demo.staff@blockandsole.test`. The first sign-in asks you to connect an authenticator app (scan the QR code with your phone). To move to another phone later, use Security, then "Connect a new authenticator".
- Admin (role ADMIN): `demo.admin@blockandsole.test`. Same two-step set-up on first sign-in; then open http://localhost:5173/admin (or "Admin" in the account menu) for brands, categories, review moderation and the audit log.
- Password: the value of `DEMO_PASSWORD` (default in `application-dev.yml`; set it empty to skip the account)
- All three use the same password.

The demo customer also gets three demo orders, BS-DEMO0001 (confirmed, can be cancelled), BS-DEMO0002 (shipped, Canada Post tracking link) and BS-DEMO0003 (delivered), and the first 12 products get demo reviews labelled "Demo review". Guest tracking works with an order number and the demo customer's email at `/track-order`.

The seeder only runs with `SEED_ENABLED=true` in the dev profile, so the accounts never exists in production.

Every email (confirm email, reset password, password changed, sign-in paused, email change, two-step sign-in notices) is queued in the `outbox_message` table and delivered within about 5 seconds. Locally it lands in Mailpit at http://localhost:8025. Links in emails use `APP_PUBLIC_URL` (http://localhost:5173 in dev, http://localhost:8088 in containers).

## Staff two-step sign-in key
Authenticator secrets are encrypted with `MFA_ENCRYPTION_KEY` (32 random bytes, base64; `openssl rand -base64 32`). The dev profile has a built-in public key, so nothing is needed locally. Production must set its own in the secret store: without it the backend does not start. Changing the key makes every connected authenticator unusable, so staff would need to set theirs up again.
