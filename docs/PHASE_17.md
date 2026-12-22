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

---

# 17c plan: backups, deployment guide, launch checklist

**Status:** approved with the recommended choices A–D and built (2026-12-22). The owner stopped task 5 partway; task 7's full checks passed. What is left of task 5 is in docs/testing.md, part 2.

**Goal:** the shop can be rebuilt on an empty server from its backups, proven by doing it, and the owner has one guide to run it and one list to open it.

**Method:** done in this session on `main`, no commits until the owner says so. No real server or AWS account: those steps are the owner's and go on the checklist.

## Found while planning
- **A restored database repeats work.** Emails, refunds and campaigns that were waiting when the copy was made would go out again. Stripe ignores a repeated refund only for about a day. So a restore holds them until a person has compared the shop with Stripe.
- **A practice restore could write to real customers.** The drill runs only in the rehearsal set-up, whose email goes to a local inbox and which has no Stripe keys.
- **Bags, orders and accounts are in PostgreSQL; sign-ins are in Redis.** Redis is not backed up: after a restore everyone signs in again.
- **Two secrets cannot be recovered from a backup:** the backup password (without it no copy can be read) and `MFA_ENCRYPTION_KEY` (without it staff set up two-step again). Both belong in the owner's password manager.
- Someone who takes over the server could also delete its backups, unless S3 keeps deleted files for a while.

## Choices for the owner
| | Recommended | Other |
|---|---|---|
| **A. Protect backups from a hacked server** | S3 keeps deleted and overwritten files 30 more days, and the server's key cannot remove those | Delete at once: simpler, but whoever controls the server can erase every backup |
| **B. Hear about a missed backup** | Healthchecks.io (free for this use): it emails the owner when the hourly signal stops, even if the whole server is down. It receives only the signal, no shop data | Nothing extra: the owner looks at the backup list weekly |
| **C. Review findings that must be fixed before opening** | C1–C3 and the findings about payments, refunds, prices and stock (I1–I21); the rest soon after | Only C1–C3 |
| **D. Privacy page** | Add a sentence in both languages: deleted data can stay in encrypted backups for up to about four months (3 monthly copies plus A). Still marked "needs legal review" | The owner writes it in Settings |

Settled without asking (say so if wrong): a backup also runs before every update; a practice restore every three months; no copy outside AWS.

## Constraints
- D129 stands: hourly, encrypted before leaving the server, separate S3 bucket in Montreal, 24 hourly, 30 daily, 3 monthly.
- One copy holds the database and both upload folders together. The database is copied first, so every file it mentions is in the same copy.
- A failed or partial database copy never counts as a backup.
- A restore refuses to overwrite a shop that has data unless told to in words, and keeps the old database until the new one works.
- No password or key in a log, a command line, an image or the repository.
- Only migration V25 (choice D). It must work with the previous version of the app (D130).

## Task 1: Backup
**Files:** create `deploy/backup.sh`, `deploy/block-and-sole-backup.service`, `deploy/block-and-sole-backup.timer`; change `compose.prod.yaml`, `deploy/env.example`

- [ ] `backup` service in `compose.prod.yaml` behind a profile, so `up` does not start it: restic 0.20.0 pinned by digest, uploads mounted read-only, its own volume for the database copy, the `web` network only.
- [ ] `backup.sh`: `pg_dump` in custom format to that volume, check it with `pg_restore --list`, one restic snapshot of all three, remove the local copy, apply 24/30/3, send the signal (choice B) only when everything worked. Never two at once.
- [ ] Settings: `BACKUP_REPOSITORY`, `BACKUP_PASSWORD`, `BACKUP_AWS_ACCESS_KEY_ID`, `BACKUP_AWS_SECRET_ACCESS_KEY`, `BACKUP_PING_URL` (may be empty). Without the first four the script stops with a clear message; the shop itself still runs.
- [ ] Timer: every hour, catches up after the server was off. Weekly: restic checks the stored data.

## Task 2: Restore
**Files:** create `deploy/restore.sh`

- [ ] `restore.sh` lists the copies; `restore.sh <copy>` restores one: stop the backend, restore into a new database, check it, swap it in, put the uploads back with the right owner, clear Redis, hold waiting emails, refunds and campaigns, start the shop, print what is held and how to release it.
- [ ] If any step before the swap fails, the shop comes back as it was.

## Task 3: Updates and going back
**Files:** `deploy/update.sh`

- [ ] `update.sh` makes a backup first and stops if that fails.
- [ ] Test the previous release against the newer database, so the guide can say when going back needs a restore and when it does not.

## Task 4: Privacy page (choice D)
**Files:** `V25__privacy_backups.sql`, a test

- [ ] Adds the sentence in English and French only where the owner has not edited the text; "reviewed" stays off.

## Task 5: The drill, on the rehearsal copy with a stand-in for S3
**Files:** `deploy/compose.rehearsal.yaml`

- [ ] First day of an empty shop, plus an order, a support ticket with an image, a waiting email and a waiting refund.
- [ ] Back up, change data and files, back up again. Delete the whole shop: containers and every volume.
- [ ] Restore on empty volumes and compare: row counts of every table, checksums of every upload, the owner signs in with the same two-step code, the private image is still private, held messages are not sent.
- [ ] Restore the older copy: the later change is gone.
- [ ] Must fail safely: wrong backup password, S3 unreachable, disk full during the database copy, two backups at once, a broken copy, restore over a running shop. No signal is sent and the shop keeps running.
- [ ] The kept copies follow 24/30/3 (tried with made-up dates). Time the restore and write it in the guide.
- [ ] Remove the rehearsal by its own project name.

## Task 6: Guide and checklist
**Files:** create `docs/deployment.md`, `docs/launch-checklist.md`; change README

- [ ] `deployment.md`: accounts and what each is for; server, firewall, IPv4 only; domain and SES records; S3 bucket and the smallest possible key; secrets and where they live; first start and first administrator; first release tag; updates; "Going back"; backups; the restore drill, step by step with what we saw; logs; what to do when the shop is down.
- [ ] `launch-checklist.md`: every open item in PROGRESS and the owner's list, each with who does it, how to check it, and whether it must be done before opening. Choice C included, each finding in a line of its own.
- [ ] Follow the guide's commands on the rehearsal where they can run here; mark the ones only a real server can prove.

## Task 7: Checks and docs
- [ ] Backend `verify`; frontend typecheck, lint, tests, build; `npm run e2e`.
- [ ] DECISIONS (D138 on), PROGRESS, AGENTS, setup, database, README, NEXT_SESSION. Report, suggest a commit message, stop.

## Most likely to go wrong unnoticed
1. Backups stop and nobody notices until one is needed. *Choice B; the signal is sent only after a full success.*
2. A backup that cannot be restored. *Task 5 restores it; the guide repeats the drill every three months.*
3. Refunds paid twice after a restore. *Held, tasks 2 and 5.*
4. The backup password exists only on the lost server. *First line of the guide's backup section and a "before opening" item.*
5. A restored copy on a test machine writes to customers. *Rehearsal set-up only.*

## Downloads
| What | Source | Size |
|---|---|---|
| `restic/restic:0.20.0` (the backup tool, also used on the server) | Docker Hub | 20.2 MB |
| `versity/versitygw:v1.12.0` (stand-in for S3, tests only) | Docker Hub | 39.2 MB |

No new Maven or npm library. Rebuilding the images should reuse what Docker kept from 17b.
