# Tests still to do

Every test Block & Sole needs from here on: what to do, who does it, and what counts as passed. What else must happen before opening is in [launch-checklist.md](launch-checklist.md).

**Who:** *Owner* = you. *Session* = a coding session with Claude.

| Part | What | When |
|---|---|---|
| 1 | Automatic tests | Before every commit and release |
| 2 | Backup, restore and updates: the unfinished tests | **Before opening** |
| 3 | A new test for each code fix | **Before opening**, together with the fix |
| 4 | Payments by hand with Stripe test cards | **Before opening** |
| 5 | The shop by hand | **Before opening** |
| 6 | The real server | **Before opening**, once the server exists |
| 7 | Gaps in the automatic tests | Soon after opening |
| 8 | Tests that repeat | After opening, for as long as the shop runs |

If a test fails: write down what you did, what you saw and the time, and do not tick it. Tick it only after it has been repeated and passes.

## 1. Automatic tests: before every commit and release

| Test | Command | Passed when |
|---|---|---|
| Backend | `cd backend && ./mvnw verify` | `BUILD SUCCESS` |
| Types, style, unit tests, build | `cd frontend && npm run typecheck && npm run lint && npm test && npm run build` | No errors |
| Browser, on phone and computer sizes, with accessibility checks | `cd frontend && npm run e2e` | All pass; every phone screenshot is 360 px wide |
| First day of an empty shop | `npm run rehearsal`, see [setup.md](setup.md), "Rehearse production" | Passes. Needed after changes to `deploy`, `compose.prod.yaml`, the Dockerfiles or nginx |
| Page speed | `npm run speed` | No page slower than in [PROGRESS.md](PROGRESS.md). Needed after changes to how pages load |

Run the backend and frontend unit tests one after the other: side by side, the unit tests time out. GitHub repeats the backend and frontend tests at every push to `main`, but **not** the browser tests, the rehearsal or the speed run.

## 2. Backup, restore and updates: before opening

**All passed on 2026-12-22** on the practice shop, with a stand-in for Stripe and for S3. Repeat them after changes to `deploy` or `compose.prod.yaml`.

Who: *Session*, on the practice shop ([setup.md](setup.md), "Backup and restore on the rehearsal shop"). Never on the real one.

Already passed on 2026-12-22: a full restore from nothing, an older copy over a running shop, sign-in and private photos after a restore, and a repaired photo. Failed backups sent no "it worked" signal when the storage was down, the password was wrong or settings were missing.

**After a restore**
- [x] **B1** `restore.sh done <no>` on a held refund: marked as refunded, and nothing is sent to Stripe
- [x] **B2** `restore.sh release <no>`: the refund is sent once. Running it again says nothing is held
- [x] **B3** `done emails` sends nothing; `release emails` sends each held email once, to the local inbox
- [x] **B4** Before `resume`: no email leaves, no order expires, no draw runs. After `resume`: all three work again
- [x] **B5** An order that was unpaid in the copy but paid since: its resent Stripe event makes it paid, and it does not expire
- [x] **B6** `restore.sh cleanup` deletes only the kept old databases

**When a restore goes wrong**
- [x] **B7** A restored shop that does not start: the script puts the old one back by itself, with its data
- [x] **B8** A damaged copy is refused before the running shop is touched
- [x] **B9** The restore is stopped halfway (Ctrl+C): the running shop is unharmed, and a second try works

**When a backup goes wrong.** Each time: a clear message, no signal, and the shop keeps running.
- [x] **B10** The disk fills up while the database is copied
- [x] **B11** The storage does not answer: it gives up after about 2 and a half minutes
- [x] **B12** Wrong password, and missing settings: the message names the setting, never its value
- [x] **B13** Two backups at once: the second waits, then both are complete
- [x] **B14** The server stops during a backup: the next one works and deletes the unencrypted database copy the stopped one left on the server

**Keeping and checking copies**
- [x] **B15** With made-up dates over 6 months: the last 24 hours, 24 hourly, 30 daily and 3 monthly copies stay, the rest go
- [x] **B16** `backup.sh check` passes on good copies and reports a file damaged on purpose

**Updates and going back**
- [x] **B17** `update.sh` makes a backup first. If it fails, the shop stays on the old version and `.env` is unchanged
- [x] **B18** `--without-backup` skips only the backup
- [x] **B19** The version before 17c runs on the newer database: sign in, open a product, place an order
- [x] **B20** An update to a version that does not start: the message says what to do, and going back works

## 3. A new test for each code fix: before opening

Who: *Session*. Write each test first and see it fail, then fix the problem. Details are in the code review (`CODE_REVIEW.md`).

**Critical**
- [x] **C1** The first delivery of a Stripe message fails and the second succeeds: the order is paid once. The same for a gift card. A payment that succeeds while the order is being cancelled is refunded or honoured, never lost
- [x] **C2** A draw winner buys socks: the won pair stays held. Then they buy the pair: the win is used
- [x] **C3** After a password reset, a password change or a confirmed email change, an older email-change link no longer works

**Payments and refunds**
- [x] **I1** Payment arrives in the same second the hold ends, with one pair left: never two sold
- [x] **I2** A cancelled order that was paid is refunded, also when the first try fails
- [x] **I3** A customer goes back, edits details and orders the last pair again: allowed
- [x] **I4** Address or gift card recipient changed after a failed try: the new details are used
- [x] **I5** Staff refund an item, then the item is cancelled: refunded once
- [x] **I6** The same refund sent twice (double click, reopened window, retry): refunded once
- [x] **I7** `1,50`, `1.50`, `1,500` and `1,500.00` in the refund box: the right amount, or a clear refusal
- [x] **I8** An order with one cancelled item: refund and pickup windows show only what is left
- [x] **I9** A refund that keeps failing is shown to staff and can be sent again
- [x] **I10** Late payment with a coupon and a release limit: the coupon is used up, the limit holds
- [x] **I11** Late payment with points: the points are taken once
- [x] **I12** A draw winner pays late: one pair, or one full refund
- [x] **I13** Two shoppers check out the same two sizes in opposite order, many times: both finish
- [x] **I14** A failed payment offers "try again", and the second try works
- [x] **I15** Card declined, then accepted: paid once, stock taken once

**Prices and stock**
- [x] **I16** Refund to a gift card that was replaced: the money is on the new card
- [x] **I17** No promotion ever makes the total higher, delivery included ($95 to $105 bags)
- [x] **I18** A returning customer cannot use a "first order only" coupon, signed in or as a guest with the same email
- [x] **I19** A free item last in the bag, with points and a stackable code: checkout works
- [x] **I20** A pair is sold while the stock step is open: saving does not bring it back
- [x] **I21** A brand is turned off while its shoe is in a bag and a wishlist: it cannot be bought

**Quick protection**
- [x] **I43** Double-clicking Schedule makes one campaign
- [x] **I41, I42, I50** Confirm the existing tests cover a silent mail server, uploads over 1 MB and missing yes/no fields

After these fixes, run part 1 completely and part 4 again.

## 4. Payments by hand: before opening

Who: *Owner*, first with Stripe **test** keys ([setup.md](setup.md), "Stripe test payments"). Any future date and any 3 digits work. After each one, compare the order page, the email, the admin and Stripe.

| | Card | Expect |
|---|---|---|
| ☐ | 4242 4242 4242 4242 | Paid, confirmation email |
| ☐ | 4000 0000 0000 0002 | Declined, clear message; then paying with 4242… works |
| ☐ | 4000 0000 0000 9995 | "Insufficient funds" |
| ☐ | 4000 0025 0000 3155 | The bank's extra check opens; try both accepting and refusing it |

- [ ] **P1** Buy a gift card, find the code in the email, pay an order partly with it and partly by card
- [ ] **P2** Close the browser right after paying: the order still becomes paid
- [ ] **P3** Press Pay twice quickly: one order, one payment
- [ ] **P4** Leave checkout for 20 minutes: the order expires and the pair is for sale again
- [ ] **P5** Partial refund, full refund, and cancelling before packing: right amounts in Stripe, once each
- [ ] **P6** Return one pair for money and exchange another
- [ ] **P7** Pay in French: the messages, the return page and the email are French
- [ ] **P8** With **live** keys on the real server: one small real order with your own card, then refund it

## 5. The shop by hand: before opening

Who: *Owner*. On your own phone and a computer, in English and in French.

- [ ] **S1** iPhone Safari, Android Chrome, and Chrome, Edge, Firefox and Safari on a computer: home, list, product, bag, checkout. The automatic tests use only Chromium
- [ ] **S2** Create an account, confirm the email, sign out, reset the password, sign in
- [x] **S3** (2026-12-22, on a copy of the dev shop) Search with a spelling mistake; filter by size, brand and price; sort
- [ ] **S4** Totals and tax for one address in Ontario, Quebec, British Columbia and Alberta, against the accountant's figures. Include children's shoes in British Columbia. *The arithmetic was checked on 2026-12-22 and is right for the rates in the shop; whether children's goods need more exemptions is the question for the accountant in the [launch checklist](launch-checklist.md), section 4*
- [x] **S5** (2026-12-22, on a copy of the dev shop) Delivery just under and just over the free limit, express, and pickup in store
- [ ] **S6** Fulfil an order as staff: pack, ship with a tracking number, deliver. Then a pickup order
- [ ] **S7** Store staff see only their own store
- [ ] **S8** A release opens on time with its limit; a draw picks winners and passes an unpaid pair on
- [ ] **S9** Sign up for emails, confirm, get a campaign, leave with one click: nothing more arrives
- [ ] **S10** Contact form and a ticket with a photo taken on a phone, held upright
- [ ] **S11** Download your data, then delete the account
- [ ] **S12** Checkout with the keyboard only, and with a screen reader (VoiceOver or NVDA). *Keyboard from the product page to the payment step passed on 2026-12-22; left are the card form, which needs the Stripe test keys, and the screen reader*
- [ ] **S13** Every email read in Gmail and Outlook, on a phone and a computer
- [ ] **S14** Someone who has never seen the shop buys something while you only watch

## 6. The real server: before opening

Who: *Owner*, with a *Session* if you like. Steps are in [deployment.md](deployment.md).

- [ ] **R1** The first release builds at GitHub, and the server downloads it
- [ ] **R2** The address has a valid certificate; the bare domain goes to `www`; <https://www.ssllabs.com/ssltest/> gives an A
- [ ] **R3** From outside, only ports 80 and 443 answer, and 22 only from your address
- [ ] **R4** nginx's log shows real visitor addresses. Ten wrong passwords from one phone do not block another
- [ ] **R5** Emails arrive in Gmail and Outlook, not in spam, and show SPF, DKIM and DMARC as passed
- [ ] **R6** The Stripe webhook shows only successful deliveries
- [ ] **R7** The first real backup is in S3. The server's key **cannot** delete an old version of a file
- [ ] **R8** The hourly and weekly timers run, also after `sudo reboot`; the shop comes back and you are still signed in
- [ ] **R9** Stop the hourly timer for 3 hours: Healthchecks.io emails you. Start it again
- [ ] **R10** Update to a second version with `update.sh`, then go back
- [ ] **R11** Restore the **real** backup on your own computer and note the time in the guide
- [ ] **R12** `npm run speed` against the real address; note the numbers in PROGRESS
- [ ] **R13** Library check: osv.dev for the backend and `npm audit` for the frontend, no known problems. *Clean on 2026-12-22; repeat just before opening*
- [x] **R14** A busy moment, such as a release: many visitors at once on a copy of the server, never on the live shop. No errors, no pair sold twice, memory stays under its limits. *Done on 2026-12-22 on the practice shop, held to about the size of the server, with a stand-in for Stripe: 500 shoppers for 15 pairs gave exactly 15 paid orders. Pages took 3 to 12 s at that peak and 1 to 2 s with 150 shoppers. Right after a restart 11 requests timed out, so do not restart or update just before a release*

## 7. Gaps in the automatic tests: soon after opening

Who: *Session*.

- [x] **G1** Two checkout requests at truly the same moment (the current test sends them one after the other)
- [x] **G2** A payment whose amount does not match the order
- [x] **G3** Tests that depend on what other tests leave behind, such as the stock tests
- [x] **G4** Browser checks that can never fail, and tests that leave accounts and products behind
- [x] **G5** The draws test uses up one pair of stock each run
- [ ] **G6** Real card payments in the browser tests with Stripe's test mode; today they use a stand-in
- [ ] **G7** The browser tests in Safari's and Firefox's engines (needs a download)
- [ ] **G8** The browser tests at GitHub before each release, not only by hand
- [x] **G9** A test for each remaining finding of the code review as it is fixed: I22 to I40, I44 to I49 and the minor ones
- [ ] **G10** Backup and restore as one automatic drill, so it runs after every change to `deploy`

## 8. Tests that repeat

| How often | Who | Test |
|---|---|---|
| Every release | Session | Part 1 completely; then on the live shop: home, a product, sign-in, and a bag up to the payment step |
| Every week | Owner | Healthchecks.io is green; failed payments in Stripe; bounces in SES; disk space; warnings in the log |
| Every month | Owner | Place and refund one small real order. Count a few sizes on the shelf against the admin |
| Every 3 months | Owner | **Practice restore** of the real backup ([deployment.md](deployment.md), section 13). Library check (R13). Sign-in with a recovery code |
| Every 3 months | Session | Speed run, and the shop on the newest phone browsers |
| Every year | Owner | Tax rates with the accountant, policy pages with the lawyer, who has staff access, a practice of "the server is gone" from start to finish |
| Before a big release or sale | Session | R14, a fresh backup, and the release rehearsed on the practice shop |
| After a PostgreSQL, Redis, Java or Spring Boot update | Session | Part 1, the rehearsal, and B1 to B8 |
