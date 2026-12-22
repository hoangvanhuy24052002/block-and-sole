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
App on http://localhost:8088 (nginx serves the SPA and proxies `/api` to the backend). It runs the dev profile on your local database; for the real setup see "Rehearse production".

## Tests

```bash
cd backend  && ./mvnw verify
cd frontend && npm run typecheck && npm run lint && npm test && npm run build
cd frontend && npm run e2e     # Playwright: needs the API and dev server running
```

`npm run e2e` needs the API, the dev server and Docker Compose running: the account tests read emails from Mailpit, grant a staff role with `docker compose exec postgres psql`, and clear the local rate-limit counters in Redis first. The inventory tests add a draft "Stockroom Trainer" test shoe and archive it at the end (its stock movements, the supplier and its purchase order stay). The campaign tests sign up a guest in the footer, send a campaign to people who never bought (the dev subscribers, all at example addresses in Mailpit) and fill in the store address setting for the run if it is empty (it is put back after). They need the API started with `APP_JOBS_CAMPAIGN_INTERVAL=5s`. The bag tests put a test product ("Bag Test Runner", brand "Testline") on sale and archive it again when they finish; its picture is the site's logo mark. `npm run e2e` saves screenshots at 1440 and 360 px to `docs/screenshots/` and fails on any axe (WCAG 2.2 AA) violation. First time only: `npx playwright install chromium` (about 1 GB on disk).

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
- Support ticket images are private: they are stored under `backend/data/private/support` (`SUPPORT_FILES_ROOT`, git-ignored; the Docker image uses the `private-files` volume) on local disk even when Cloudinary is used, and only the API serves them to the ticket owner and staff. Back this folder up with the database.
- The store locator needs no map key: each store has a Directions link that opens the visitor's own map app. Store details, hours, holiday hours and photos are edited in Admin → Inventory → Stores (dev seed: Queen Street West, Toronto, and Granville Street, Vancouver).
- Support and notification jobs run hourly with the other jobs (`app.jobs.enabled`): resolved tickets close after 14 days, in-app notifications older than 90 days are removed.
- Low stock: a size counts as low at or below `inventory.low-stock-threshold` units available (default 5). Change it with `docker compose exec postgres psql -U blockandsole -c "UPDATE setting SET value = '8' WHERE setting_key = 'inventory.low-stock-threshold'"` until the Settings screen arrives (Phase 10).

## Demo promo codes (local only)
With the `dev` profile the backend also adds demo codes, unless they exist: `WELCOME10` (10% off, once per customer), `SAVE20` ($20 off from $100), `FREESHIP` (free standard delivery), `PAIRUP` (second pair half price) and `MEMBER15` (15% off, signed-in members only). Try them in the bag. Administrators manage them under Marketing → Coupons, with automatic promotions under Marketing → Promotions.

Policy pages (`/help/shipping`, `/help/returns`, `/help/privacy`, `/help/terms`) start as drafts that say "needs legal review". Edit them in Admin → Settings → Policy pages and tick "reviewed" once a legal adviser has approved the text. The Settings screen also shows whether Stripe, its webhook and email are set up; their keys stay in `.env`.

## Stripe test payments (local only)
Checkout takes payment through Stripe in **test mode**. Without keys the store works and checkout says payment is unavailable.
1. In the Stripe dashboard (test mode), copy the secret key (`sk_test_…`) and publishable key (`pk_test_…`) into `.env` as `STRIPE_SECRET_KEY` and `STRIPE_PUBLISHABLE_KEY`. Never commit `.env`.
2. Restart the backend. Pay with Stripe's test card 4242 4242 4242 4242, any future date and any CVC.
3. Webhooks are optional locally: after paying, the confirmation page asks Stripe directly. To test webhooks too, add a webhook endpoint for `/api/v1/payments/stripe/webhook` (events `payment_intent.succeeded` and `payment_intent.payment_failed`) through a tunnel or the Stripe CLI, and put its signing secret in `STRIPE_WEBHOOK_SECRET`.

## Gift cards (local only)
- Buying a card at `/gift-cards` needs Stripe test keys (above). Without them, issue one from the admin: Gift cards → Issue gift card. The code arrives only in the recipient's email: open Mailpit (http://localhost:8025).
- A card that covers the whole order needs no card payment, so checkout works with a gift card even without Stripe keys.
- Too many balance checks from one address (30 in 15 minutes) are refused; `docker compose exec redis redis-cli --scan --pattern 'bs:rl:*' | xargs redis-cli del` clears the counters locally.

## Returns and exchanges (local only)
- A return can be asked for once an order is delivered or picked up: in the account (order → Return or exchange) or as a guest on Track order. Staff handle them in the admin under Sales → Returns; store staff see drop-offs for their store there.
- Mailed returns go to the business address in Settings (Store group). Leave it empty and the approval email asks the customer to reply for the address.
- Refunds of returns go to Stripe like any refund, so they need Stripe test keys; without them the refund task waits in the outbox and retries.

## Rewards (local only)
- Points are posted when an order is marked delivered or picked up, so in local runs they appear after staff mark the shipment delivered or the pickup collected. Confirming a new account's email gives the welcome bonus.
- To give a test account points, open it in the admin (Customers → the customer → Adjust points). Staff accounts, including the demo staff and admin, have no points.
- Rates, level thresholds, the step value, bonuses and expiry are in Settings → Rewards. The expiry and birthday job runs every hour (`app.jobs.rewards-interval`).

## Releases (local only)
- Schedule a release in the admin under Catalogue → Releases: pick a colourway of a draft, coming-soon or live product, set the time (your time zone), pairs per customer, members only and the Elite minutes. A coming-soon product goes live by itself when its first release (or Elite window) opens; a draft product stays hidden until you publish it.
- The release job runs every 15 seconds (`app.jobs.release-interval`): it opens due products and sends "Out now", early access and back-in-stock emails, which arrive in Mailpit (http://localhost:8025).
- To try a release without waiting, move its time in the database, for example: `docker compose exec -T postgres psql -U blockandsole -d blockandsole -c "UPDATE product_release SET release_at = now() - interval '1 minute' WHERE id = 1"` (check the user and database names in `.env`).
- The Elite early window default is in Settings → Rewards ("minutes to buy releases early"); 0 turns it off.
- Draws: choose "Draw" when scheduling and set when entries open. Sign in as a customer with a confirmed email and enter from the product page. To skip the wait, open entries with `UPDATE product_release SET entry_opens_at = now() - interval '1 hour' WHERE id = 1`, then close them with `UPDATE product_release SET release_at = now() - interval '1 minute' WHERE id = 1`; the job draws within 15 seconds (or press "Run draw" in the release's draw panel). Winners find the pair in their bag and the emails arrive in Mailpit. To end a 24-hour hold early: `UPDATE draw_entry SET pay_by = now() WHERE id = …`.
- The draw rules at /help/draws are a draft marked "needs legal review".

## Marketing email (local only)
- Sign up from the footer form on any page: the confirmation email ("Confirm your Block & Sole emails") lands in Mailpit (http://localhost:8025); nothing else is sent until its link is opened. Signed-in customers choose topics on Account → Notifications → Settings; registration and checkout have an unticked box.
- Campaigns: Admin → Marketing → Email campaigns (administrators). Every marketing email must carry the store's mailing address: fill in Settings → Store → Address first, or sending is refused.
- The campaign job runs every minute (`app.jobs.campaign-interval`, env `APP_JOBS_CAMPAIGN_INTERVAL`): it starts scheduled campaigns, queues up to 300 emails a minute and, from 10:00 store time, sends the daily price-drop digest for wishlist items. For e2e runs start the API with `APP_JOBS_CAMPAIGN_INTERVAL=5s`.
- Links in campaign emails go through `/api/v1/email/c/…` (a click count, then the store page). Each email has an unsubscribe link (`/unsubscribe#key=…`) and a `List-Unsubscribe` header for one-click leaving in mail apps; Mailpit shows the header.

## French and privacy (local only)
- French pages are the same addresses under `/fr` (http://localhost:5173/fr). The globe link in the header and footer switches language on the same page; signed in, it also saves the language so emails come in French. The admin stays English (`/fr/admin` opens `/admin`).
- French for admin content: each homepage section, FAQ entry, footer link, policy page, category and product has optional "French" fields in the admin. Empty ones show the English text.
- Account → Privacy: "Download my data" (password again, 3 an hour) and "Delete my account" (password and the word DELETE; refused while an order or return is in progress, and for staff). The goodbye email lands in Mailpit.

## Page tags, security headers and speed (local only)
- What crawlers see: `curl http://localhost:5173/fr/men` shows the filled-in title, canonical and language links (the dev server fills them from the API like nginx does). `/sitemap.xml` and `/robots.txt` work on :5173 too.
- The security headers (Content Security Policy and others) are not sent by the dev server, whose hot reload needs inline scripts. To check the real ones, build and run `npm run build && npx vite preview` (port 4173, proxies to the API on :8080), or the containers (`docker compose --profile app`).
- Speed (D122): with the API running, build, start `npx vite preview`, then `BASE_URL=http://localhost:4173 npm run speed`. It loads home, a list, a product, the bag and checkout three times each on a throttled phone and prints LCP, INP and CLS (also in `test-results/speed.json`). `npm run e2e` leaves it out.

## Demo login and email (local only)

With the `dev` profile the backend also creates three verified demo accounts, unless they exist:

- Customer: `demo.customer@blockandsole.test`
- Staff (role STAFF, store Queen Street West, ST-TOR-01): `demo.staff@blockandsole.test`. The first sign-in asks you to connect an authenticator app (scan the QR code with your phone). To move to another phone later, use Security, then "Connect a new authenticator". In the admin they see the pickup queue and stock for their store.
- Admin (role ADMIN): `demo.admin@blockandsole.test`. Same two-step set-up on first sign-in; then open http://localhost:5173/admin (or "Admin" in the account menu). Admins land on Orders and see every admin page.
- Password: the value of `DEMO_PASSWORD` (default in `application-dev.yml`; set it empty to skip the account)
- All three use the same password.

The demo customer also gets three demo orders, BS-DEMO0001 (confirmed, can be cancelled), BS-DEMO0002 (shipped, Canada Post tracking link) and BS-DEMO0003 (delivered), and the first 12 products get demo reviews labelled "Demo review". Guest tracking works with an order number and the demo customer's email at `/track-order`.

The seeder only runs with `SEED_ENABLED=true` in the dev profile, so the accounts never exists in production.

To add more staff, use Admin → Staff → Invite staff: the person gets an email (in Mailpit locally) with a link that works for 7 days to choose a password. Order emails (shipped, ready for pickup, delivered, refunded) also land in Mailpit. Staff refunds go to Stripe test mode, so they complete only for orders paid with your test keys; without keys they stay "Sending" and are retried.

Every email (confirm email, reset password, password changed, sign-in paused, email change, two-step sign-in notices, staff invitations, order updates) is queued in the `outbox_message` table and delivered within about 5 seconds. Locally it lands in Mailpit at http://localhost:8025. Links in emails use `APP_PUBLIC_URL` (http://localhost:5173 in dev, http://localhost:8088 in containers).

## Staff two-step sign-in key
Authenticator secrets are encrypted with `MFA_ENCRYPTION_KEY` (32 random bytes, base64; `openssl rand -base64 32`). The dev profile has a built-in public key, so nothing is needed locally. Production must set its own in the secret store: without it the backend does not start. Changing the key makes every connected authenticator unusable, so staff would need to set theirs up again.

## Rehearse production
Runs the real setup (`compose.prod.yaml`) on this computer with an empty shop: HTTPS, its own database, no demo data. It has its own project name (`block-and-sole-rehearsal`) and never touches your local database.

1. Copy `deploy/env.example` to `.env.rehearsal` (ignored by Git). Set `SHOP_VERSION=v0.0.1`, `SHOP_HOST=shop.localhost`, `SHOP_BARE_HOST=bare.localhost`, `ACME_EMAIL=nobody@example.com`, `MAIL_HOST=mailpit`, `MAIL_PORT=1025`, and make the three secrets as the file says.
2. In Git Bash, from the repo root:
```bash
export COMPOSE_FILE="compose.prod.yaml;deploy/compose.rehearsal.yaml" COMPOSE_PATH_SEPARATOR=";" COMPOSE_ENV_FILES="$PWD/.env.rehearsal"
docker compose up -d --build --wait
docker compose run --rm backend --app.setup.admin-email=owner@example.com --app.setup.admin-first-name=Avery --app.setup.admin-last-name=Stone
```
3. Shop: https://shop.localhost:8443 (accept the browser's certificate warning). Inbox: http://localhost:8026. Never open it as plain `localhost`: the shop tells browsers "always HTTPS", which would stick to every local project.
4. The whole first day in a browser, including a restart (once per empty shop): `cd frontend && BASE_URL=https://shop.localhost:8443 MAILPIT_URL=http://localhost:8026 npm run rehearsal`. The same two variables work for `npm run speed`, once the test product's warehouse exists (the rehearsal test makes it). Also set `TRUST_CERT` for it, or the browser keeps nothing in its cache and every page looks slower:
```bash
export TRUST_CERT=$(echo | openssl s_client -connect 127.0.0.1:8443 -servername shop.localhost 2>/dev/null | openssl x509 -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | base64)
```
   Compare speed runs only when made on the same computer, plugged in, one after the other.
5. Remove it with its data, in the same terminal: `docker compose -p block-and-sole-rehearsal down -v`. Keep the `-p …` part: without it, in another terminal, the command would delete your local database.

### Backup and restore on the rehearsal shop
In step 1, also set `BACKUP_REPOSITORY=s3:http://s3:7070/backups`, any `BACKUP_AWS_ACCESS_KEY_ID`, and two made-up secrets for `BACKUP_AWS_SECRET_ACCESS_KEY` and `BACKUP_PASSWORD`; leave `BACKUP_PING_URL` empty. Then, in the same Git Bash terminal:
```bash
export MSYS_NO_PATHCONV=1 COMPOSE_ENV_FILES=.env.rehearsal
docker compose --profile backup up -d s3      # stands in for Amazon S3
./deploy/backup.sh && ./deploy/backup.sh list
./deploy/restore.sh latest --replace
```
Step 5 needs `--profile backup` too: `docker compose -p block-and-sole-rehearsal --profile backup down -v`. For the practice with real backups, see "Practice" in [deployment.md](deployment.md).

## First administrator of a new shop
On the server, once, with the shop running:
```bash
docker compose -f compose.prod.yaml run --rm backend --app.setup.admin-email=you@example.com --app.setup.admin-first-name=First --app.setup.admin-last-name=Last
```
It adds the standard categories and emails an invitation that works for 7 days. Run it again if the link expired or the address was wrong. Once someone has accepted, it refuses, and new staff are invited under Admin → Staff.

## Production images
- `backend/Dockerfile` and `frontend/Dockerfile` pin their base images by version and digest, as does `compose.prod.yaml`. To update one: `docker pull <image>:<new tag>`, copy the digest it prints, change tag and digest together, then rehearse.
- The images run as `prod`, which refuses unsafe settings (D132).
