# Launch checklist

Everything between today and an open shop. How to do each server step is in [deployment.md](deployment.md).

**Who:** *Owner* = you. *Session* = a coding session with Claude. *Lawyer*, *Accountant*, *French* = a qualified person outside the project.

Do the sections in order. **Real orders only when every box in sections 1 to 5 is ticked.**

## 1. Must do before opening: fixes in the code

From [CODE_REVIEW.md](CODE_REVIEW.md), which says where each problem is. Who: *Session*, each fix with a test that failed before it. Start once Phase 17 is committed.

**Critical**
- [x] **C1** A customer can be charged and get no order or no gift card
- [x] **C2** A draw winner loses the pair held for them by buying something else
- [x] **C3** A password reset does not cancel a pending email change, so someone with the old password can still take the account

**Payments and refunds**
- [x] **I1** One pair too many can be sold when a payment lands just as its hold ends
- [x] **I2** The refund of a cancelled order can be missed
- [x] **I3** "Edit details" or a reload blocks customers with their own first order for up to 15 minutes
- [x] **I4** Editing details after a failed first try still pays for the old order
- [x] **I5** An item can be refunded twice
- [x] **I6** Staff can send the same refund twice
- [x] **I7** Typing `1,50` refunds $150
- [x] **I8** Refund and pickup windows ignore cancelled items
- [x] **I9** Failed refunds stop quietly after about 8 hours, while the order says refunded
- [x] **I10** A late payment keeps the coupon discount without using up the coupon, and skips the release limit
- [x] **I11** A late payment keeps both the points discount and the points
- [x] **I12** A draw winner who pays late can be refunded as sold out, or have a second pair held
- [x] **I13** Two checkouts can block each other
- [x] **I14** A failed payment shows "Confirming your payment…" with no way to pay again
- [x] **I15** No test covers a declined card

**Prices and stock**
- [x] **I16** Refunds to a replaced gift card go to the disabled card
- [x] **I17** A promotion can raise the total
- [x] **I18** "First order only" coupons work for returning customers
- [x] **I19** Checkout fails when a free item is last in the bag
- [x] **I20** The product editor's stock step overwrites sales
- [x] **I21** Shoes from a brand that was turned off can still be bought

**Quick protection**
- [x] **I43** Double-clicking Schedule on a new campaign sends it twice
- [x] Confirm that **I41** (a silent mail server), **I42** (uploads over 1 MB) and **I50** (missing yes/no fields) were fixed in Phase 17, and tick them in the review

## 2. Must do before opening: tests

Each test with its steps and what counts as passed is in [testing.md](testing.md).

- [x] Part 2, backup, restore and updates (B1–B20): the tests left over from Phase 17c. Who: *Session*
- [x] Part 3, one new test for each fix in section 1 above. Who: *Session*
- [ ] Part 4, payments by hand with Stripe test cards. Who: *Owner*
- [ ] Part 5, the shop by hand on real phones and browsers. Who: *Owner*
- [ ] Part 6, the real server (R1–R14). Who: *Owner*
- [x] Part 1, all automatic tests on the final code (2026-12-22; again after any later change). Who: *Session*

## 3. Must do before opening: accounts, server and money

| | What | Who | Done when |
|---|---|---|---|
| ☐ | Domain bought, DNS records set, **no AAAA record** | Owner | `dig` answers as in the guide, section 5 |
| ☐ | AWS account with two-step sign-in and a budget alert | Owner | A test alert reached you |
| ☐ | Server, static IP, firewall | Owner | Guide, section 3 |
| ☐ | Amazon SES: domain verified, **production access approved** | Owner | An email to a Gmail and an Outlook address arrives in the inbox, not in spam |
| ☐ | S3 bucket with versioning, the 30-day rule and the small key | Owner | `backup.sh list` shows a copy, and the bucket's rules match the guide, section 8 |
| ☐ | Healthchecks.io connected | Owner | You stopped the hourly timer once and got the email |
| ☐ | **`BACKUP_PASSWORD`, `MFA_ENCRYPTION_KEY` and the whole `.env` in a password manager** | Owner | You opened them on another device |
| ☐ | First release built by GitHub | Owner | Tag `v1.0.0`: both images exist |
| ☐ | Certificates, the bare domain goes to `www`, real visitor addresses in the log | Owner | Guide, section 9, step 5 |
| ☐ | One restore of the **real** backup on your own computer | Owner | A new line in the guide's table, section 13 |
| ☐ | Stripe **test** keys: pay by card, a declined card, a gift card purchase, a refund | Owner | Orders, emails and Stripe agree |
| ☐ | Stripe account activated, live keys and live webhook on the server | Owner | One small real order, paid and refunded |
| ☐ | Library check repeated just before opening: osv.dev and `npm audit` (none found on 2026-12-22) | Session | No known problems, or updated |

## 4. Must do before opening: law, tax and language

| | What | Who | Done when |
|---|---|---|---|
| ☐ | Policy pages in both languages: shipping, returns, privacy (with the sentence on backups), terms, draw rules | Lawyer | Text corrected in the admin, then "reviewed" ticked for each page |
| ☐ | Marketing consent wording and the campaign footer (Canada's anti-spam law) | Lawyer | Confirmed in writing |
| ☐ | Every sales-tax rate and exemption, including British Columbia's for children's footwear | Accountant | Confirmed in writing |
| ☐ | **Children's clothes and shoes.** The shop exempts only children's shoes in British Columbia, from PST. It charges full HST on children's goods in Ontario, Nova Scotia and Prince Edward Island, and PST on children's clothes in British Columbia. Published guidance (CRA GI-063, BC PST 201, Manitoba bulletin 001) describes rebates or exemptions there, some with a size limit. Ask which apply, to which sizes | Accountant, then Session | Answered in writing; if any apply, a session adds them (the tax table cannot yet hold a part of HST or a size limit) |
| ☐ | GST/HST and QST registration, invoice wording, 7 years of records | Accountant | The tax number is in Settings and on an invoice |
| ☐ | French: the site (about 1,250 texts), emails, policies, FAQ, category names, filters, invoices and tax names, the language switch for screen readers | French | The six points under "French for a French speaker" in [PROGRESS.md](PROGRESS.md) ticked |
| ☐ | Whether Quebec's language rules are met. Still English on French pages: brand descriptions, materials, specifications, staff-written campaigns | Lawyer | Accepted, or a session adds French fields |

## 5. Must do before opening: what the shop shows

| | What | Who | Done when |
|---|---|---|---|
| ☐ | Store details in Settings: address, phone, support email, tax number | Owner | Shown correctly in the footer, an email and an invoice |
| ☐ | Real warehouse and stores with opening hours; at least one place that ships online orders | Owner | The store page and checkout show them |
| ☐ | Brands and products, with prices and real stock counts | Owner | Counted, not guessed |
| ☐ | Your own product photos (`seed-images/products/` for the local shop, the admin for the real one) | Owner | No other company's photos |
| ☐ | Hero and running campaign photos without another brand's marks (D16) | Owner | The homepage has no empty blocks |
| ☐ | The look compared with the reference pictures once photos exist | Session | Product list and product page checked on phone and computer |
| ☐ | Staff invited, each with only the role they need | Owner | Everyone has two-step sign-in and stored their recovery codes |
| ☐ | At least two administrators: only another administrator can help someone who lost both phone and recovery codes | Owner | Two people can open the admin |
| ☐ | Free delivery, coupons, rewards and gift card settings are what you want | Owner | Read through once in the admin |

## 6. Opening day

- [ ] Owner: `./deploy/backup.sh list` shows a copy from the last hour, and Healthchecks.io is green
- [ ] Owner: order as a guest and as a member, on a phone and a computer, in English and French: delivery, pickup, refund
- [ ] Owner: the order email, a support message and a password reset arrive
- [ ] Owner: take the shop's address to someone who has never seen it, and watch them buy
- [ ] Session: measure speed on the real server (`npm run speed`)

## 7. The first weeks

- [x] Session: the other review findings: I22 to I40, I44 to I49 and the minor ones (done before opening, 2026-12-22)
- [ ] Owner, weekly: bounces and complaints in SES, failed payments in Stripe, disk space, warnings in the log
- [ ] Owner: make DMARC stricter after a few weeks without problems
- [ ] Owner, every three months: a practice restore (guide, section 13) and Ubuntu, Docker and library updates
- [ ] Owner: note when the server's GitHub token expires

## 8. Known limits, accepted for now

None of these stops the opening. Each could become its own piece of work.

| Limit | Next step if it matters |
|---|---|
| First visits to home, lists and products take 2.9–3.4 s on a slow phone; the target is 2.5 s | Prepare these pages in advance (D125) |
| Search engines that do not run scripts see the page title but no content; unknown addresses answer 200 | The same work (D123) |
| One server: a short outage when it restarts or fails, up to an hour of orders lost if it is destroyed | A managed database and a second server |
| Customers pay to mail returns; refused items go back by arrangement (D74) | A carrier account for prepaid labels |
| "Other carrier" shows only as "Carrier" | A name field |
| Photos are uploaded through the server and stored on it (D18, D51) | Direct uploads to Cloudinary |
| The shop does not react to bounced email itself (D136) | Connect SES's messages |
| Spring Boot 4.2 is free until 2027-12-31 (D131) | Plan the next version by mid-2027 |

Test orders, accounts and products left by the browser tests exist only in the local development database. The real shop starts empty and refuses demo accounts, so nothing needs cleaning up.
