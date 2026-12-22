# Phase 17: production setup, backups, Spring Boot 4, launch checklist

Design and plan (spec section 21, item 17). The owner approved the six choices and the split on 2026-12-21; they are recorded as D126–D131. Work happens on `main`, one part at a time. Nothing is committed or pushed until the owner says so.

## Design

**Why:** the shop works locally, but a clean server today would have no administrator, could not send email, and would run on a framework without free security fixes since 2026-06-30.

**Not in this phase:** Kubernetes, several app servers, server rendering, a monitoring service, or deploying to a real server (needs the owner's accounts and domain).

| Topic | Chosen | Considered | Why |
|---|---|---|---|
| Hosting (D126) | One AWS Lightsail server, Montreal, Docker Compose | DigitalOcean Toronto; managed platform | Usual mail ports are open; uploads can stay on local disk |
| HTTPS (D127) | Caddy in front of nginx | nginx alone with certbot | Renews certificates itself; HTTP/2; nginx keeps the page tags |
| Email (D128) | Amazon SES, Montreal | Postmark | Cheapest; same provider and region as the server |
| Backups (D129) | Encrypted, hourly, separate S3 bucket; 24 hourly, 30 daily, 3 monthly | Nightly; server snapshots only | Lose at most about an hour of orders |
| Releases (D130) | GitHub builds versioned private images; the server pulls them | Build on the server | Builds do not compete with the live shop; rollback is the previous version |
| Framework (D131) | Spring Boot 4.2.1 before launch | After launch; paid 3.5 support | No customers yet; supported free to 2027-12-31 |

**Parts**
- **17a** Spring Boot 4.2.1.
- **17b** Production images, `compose.prod.yaml`, Caddy, SES settings, first-administrator command, startup checks, Brotli and HTTP/2, library advisories, speed run. Metrics stay closed to the internet (there is no Prometheus library today, so the endpoint in `application.yml` answers nothing).
- **17c** Backup and a restore actually run, `docs/deployment.md`, `docs/launch-checklist.md`, README.

17b and 17c get their own plans when their turn comes.

---

# 17a plan: Spring Boot 3.5.16 to 4.2.1

**Goal:** the same shop, with the same API answers, on Spring Boot 4.2.1.

**Approach:** change the build file and settings first, then packages, then behaviour until the existing tests pass unchanged. A test is only edited for a moved package or a renamed method, never to accept a different answer.

**Method:** done in this session, no subagents, no commits.

## Constraints
- Java 21. PostgreSQL 17 and Redis 8 images unchanged. No new migration: V24 stays the last.
- The Spring Boot version stays in one place: the `backend/pom.xml` parent.
- Jackson 3 only (`tools.jackson`). No `spring-boot-jackson2`, no "classic" starters.
- API answers do not change: field names, no null fields, ISO dates, error `code` values.
- No download before the owner's yes.

## Most likely to go wrong unnoticed
1. **Visitor address:** a visitor's own `X-Forwarded-For` must still not change the address used for rate limits. *New test, task 2.*
2. **Session storage:** sessions must still be stored under `bs:session`, and a password change must end the other sessions. *New test, task 2.*
3. **Old data in Redis:** sessions written by 3.5 may not be readable by 4.2; the visitor should be signed out, not get an error page. *Checked by hand, task 4; otherwise a Redis clear becomes a deploy step.*
4. **Stripe webhook JSON:** missing fields must still be ignored safely; Jackson 3 changes how missing values are read. *New test, task 3.*
5. **Unknown or missing JSON fields** in requests must give the same 400 or be ignored as before. *Baseline comparison, task 4.*

## Task 1: Baseline on 3.5.16
- [x] Start Docker Desktop and the three services.
- [x] Run `./mvnw -o verify`; record the test count (expected 311).
- [x] Save answers from the running 3.5 API to the scratchpad: site, navigation, home, a list, search, stores, page tags, sitemap, a 400, a 401, a 404, and health.

## Task 2: Build file, settings, session and address tests
**Files:** `backend/pom.xml`, `application.yml`, `IntegrationTest.java`, `TestcontainersConfiguration.java`, `SecurityConfig.java`, `CacheConfig.java`, `SecurityHardeningTest.java`

- [x] Add to `SecurityHardeningTest`, and run on 3.5 first so they describe today's behaviour:
  - (already covered by `AuthFlowTest.changingThePasswordKeepsThisSessionAndEndsOthers`) `passwordChangeEndsOtherSessions`: sign in twice, change the password in one; the other gets 401, the first still answers 200.
  - `sessionsAreStoredUnderOurPrefix`: after sign-in, Redis has a key starting `bs:session:sessions:`.
  - `visitorCannotChooseTheirAddress`: on a real port, the leftmost `X-Forwarded-For` value is not the one used when a proxy added another.
- [x] `pom.xml`: parent 4.2.1; springdoc 3.3.0; starters `webmvc`, `session-data-redis`, `flyway` replace `web`, `spring-session-data-redis`, `flyway-core`; tests use `webmvc-test`, `security-test`, `testcontainers-junit-jupiter`, `testcontainers-postgresql`.
- [x] `application.yml`: `spring.session.redis.*` becomes `spring.session.data.redis.*`; `server.forward-headers-strategy: native` becomes `server.request.header.forwarded.strategy: web-server`.
- [x] Move the renamed Spring Boot imports. `Jackson2JsonRedisSerializer` becomes `JacksonJsonRedisSerializer`.

## Task 3: Jackson 3
**Files:** the 9 main and 29 test files that import `com.fasterxml.jackson`

- [x] Packages `com.fasterxml.jackson.{core,databind}` become `tools.jackson.{core,databind}`; `JsonProcessingException` becomes `JacksonException`; `asText` becomes `asString`.
- [x] Add to `StripeSignatureTest`: `eventWithoutAnObjectIdIsHandled`, a signed event with no `data.object.id` gives an event whose payment id is null and does not throw.
- [x] Keep today's JSON. If the baseline shows a changed order or default, set that one Jackson option in `application.yml` and note it in D131.
- [x] `./mvnw verify`: all earlier tests plus the four new ones pass. No deprecation warnings from our own code.

## Task 4: The running shop
- [x] Start the API on :8081 with the `dev` profile (seeders run at start). Compare with the task 1 answers: no differences other than times and ids.
- [x] Open the site with a 3.5 session cookie: signed out cleanly or still signed in, never a 500.
- [x] Frontend typecheck, lint, unit tests and build (four at once), then `npm run e2e` against :5174 (49 tests).
- [ ] (waiting for the owner: downloads libraries again) Rebuild the containers (`docker compose --profile app build`) and open :8088.

## Task 5: Docs
- [x] AGENTS (versions), README (status, Spring Boot note), setup, PROGRESS, D131 result, NEXT_SESSION. Report, suggest a commit message, stop for "next".

---

# 17b plan: production setup

**Status:** built and tested. The owner approved the plan, the recommended choices A–D and the downloads. What changed from the plan is listed at the end.

**Goal:** `docker compose -f compose.prod.yaml up -d` on an empty server gives a working, secure shop with no demo data, and one command invites the first administrator.

**Method:** done in this session on `main`, tests first, no commits until the owner says so. No real server, domain, AWS or live email: those are the owner's steps, listed in 17c.

## Found while planning
- nginx 1.29 stopped getting fixes on 2026-05-13. Use 1.30 (stable).
- Categories come only from the demo data, and the homepage tiles look for `men`, `women` and `kids`. A new shop would have an empty menu. Tax rates, settings, policy drafts, FAQ, roles and size charts do come with the database. An administrator can add the first warehouse and stores.
- nginx finds the backend's address once, at start: after a backend update it could keep calling the old one.
- Without a `prod` profile nothing stops a wrong setting (demo data, public key, plain-HTTP cookies).

## Choices for the owner
| | Recommended | Other |
|---|---|---|
| **A. Categories in a new shop** | The set-up command also adds the standard categories in both languages (no products) | Start empty; add each by hand with the exact web names |
| **B. Redis on disk** | Yes: a server restart keeps people signed in | No: a restart signs everyone out |
| **C. Going live with a change** | A version tag (`v1.0.0`) builds the images; one command on the server switches to it | Every push to `main` goes live by itself |
| **D. Bounced email** | Amazon SES's own block list; look at the numbers weekly | Build bounce handling into the shop now |

Settled without asking (say so if wrong): the shop lives at `www.` and the bare domain redirects to it; sized for a 4 GB server; an update makes the shop unavailable for about half a minute; metrics stay closed.

## Constraints
- Java 21, PostgreSQL 17, Redis 8. Next migration would be V25; none is expected.
- Only Caddy opens ports (80, 443). PostgreSQL and Redis are reachable only from the backend.
- No secret in an image, the repository or a log. On the server they live in one `.env` that only its owner can read.
- The local set-up (`docker compose up -d`, `--profile app` on :8088) keeps working. The production file has its own project name, so it never touches the local database.
- Local HTTPS tests use `https://shop.localhost:8443`, never plain `localhost`: the site tells browsers "always HTTPS" and that would stick to every local project.

## Task 1: The app refuses unsafe production settings
**Files:** create `shared/config/ProductionGuard.java` (`@Profile("prod")`), `application-prod.yml`, `ProductionGuardTest.java`, `MailSecurityTest.java`; change `application.yml`, `application-dev.yml`, `BlockAndSoleApplication.java`

- [x] `ProductionGuardTest`, one case each. Start stops with a message naming the setting, never its value, when: demo data is on; the two-step key is empty, the public development key, or not 32 bytes; cookies are not HTTPS-only; the public address is not `https://`; the database or Redis password is empty; Stripe keys mix test and live; an account ending `@blockandsole.test` exists. It starts, with a warning, when Stripe has no keys or `MAIL_TLS` is off.
- [x] `MailSecurityTest`: sending to a mail server without encryption fails, and a server that never answers fails within 10 seconds.
- [x] Mail: `MAIL_TLS` (default true; false in dev and tests) sets STARTTLS enabled and required; 5-second connect, read and write limits.
- [x] Actuator exposes `health` only. Remove Spring's unused generated password from the start-up log.

## Task 2: First administrator and starter categories
**Files:** create `auth/ShopSetupRunner.java`, `catalog/StarterCategories.java`, `ShopSetupTest.java`; change `StaffAdminService.java`, `AccountMailer.java`

- [x] `ShopSetupTest`: creates one INVITED user with role ADMIN, an email with a 7-day link, and an audit entry; the link lets them choose a password; a second run with the same email while still invited sends a new link and the old one stops; any run once an administrator is active is refused; two runs at once make one account; categories are added once, with French names, and never change existing ones; the link is never logged.
- [x] Command: `docker compose -f compose.prod.yaml run --rm backend --app.setup.admin-email=… --app.setup.admin-name="…"`. It starts no web server and no jobs, writes the email to the outbox (the running shop sends it) and exits: 0 when done, 1 with a plain reason.

## Task 3: Images
**Files:** `backend/Dockerfile`, `frontend/Dockerfile`, `frontend/nginx.conf`, create `frontend/scripts/precompress.mjs` and its test; `compose.yaml` (port only)

- [x] Backend: app split into layers (an update downloads only what changed), non-root, `prod` profile by default, health check on readiness.
- [x] Frontend: nginx 1.30, non-root on 8080, health check, looks the backend up again after an update (`resolve`).
- [x] Brotli: the build writes `.br` files with Node's own library; nginx serves them to browsers that accept them. No nginx add-on.
- [x] nginx passes on Caddy's `X-Forwarded-Proto`.
- [x] Base images pinned by version and digest.

## Task 4: Production compose file and Caddy
**Files:** create `compose.prod.yaml`, `deploy/Caddyfile`, `deploy/env.example`, `deploy/compose.rehearsal.yaml` (Mailpit and local certificates)

- [x] Services: caddy, frontend, backend, postgres, redis. Restart unless stopped, health checks, memory limits (backend 1.5 GB, postgres 1 GB, redis 256 MB, frontend and caddy 128 MB each), logs capped at 5 × 10 MB, no extra privileges, read-only file systems where they work.
- [x] Two networks: PostgreSQL and Redis sit on one with no way out to the internet.
- [x] Caddy: certificates by itself, HTTP/2 and HTTP/3, bare domain to `www`, visitors' own `X-Forwarded-For` thrown away.
- [x] Compose refuses to start if a required secret is missing.

## Task 5: Release build
**Files:** create `.github/workflows/release.yml`

- [x] On a tag `v*`: run all backend and frontend checks, then build both images and push them, private, to GitHub's registry as `vX.Y.Z`. Actions pinned by commit. The file is checked here; the first real run is the owner's first tag.

## Task 6: Rehearsal on an empty shop
- [x] Start production on empty volumes at `https://shop.localhost:8443`. Check: every service healthy, no demo data, HTTP goes to HTTPS, HTTP/2 used, `.br` files served, page tags filled, cookies `Secure`, real visitor address counted, only Caddy's ports open.
- [x] Set up the first administrator, accept the emailed link, turn on two-step sign-in, add a warehouse, a brand and a shoe with a photo, and see it in the shop in both languages.
- [x] Restart everything: still signed in, uploads and orders still there. Replace the backend container: the shop comes back without touching nginx.
- [x] Try each forbidden setting once: the container stops with a clear message.
- [x] `npm run speed` over HTTPS; update the table in PROGRESS.
- [x] Remove the rehearsal's containers and volumes, by its own project name only.

## Task 7: Advisories, full checks, docs
- [x] Look up every Maven library at osv.dev (sends public library names and versions, nothing about this shop), and `npm audit`. Fix or record what comes up.
- [x] Backend `verify`; frontend typecheck, lint, tests, build; `npm run e2e` (49) on the usual local set-up; the local containers on :8088.
- [x] DECISIONS (D132 on), PROGRESS, AGENTS, setup, README, `.env.example`, NEXT_SESSION. Report, suggest a commit message, stop for "next".

## Most likely to go wrong unnoticed
1. Everyone shares one address behind the proxies, so one attacker's failed sign-ins block all customers. *Task 6 checks the counted address. IPv6 visitors can look like the server itself in Docker, so the guide (17c) publishes an IPv4 address only.*
2. The first-administrator command used later to take over the shop. *Refused once an administrator is active, task 2.*
3. Pages built by the new version but served with old files after an update. *Task 6 replaces a container and checks.*
4. Brotli files served to a browser that did not ask, or compressed twice. *Task 3 test, both cases.*
5. The rehearsal touching the local database. *Own project name, constraint above.*

## Downloads
| What | Source | Size |
|---|---|---|
| `caddy:2.11.9-alpine` | Docker Hub | 23.6 MB |
| `nginx:1.30.9-alpine` | Docker Hub | 27.2 MB |
| `node:26-alpine` | Docker Hub | 60.3 MB |
| `eclipse-temurin:21-jdk-alpine` | Docker Hub | 177.8 MB |
| `eclipse-temurin:21-jre-alpine` | Docker Hub | 73.1 MB |
| Maven libraries, again, inside Docker | Maven Central | about 125 MB |
| npm packages, again, inside Docker | npm registry | 48.7 MB (261 packages) |

`postgres:17-alpine`, `redis:8-alpine` and Mailpit are already here. No new Maven or npm library. The GitHub Actions run on GitHub, not on this computer.

## What changed from the plan
- No `application-prod.yml`: `application.yml` is already the production default. The guard is an initializer, so it runs before anything connects; the demo-account check is its own class (`DemoAccountGuard`).
- The set-up command takes the first and last name separately (`--app.setup.admin-first-name`, `--app.setup.admin-last-name`): accounts store them that way.
- `FirstAdministratorService` instead of changes to `StaffAdminService` and `AccountMailer`. A second address cancels the first invitation.
- Added: `deploy/update.sh` (choice C's one command), `frontend/nginx-main.conf`, `precompress.ts` instead of `.mjs`, and `npm run rehearsal` (`e2e/rehearsal.spec.ts`), which walks through an empty shop's first day and which the restore test in 17c can reuse.
- Found on the way: nginx refused uploads over 1 MB; a stranger could have stopped a restart by signing up with a demo-looking address (D132).
