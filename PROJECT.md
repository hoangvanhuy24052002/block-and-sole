# PROJECT.md: how it was built, step by step

Block & Sole is a complete online shoe shop for Canada: storefront, checkout, stock, orders, returns, rewards, limited releases, email campaigns and an admin area, in English and French.

It was built with Claude Code between 14 and 22 December 2026, in 17 phases, by one person giving direction in plain language.

**Status:** built and tested, not open for business. Real payments, real email and the real server have not been tried. See [what is left](#what-is-left).

| | |
|---|---|
| Backend | Java 21, Spring Boot 4.2, PostgreSQL 17, Redis 8 |
| Frontend | React 19, TypeScript, Vite, Tailwind CSS |
| Runs on | Docker Compose; planned for one Linux server |
| Size | About 58,000 lines of backend code and tests, 40,000 of frontend, 30 database migrations |
| Tests | 458 backend, 233 frontend, 51 in a real browser |

## The way of working

Every phase went through the same loop:

1. **Read** the specification and the rules.
2. **Ask** the owner about choices that are theirs, with a recommendation.
3. **Build** a thin slice through everything: database, server, page and tests together.
4. **Run** all tests, plus browser checks at computer and phone size and for accessibility.
5. **Write down** decisions and what could not be checked.
6. **Stop** until the owner says "next".

## Step by step

| Step | What was built |
|---|---|
| Before 1 | The specification and the first rules for the AI |
| 1 | Project skeleton, database, design system, logo, automatic tests on GitHub |
| 2 | Catalogue, search with spelling help, filters, product page |
| 3 | Accounts, addresses, wishlist, two-step sign-in for staff |
| 4 | Stock, 15-minute holds, shopping bag |
| 5 | Prices, Canadian taxes, coupons, checkout, Stripe |
| 6 | Order history, tracking, invoices, reviews |
| 7–8 | Admin area, products and photos, warehouses, transfers, suppliers |
| 9 | Packing, shipping, pickup, refunds, customers, staff |
| 10 | Settings, promotions, homepage editor, gift cards, reports |
| 11 | Returns and exchanges |
| 12 | Rewards: points and levels |
| 13 | Limited releases, reminders, purchase limits, draws |
| 14 | Store finder, support tickets, notifications |
| 15 | Email campaigns with consent |
| 16 | French, data download, account deletion, security headers, speed, search engines |
| 17 | Spring Boot 4 upgrade, production setup, encrypted backups, deployment guide |
| Review | A review agent read the whole project: 3 critical, 50 important and 49 minor findings |
| Repairs | All 102 fixed in groups, starting with money, each group fully tested |
| Drills | Backup, restore, update and going back, each run for real on a practice shop |
| Last checks | Libraries, speed, 500 buyers for 15 pairs, every page on a phone, keyboard only |

The commit history follows the same steps: `git log --reverse --oneline`.

## What is left

These need the owner, an account or a professional. The full list, with who does what, is in the [launch checklist](docs/launch-checklist.md).

- Stripe with test cards, then live keys
- Domain, server, email service and the first real backup
- A lawyer for the policy pages, an accountant for sales tax, a French speaker for the French
- Real products, stock counts and photos
- Real iPhones, Safari, Firefox and a screen reader

### Known limits
- Brand descriptions, materials, specifications and staff-written campaigns are English only on French pages (D117).
- Search engines that do not run JavaScript see the right title and description, but an empty page body (D123).
- The home page's main content appears after 2.57 s on a slowed-down phone; the target is 2.5 s.
- A parcel sent with "Other carrier" shows the carrier only as "Carrier".
- Customers pay for posting returns; there are no prepaid labels (D74).
- The Cloudinary photo storage option has not been tried with a real account (D18).
- Browser tests leave some test customers and orders in the local database, because histories cannot be deleted.
- Java stopped by itself twice on the Windows development computer; the cause is unknown ([EXPERIENCE.md](EXPERIENCE.md), 14).

## Older notes

The day-by-day progress log, the full review list and the Phase 17 plan were removed to keep this repository readable. They are still in the history, for example:

```bash
git show 07fc312:docs/PROGRESS.md
git show 07fc312:docs/CODE_REVIEW.md
git show 07fc312:docs/PHASE_17.md
```
