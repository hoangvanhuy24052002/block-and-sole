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
