# Launch checklist

Everything between today and an open shop. How to do each server step is in [deployment.md](deployment.md).

**Who:** *Owner* = you. *Session* = a coding session with Claude. *Lawyer*, *Accountant*, *French* = a qualified person outside the project.

Do the sections in order. **Real orders only when every box in sections 1 to 5 is ticked.**

## 1. Fixes in the code: done

- [x] All 102 findings of the code review are fixed, each important one with a test (2026-12-22, D142 to D149). What they were: [EXPERIENCE.md](../EXPERIENCE.md)
- [x] The last checks before opening (D150)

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
| ☐ | French: the site (about 1,250 texts), emails, policies, FAQ, category names, filters, invoices and tax names, the language switch for screen readers | French | The six points below ticked |
| ☐ | Whether Quebec's language rules are met. Still English on French pages: brand descriptions, materials, specifications, staff-written campaigns | Lawyer | Accepted, or a session adds French fields |

**For the French speaker**
- [ ] `frontend/src/i18n/fr.json`: tone ("vous" throughout), checkout and payment wording, size words ("pointure", "largeur"), rewards, releases and draws ("tirage", "inscription")
- [ ] Error messages: `backend/src/main/resources/i18n/errors.fr.txt`
- [ ] Emails: every `l.t("…", "…")` in the backend's mail classes, subjects especially
- [ ] Policy pages, FAQ, homepage and footer texts (migration V23, editable in the admin), category names (`nameFr` in `seed/catalogue.json`) and filter labels (`ProductListService`)
- [ ] Invoice labels and tax names: TPS, TVH, TVP, TVQ (`InvoiceService`)
- [ ] The language switch for screen readers: "Passer en English" / "Switch to Français"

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
| First visits to home, lists and products take about 2.4 to 2.6 s on a slow phone; the target is 2.5 s | Prepare these pages in advance (D125) |
| Search engines that do not run scripts see the page title but no content; unknown addresses answer 200 | The same work (D123) |
| One server: a short outage when it restarts or fails, up to an hour of orders lost if it is destroyed | A managed database and a second server |
| Customers pay to mail returns; refused items go back by arrangement (D74) | A carrier account for prepaid labels |
| "Other carrier" shows only as "Carrier" | A name field |
| Photos are uploaded through the server and stored on it (D18, D51) | Direct uploads to Cloudinary |
| The shop does not react to bounced email itself (D136) | Connect SES's messages |
| Spring Boot 4.2 is free until 2027-12-31 (D131) | Plan the next version by mid-2027 |

Test orders, accounts and products left by the browser tests exist only in the local development database. The real shop starts empty and refuses demo accounts, so nothing needs cleaning up.
