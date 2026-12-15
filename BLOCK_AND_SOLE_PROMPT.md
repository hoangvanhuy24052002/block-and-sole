# PROJECT: BLOCK & SOLE
## Complete full-stack footwear e-commerce platform

**Stack:** Java 21, Spring Boot 3, React, TypeScript, PostgreSQL, Redis, Docker.

You are the lead engineer on this project, covering architecture, Java, UI/UX, database, DevOps and QA. Build **Block & Sole**, a production-quality sneaker and footwear store for Canada. I am a Java developer and will review your code.

**Base: Foot Locker Canada, https://www.footlocker.ca/en/**

Block & Sole is based on Foot Locker Canada. Use it as the model for **what the store does and how shopping is organized**. Use the four pictures in section 2 for **how it looks**. If they disagree, Foot Locker decides features and shopping flow, and the pictures decide visual style.

| Foot Locker Canada has | Block & Sole builds |
|---|---|
| Menus for gifts, New & Trending, Men, Women, Kids, Brands, Releases, rewards and Sale | Mega menus for New Arrivals, Men, Women, Kids, Sneakers, Clothing, Accessories, Brands, Releases and Sale, plus seasonal links such as Gifts managed in admin |
| Homepage of member offer, big launches, gift guide, brand stories, sale carousel, seasonal picks, categories and top brands | The same kinds of sections in our own order and design, editable in admin |
| Shopping by shoe type, size, price, brand and kids' age group | Filters, size shortcuts, "Under $100" collections and separate kids' age groups |
| FLX Rewards with points, levels and member perks | Block & Sole Rewards, with our own names and values |
| Release calendar and reservations for limited shoes | Releases, reminders and draws |
| Find a Store and store pickup | Store locator, stock by store and pickup |
| Order status, shipping, returns and help | Order tracking, returns, exchanges, FAQ and support tickets |
| Gift cards and balance check | E-gift cards and balance check |
| Student discount, pay-later, mobile app | Not in the first version. List them in `docs/DECISIONS.md` as later options |

When a shopping feature is unclear, check how Foot Locker Canada handles it, then build our own version. If you cannot open the site, use this table.

**Based on, not copied:** never use Foot Locker's name, logo, striped-referee styling, FLX name, photos, wording, code or exact page layouts. A customer must never think Block & Sole is Foot Locker or connected to it.

**Goal:** a real business platform, not a frontend demo. Every customer feature uses a working backend, every admin action persists, and every important transaction is validated on the server.

---

# 1. WORKING RULES

1. Read this whole file first. Inspect the repository; if code exists, preserve what is useful.
2. Create `AGENTS.md` (stack, commands, conventions, key business rules) and `docs/PROGRESS.md` (checklist of all phases). Keep both current.
3. Build **one phase at a time** (section 21). After each: run build and tests, fix failures, update docs, list main files changed, explain how to see the result, then **stop and wait for "next"**.
4. Build vertical slices: migration, service, API, UI and tests together. Do not create all entities or all controllers up front.
5. No dead buttons, placeholder screens, hardcoded product arrays, hardcoded authentication, fake payment success, swallowed errors or critical TODOs.
6. Never claim something works unless you ran it. Say plainly what you could not verify.
7. If something is ambiguous, pick a sensible secure default and record it in `docs/DECISIONS.md`. Ask only when the choice is expensive to undo.
8. Check official documentation for the exact versions in this project. Do not mix Spring Boot 3 and Spring Boot 4 examples.
9. Never commit secrets. Maintain `.env.example`.
10. Suggest a commit message after each phase. Do not push.

**Priority order**

| Priority | Modules |
|---|---|
| **1. Storefront** | Homepage, smart search, cart, wishlist, checkout, accounts, order tracking, reviews |
| **2. Business management** | Admin dashboard, inventory, warehouses, shipping and orders, customers, discounts and coupons, staff permissions, analytics |
| **3. Advanced** | Returns and exchanges, rewards, releases, store locator, notifications, customer support, email campaigns, sales reports |

Finish a priority group before starting the next.

---

# 2. VISUAL DIRECTION

**Slogan:** THE CULTURE. THE COMFORT. THE SOLE.

**Personality:** modern, premium, sporty, urban streetwear, youthful but professional, minimal, trustworthy. It should feel like a sneaker boutique with the depth of a major retailer.

**Reference images** are in `docs/references/`. Reading this Markdown file does not show them to you, so **open each PNG with your file-reading tool before designing anything**, and again before building the matching page. If one will not open, tell me.

### Storefront: `docs/references/storefront.png`
![Storefront reference](docs/references/storefront.png)

Build the product list and homepage grid with this feel:
- White page, generous margins, very little decoration; small breadcrumb above the banner
- Wide, short photo banner with the category title, one sentence and product count at lower left
- One quiet control row: filter left, grid-density icons centre, sort right
- Four columns of tall light grey tiles with the shoe centred low and plenty of space around it
- Small bold name, grey secondary line, then price
- On hover: worn-on-foot photo, previous/next arrows, and colour swatches at the bottom of the tile

### Campaign: `docs/references/campaign.png`
![Campaign reference](docs/references/campaign.png)

Build the homepage hero, campaign and release pages with this feel:
- Two equal photos edge to edge with no gap: a person wearing the shoe, and a close-up of the shoe
- Strong colour comes from the photos (here yellow against violet), not from interface decoration
- Very wide, heavy, white uppercase type: one line running vertically up the left edge, one short title at top right

### Product page: `docs/references/product.png`
![Product page reference](docs/references/product.png)

Build the product page with this feel:
- Thin announcement bar, black header with search left, centred logo and icons right, then a white navigation row
- Gallery fills nearly 60% of the width on pale grey; one huge side-view shoe, round arrows at the edges, small thumbnails at bottom centre, fullscreen button at bottom right
- Buying panel: small brand, large name, price, colour, size-system selector, outlined size boxes six per row, sold-out sizes pale with a diagonal line
- Full-width black "Select size" button, then short delivery notes and a shipping and returns link

### Admin: `docs/references/admin.png`
![Admin reference](docs/references/admin.png)

Build the admin dashboard with this feel:
- Dark fixed sidebar with small group headings, icons and expandable items; slim white top bar with search, alerts and user
- Page title at left, date range and period selector at right
- Two rows of five softly tinted KPI cards, each with icon, large number, label and change
- Full-width daily bar chart, then two equal tables with product thumbnails
- Use our palette and Lucide icons, and text larger than in the reference

**Visual check:** after building each of these pages, take Playwright screenshots at 1440px and 360px, open them next to the reference, list the differences in layout, spacing, scale and type weight, and fix the ones that are not deliberate Block & Sole choices. Save the final screenshots in `docs/screenshots/`.

**Reference files are for design study only.** Never import them into the app, use them as seed images, or deploy them. Add `docs/references/` to `.gitignore` if the repository is public.

Use them for composition, density and mood only. They show other companies' sites: do not copy their logos, names, photos, text or exact layouts.

**How they fit together:** shopping pages stay quiet, campaign pages are loud, and admin is practical. One type family, one palette and one spacing scale tie them together.

**Signature element: the block grid.** Square tiles that echo a city street map. Use it for the size picker (the selected size fills with the accent), the logo mark, category tiles and rewards progress.

**Page direction**
- **Header:** black utility bar with search at left, centred logo, and account, wishlist and bag at right; white navigation row beneath. On scroll it collapses to one slim row.
- **Product list:** wide banner with a short category introduction, then filter at left, grid-density toggle in the centre and sort at right. Cards have no border or shadow: image tile, name, colour count, price.
- **Product page (desktop):** gallery about 60%, sticky buying panel about 40%. The main button reads "Select size" until a size is chosen, then "Add to bag". Sold-out sizes are struck through. On phones the gallery comes first and the button sticks to the bottom.
- **Campaign:** split-screen photography, oversized wide uppercase headline, optional vertical headline, one clear button. On phones, stack the photos and turn vertical text horizontal. Headlines are real HTML text, not part of the image, and must stay readable over the photo.
- **Admin:** charcoal sidebar grouped into Sales, Catalogue, Inventory, Marketing, Customers, Reports and System; KPI cards with change against the previous period; sales chart; top products beside low stock. Tints are soft and always paired with a label.

| Token | Value | Use |
|---|---|---|
| `ink` | `#111214` | Headings, text, primary buttons |
| `charcoal` | `#24272B` | Header, navigation, footer |
| `paper` | `#FFFFFF` | Main background |
| `offwhite` | `#F4F4F1` | Product image background, alternate sections |
| `line` | `#D9DAD5` | Borders and dividers |
| `curb` | `#FFC400` | Accent: selected states, key highlights; always with ink text |
| `brick` | `#B3391F` | Sale prices, errors |
| `moss` | `#2F6B4F` | In stock, success |

- **Type:** Archivo variable (heavy, expanded; uppercase on campaigns, sentence case elsewhere) for headings; Public Sans for body and UI. Self-host both.
- **Shape:** 4px radius on controls, 8px on cards and dialogs, square size tiles. Thin borders over heavy shadows. No gradients or glass effects.
- **Photography:** large shoes on off-white, consistent angle and scale; editorial lifestyle images for campaigns.
- **Motion:** smooth but brief. Second image on card hover, bag drawer, size selection. Respect `prefers-reduced-motion`.
- **Copy:** short and direct: "Add to bag", "Place order", "Notify me". Hero example: "STEP INTO WHAT'S NEXT."
- **Logo:** original SVG wordmark and square mark, in light and dark versions plus favicon.

Build a documented design system: colours, type scale, spacing, buttons, inputs, cards, navigation, badges, dialogs, dropdowns, toasts, skeletons, empty and error states. It must not look like a Bootstrap template.

**Responsive:** start at 360px, then 768, 1024, 1440. Product grid of 2, 3 and 4 columns. Mobile gets slide-out navigation, a full-height filter drawer, and a sticky "Add to bag" bar.

**Accessibility:** WCAG 2.2 AA. Keyboard support, visible focus, skip link, labelled fields, announced errors and bag updates, trapped dialog focus, and a pause button on carousels. Never use colour alone for meaning.

---

# 3. TECHNOLOGY

**Backend:** Java 21 (LTS), Spring Boot 3.5.x at its latest patch, Maven wrapper, Spring Web MVC, Security, Data JPA/Hibernate, Validation, Actuator, Mail, Cache, Scheduling, Spring Data Redis, Spring Session with Redis, Flyway, OpenAPI.

**Frontend:** React, strict TypeScript, Vite, Tailwind CSS, React Router, TanStack Query for server data, Zustand only for shared UI state, React Hook Form, Zod, Lucide icons, i18next.

**Database:** PostgreSQL is the source of truth for all business data, including carts, orders and stock. Use its full-text search and `pg_trgm` for typo-tolerant search.

**Spring Boot upgrade note:** free open-source support for Spring Boot 3.5 ended on June 30, 2026. Avoid deprecated APIs and keep the version in one place so the move to Spring Boot 4 is small. Make that upgrade, or a paid support plan, an item on the launch checklist.

**Redis:** login sessions, rate limits, and caches for product lists, categories, filter counts and popular searches. Every cache entry has an expiry and is cleared after the database commit that changes it. If the cache is down, pages still load from PostgreSQL. Never keep the only copy of a cart, order, stock level or points balance in Redis.

**Payments:** Stripe in test mode for development. Enable PayPal through Stripe if the account supports it, otherwise through a second provider behind the same interface.

**Images:** Cloudinary for storage, resizing and delivery; image URLs and details in PostgreSQL. A `StorageService` interface also has a local-disk version so development works without an account. See section 7.

**Local:** Docker Compose for PostgreSQL, Redis and Mailpit, plus a profile that runs the whole app in containers. Vite proxies `/api` to Spring Boot.

**Hosting:** serve frontend and API from the **same site** (one domain with `/api` routed to the backend, or `www` and `api` subdomains) so secure cookies work. Separate `vercel.app` and `onrender.com` addresses will break cookie login unless requests are proxied.

No microservices, Kafka, Elasticsearch, Kubernetes or GraphQL.

---

# 4. ARCHITECTURE

A modular monolith, organized **by feature**, with clean layers inside each feature.

```text
block-and-sole/
  backend/src/main/java/com/blockandsole/
    catalog/  search/  inventory/  supplier/  cart/  pricing/  checkout/
    payment/  order/  shipping/  returns/  customer/  auth/  review/
    loyalty/  release/  store/  support/  notification/  campaign/
    content/  analytics/  admin/  shared/
  backend/src/main/resources/db/migration/
  frontend/src/{app,components,features,pages,layouts,lib,i18n,styles}
  docs/{architecture,database,api,setup,PROGRESS,DECISIONS}.md
  compose.yaml   .env.example   .gitignore   AGENTS.md   README.md
```

- Each feature holds its controller, service, repository, entity, DTO and mapper.
- Controllers stay thin. Services own business rules and transactions.
- DTOs are Java records. Never expose JPA entities.
- Features call each other's services, never each other's repositories.

**API:** REST under `/api/v1`. Groups: auth, products, search, brands, categories, cart, wishlist, checkout, orders, payments, returns, reviews, rewards, releases, stores, support, notifications, admin. Paginate every list with a maximum page size. Errors use RFC 9457 Problem Details with a stable `code` and field errors. Successful responses return the resource directly. Timestamps are UTC ISO 8601.

---

# 5. ROLES AND PERMISSIONS

Roles are bundles of permissions. Check **permissions** on the server for every request.

| Role | Access |
|---|---|
| Guest | Browse, cart, checkout, track an order by number + email |
| CUSTOMER | Account, wishlist, reviews, rewards, returns, support |
| STAFF | Pickup orders and stock lookup for their assigned store; support tickets |
| INVENTORY_MANAGER | Stock, warehouses, transfers, suppliers, purchase orders |
| ORDER_MANAGER | Orders, shipping, returns, exchanges, refunds |
| ADMIN | Everything, including staff, pricing, settings and audit log |

Only ADMIN sees cost price and margin. Nobody can grant a permission they do not have. The last active ADMIN cannot be removed.

---

# 6. CATALOGUE

**Navigation:** New Arrivals, Men, Women, Kids, Sneakers, Clothing, Accessories, Brands, Releases, Sale, with mega menus.

- **Men and Women:** sneakers, basketball, running, trail, lifestyle, training, walking, skate, tennis, cleats, golf, hiking, work, boots, winter boots, rain boots, loafers, dress shoes, sandals, slides, clogs, slippers; plus flats and heels for women
- **Kids:** Big Kids, Little Kids, Infants and Toddlers, school, sneakers, basketball, running, boots, clothing
- **Sneaker styles:** retro, minimalist, high-top, low-top, slip-on, limited edition
- **Clothing:** T-shirts, hoodies, sweatshirts, jackets, tracksuits, shorts, joggers, pants, sportswear, compression wear
- **Accessories:** socks, caps, backpacks, bags, cleaning kits, protector spray, insoles, laces, shoe trees, water bottles, e-gift cards

Categories and brands are database records managed in admin. Categories form a hierarchy. Style and activity are attributes, so one shoe can appear in several places without duplication.

**Structure**
- **Product:** name, slug, brand, categories, gender/age group, description, specifications, tags, release date, tax category, upper and sole material, closure, cushioning, activity, waterproof, fit note, SEO fields
- **Colourway:** style code, name, filter colour, its own image gallery, regular price, optional scheduled sale price, cost price
- **Variant (SKU):** size, size system, width, barcode, weight, active flag

Stock is never stored on the product or variant. Discount percentage is calculated, not stored.

**Status:** Draft, Coming Soon, Active, Discontinued, Archived. "Out of stock" is derived from inventory. Products that appear in an order can only be archived, never deleted.

**Sizes:** US men's, women's and kids', EU, UK, CM; widths; clothing sizes; one-size.

**Brands:** Nike, Jordan, Adidas, New Balance, ASICS, Puma, Converse, Vans, Reebok, Under Armour, HOKA, On, Salomon, Skechers, Timberland, Crocs, UGG, Saucony, Mizuno and others, all configurable. Use names as plain text. Add logos or product photos only when we have permission.

**Seed data (dev only):** 15+ brands, at least 50 products across all departments, multiple colourways and size runs, sold-out sizes, low stock, sale items, upcoming releases and orders in various states. Every seeded colourway has a working primary image under the rules in section 7. Label sample reviews as demo data. Document demo logins for local use only; they must not exist in production.

---

# 7. PRODUCT IMAGE MANAGEMENT

**Every product shown on the storefront must have a real, working image.** No missing images, generic placeholders or broken links.

## Data
Images belong to a **colourway**, so each colour has its own gallery. PostgreSQL stores details, never image files:

`ProductImage`: colourway, storage provider, storage key, URL, type, alt text, position, primary flag, width, height, file size, format, source, licence or credit, illustrative flag, status (processing, ready, failed), created by, timestamps.

- Types: Main, Front, Side, Back, Top, Lifestyle, Gallery
- A partial unique index allows only one primary image per colourway
- Store the storage key as well as the URL, so images can be resized, replaced or moved

## Upload
1. An admin with product permission selects or drops several files. The browser previews them first.
2. Spring Boot checks permission and returns a short-lived signed upload for that colourway. The Cloudinary secret never reaches the browser.
3. The browser uploads straight to Cloudinary, with progress and retry per file.
4. The browser tells Spring Boot it has finished. The server **asks Cloudinary** for the real format, size and dimensions before saving. It never trusts values sent by the browser.
5. Rejected files are removed from storage and the admin sees why.

Rules: JPG, JPEG, PNG and WebP; 10 MB maximum; at least 1000px on the shorter side; 12 images per colourway; no SVG. Check the actual contents, not just the extension. Strip location metadata. The limits are settings. The local-disk version follows the same rules.

## Admin image manager
- Drag-and-drop upload and file picker
- Preview, zoom, set type, edit alt text, choose primary
- Reorder by dragging, **and** with keyboard buttons
- Replace an image while keeping its position, type and primary flag
- Delete with confirmation; move or copy an image to another colour
- A list of products with missing images, missing alt text or failed images
- Audit log entry for every change

Deleting hides an image at once; a job later removes the file if no product, order or campaign uses it. The primary image of a published product cannot be deleted until another is chosen.

## Add-a-shoe flow
One guided form that saves drafts as it goes:

1. Name and brand
2. Category, price and description
3. Colours
4. Images for each colour
5. Sizes for each colour, with generated SKUs
6. Stock quantity per size and location
7. Preview and publish

**Publishing is blocked on the server** unless the product has a name, brand, category and price, and every active colour has a ready primary image with alt text and at least one size. Show a checklist linking to whatever is missing. Zero stock is allowed and shows as sold out. After publishing, clear the related caches so the product appears on the next page load.

## Display
- Cards use the colourway's primary image; choosing a colour swaps the image, and the link opens that colour
- Colour filters show the matching colourway's image
- Square tiles with `object-fit: contain` for product shots; `cover` for lifestyle shots
- Responsive `srcset` and `sizes`, automatic WebP or AVIF, fixed dimensions to prevent layout shift
- Lazy loading below the fold; the main product image and hero load first
- Gallery with thumbnails, arrows, swipe, keyboard, zoom and fullscreen
- Skeleton while loading; a neutral branded fallback if an image fails at run time, with the failure logged. The fallback is an error state, never seed content.

## Demo images
At least 50 products, each colourway with a working primary image. At least 12 feature products need a fuller gallery, for example an Air Force 1 with main, front, side, back and lifestyle views.

| Source | Rule |
|---|---|
| Licensed photo of a real shoe | May be used for that exact brand, model and colour. Follow the licence and record source and credit. |
| Original AI-generated shoe | Use only for invented demo products. No real brand names, logos or recognisable designs. Show "Illustrative image" on the product page. |
| Foot Locker, brand sites, other retailers, the reference images | Never, without written permission. |

Never show a similar-looking shoe as if it were the named model. If a view is not available, leave it out instead of inventing it.

**Process**
1. Write `docs/IMAGE_MANIFEST.csv`: product, colour, view, file name, source, licence, illustrative flag.
2. For AI images, write one ready-to-use prompt per file in `docs/IMAGE_PROMPTS.md` with the same angle, light and pale grey background.
3. If you can generate or lawfully download images, do it. If you cannot, **stop and give me the list**. Do not fill the gap with placeholders or made-up URLs.
4. Put approved files in `seed-images/`. The seed job uploads them through `StorageService` and is safe to run twice.
5. `verify-images` checks that every published colourway has a primary image that loads and decodes. It fails the build in CI if not.

## Required tests
Publishing without a primary image is refused; a renamed non-image file is refused; a user without permission cannot get an upload signature; two simultaneous requests leave one primary image; replacing keeps position; choosing a colour changes the gallery; a newly published shoe appears in the shop on the next load.

---

# 8. STOREFRONT

**Header:** announcement bar, logo, navigation, search, store locator, account, wishlist, bag count.

**Homepage:** hero campaign, new arrivals, shop by category, trending, featured brands, upcoming releases with countdown, best sellers from real orders, editorial campaign, special offers, recently viewed, rewards invitation, newsletter, footer. Admins can edit, schedule, reorder and hide sections.

**Product list**
- URLs such as `/men`, `/women/running`, `/brands/nike`, `/sale`, `/new-arrivals`
- Filters with counts: category, brand, gender, shoe size, clothing size, width, price, colour, material, activity, availability, available at my store, discount, rating, collection
- Sort: recommended, newest, best sellers, price up/down, highest rated, biggest discount
- Filters and sort live in the URL. Chips, clear all, product count, grid/list view, "Load more" that keeps position with Back

**Smart search:** name, brand, SKU, category, colour, tag and description. Autocomplete, popular and recent searches, highlighting, typo tolerance, helpful no-result suggestions. Safely escape highlighted text. "nike air force 1" should show matches first, then similar styles and accessories.

**Product page**
- Image gallery from section 7; colourway thumbnails; block-grid size picker; width; quantity; size guide and conversion table
- Add to bag, Buy now, wishlist
- Size and colour are required. Sold-out sizes stay visible but crossed out, with "Email me when it's back"
- "Only 3 left" appears only when true
- Delivery estimate, store availability, details, materials, fit, shipping and returns
- Reviews, related products, frequently bought together, recently viewed

**Wishlist:** save a product with optional size and colour, move to bag, opt in to price-drop and back-in-stock email.

**Account:** profile, password, addresses, orders, invoices, returns, wishlist, reviews, rewards, support tickets, notification preferences, download my data, delete account.

**Other pages:** brands A-Z, size guide, shoe care, about, contact, FAQ, shipping, returns, privacy, terms, accessibility, 404, 500. Mark legal pages "DRAFT: needs legal review".

Every screen needs loading, empty, error and success states.

---

# 9. CART AND CHECKOUT

**Cart:** change quantity, size or colour; save for later; coupon; gift card; reward; totals. Guest carts use a random ID in an `HttpOnly` cookie and merge into the account at sign-in. Explain any price or stock change clearly.

**Checkout:** customer, address, delivery method, payment, review, confirmation. Guest checkout is supported. Canada only at launch, in CAD; validate province and postal code, and keep country and currency in the data model.

**Delivery (admin settings):** standard $9.99, free at $99.00 or more after discounts; express $19.99; store pickup free.

**Money:** `BigDecimal` in Java and `NUMERIC(12,2)` in PostgreSQL. Never `double`. The server calculates all totals; ignore any price or discount sent by the browser.

**Calculation order**
1. Active sale price
2. Automatic promotion, then one coupon
3. Rewards redemption
4. Shipping
5. Tax by destination (store address for pickup), rounded half-up to the cent per tax type on the order
6. Gift card, as payment after tax

Allocate order discounts across lines in proportion, with leftover cents on the last line, so refunds are exact.

**Tax table, with effective dates**

| Province | Rate |
|---|---|
| AB, NT, NU, YT | GST 5% |
| BC, MB | GST 5% + PST 7% |
| SK | GST 5% + PST 6% |
| QC | GST 5% + QST 9.975% |
| ON | HST 13% |
| NS | HST 14% |
| NB, NL, PE | HST 15% |

Support exemptions by tax category. Seed the BC PST exemption for children's footwear. The README must say an accountant has to verify all rates and exemptions before launch.

**Required automated tests**

| Case | Expected |
|---|---|
| Ontario guest, $129.99 shoe, 10% coupon, standard | Discount $13.00, merchandise $116.99, shipping $0.00, HST $15.21, **total $132.20** |
| BC guest, $80.00 adult shoe, standard | Shipping $9.99, GST $4.50, PST $6.30, **total $100.79** |
| BC guest, $60.00 children's shoe, pickup | GST $3.00, PST $0.00, **total $63.00** |

---

# 10. INVENTORY

Getting this section or the next one wrong loses money.

- Track each variant at each location (warehouse or store) with `on_hand` and `reserved`. Available = `on_hand - reserved`.
- Database constraints: neither can be negative, and `reserved <= on_hand`.
- Adding to bag does not reserve. Starting payment reserves for 15 minutes; a scheduled job releases expired reservations.
- Use an atomic conditional update or row lock. **Two customers buying the last pair together must produce exactly one reservation.** Prove it with a concurrent test on real PostgreSQL.
- Every change writes an append-only `stock_movement` with quantity, reason, reference and user.
- Admin: adjustments, transfers (in transit until received), low and out-of-stock alerts, history and reports.
- Suppliers and purchase orders: draft, sent, partly received, received, cancelled. Receiving creates stock movements.

---

# 11. ORDERS, PAYMENT AND SHIPPING

**Do not put everything in one status field.** Keep three, each with validated transitions and a timestamped history:

| Field | Values |
|---|---|
| Order / fulfilment | Awaiting payment, Confirmed, Processing, Packed, Shipped, Out for delivery, Delivered, Ready for pickup, Collected, Cancelled, Expired |
| Payment | Pending, Paid, Failed, Partially refunded, Refunded |
| Return (own record) | Requested, Approved, Rejected, Received, Completed |

Copy product name, SKU, size, colour, price, tax and address onto the order, so later edits never change old orders.

**Payment**
- `PaymentProvider` interface with a Stripe implementation. A fake provider is allowed **only in automated tests**.
- Use Stripe's hosted fields. Card numbers and CVV never reach our server or logs.
- Only a verified **webhook** or server-side check with Stripe marks an order paid, never the success page.
- Verify signatures. Store processed event IDs so duplicate or out-of-order events are harmless.
- Checkout requires an `Idempotency-Key`: a double-click creates one order and one charge.
- Handle failure, cancellation, and payment arriving after a reservation expired: reserve again, or refund automatically and email the customer.
- Do not call Stripe or send email inside an open database transaction. Write to an outbox table and deliver with retries.

**Shipping:** shipments with carrier, tracking number and link; split shipments; packing slip. Start with manual tracking entry and keep a `CarrierProvider` interface for later.

**Cancellation:** allowed until packed. **Invoices:** downloadable PDF with tax breakdown and the business tax number from settings.

---

# 12. PROMOTIONS AND COUPONS

Percentage, fixed amount, free shipping, buy one get one, buy X get Y, first order, and product, brand, category or member-only offers.

Settings: code, description, dates, total and per-customer limits, minimum spend, included and excluded items, active flag, stackable flag.

Rules: one coupon per order; releases excluded by default; free items are the cheapest eligible ones; totals never fall below zero; usage limits hold under simultaneous checkouts; usage is restored if the order expires unpaid.

**Gift cards:** secure random codes, stored hashed, ledger of every change, rate-limited balance checks.

---

# 13. REVIEWS

1 to 5 stars, text, fit feedback and photos; edit and delete own; helpful votes; sorting and filtering; rating distribution; reporting; admin moderation. The verified-purchase label comes from a delivered order, never user input. Do not hide reviews for being negative.

---

# 14. ADMIN (`/admin`)

A separate protected interface in its own bundle. MFA is required for every staff account.

- **Overview:** revenue, orders, customers, products, units sold, average order value, low stock, pending orders; charts for revenue, order status, categories, brands, products and customer growth
- **Products:** create, edit, duplicate, publish, archive, size-run generator, the add-a-shoe flow and image manager from section 7, bulk price edit, CSV import with preview and row errors, CSV export
- **Categories and brands:** hierarchy, descriptions, logos, featured flags
- **Orders:** search, filter, timeline, notes, pick, pack, ship, cancel, refund, invoice
- **Inventory:** section 10
- **Customers:** search, history, rewards, notes, suspend with a reason
- **Promotions and content:** coupons, scheduled campaigns, homepage, banners, FAQ, footer, store details
- **Staff:** invite, roles, permissions, assigned store, disable, activity
- **Settings:** store details, tax, shipping, return window, points, social links, policies. Show whether payment and email are configured, but keep their secrets in environment variables, never in the database or UI.
- **Audit log:** who, what, when, before and after. Nobody can edit it.

**Analytics and sales reports:** daily to annual sales, revenue by brand, category and product, new and returning customers, average order value, discount use, refund rate, inventory turnover and top sizes. Date ranges, store time zone, CSV export. Use real data; define each metric in the docs; show "not available" rather than inventing numbers. Protect CSV exports against spreadsheet formula injection.

---

# 15. RETURNS AND EXCHANGES

- 30 days from delivery, unworn, configurable. Gift cards are final sale.
- Customer picks items and a reason. Staff approve, receive, inspect, restock if sellable, then refund.
- Refund what was actually paid per item, and never more than the remaining refundable amount.
- An exchange is a return plus a linked replacement order. Reserve the new size on approval; handle any price difference.

---

# 16. BLOCK & SOLE REWARDS

| Level | Spend in rolling 12 months | Points per $1 | Benefits |
|---|---|---|---|
| Starter | $0 | 10 | Birthday reward, member offers |
| Street Member | $250 | 12 | Free standard shipping |
| Gold Sole | $600 | 14 | Early sale access |
| Elite Collector | $1,200 | 16 | Early release access, free express shipping |

- 1,000 points = $5. All values are configurable.
- Points are earned on merchandise after discounts, before tax and shipping, rounded down.
- Post points on delivery or pickup; reverse proportionally on refund.
- Bonuses for sign-up, birthday and reviews. Review points never depend on the rating, and the review shows that points were given.
- Use an append-only points ledger. Prevent double-spending under simultaneous requests.

---

# 17. RELEASES AND LIMITED EDITIONS

- Calendar, countdown, release time, colourways, expected price, "Notify me"
- Status: Upcoming, Available, Sold Out, Delayed, Cancelled
- The server clock opens sales; the API must reject early purchases
- Purchase limits per customer

**Draws, for high-demand releases:** verified members, one entry per account, choose size, odds equal for all entries in that size, `SecureRandom`, safe to run twice, winners have 24 hours to pay, then the waitlist. Admins see an audit trail but cannot pick winners. Publish the rules clearly and flag them for legal review. Show no draw or queue in the UI until it works.

---

# 18. STORES, SUPPORT, NOTIFICATIONS AND CAMPAIGNS

**Store locator:** address, phone, hours, holiday hours, images, pickup, stock; search by city or postal code; directions link. Put the map behind an interface and keep the list usable without a map key.

**Customer support:** contact form and tickets with category, priority, status, messages, attachments, internal notes and history. FAQ for orders, payment, shipping, returns, exchanges, sizing, authenticity and accounts. No pretend chatbot.

**Service email:** verification, password reset, order and payment confirmation, shipped, ready for pickup, delivered, cancelled, refunded, returns, ticket replies, security changes. Branded templates, sent asynchronously with retries. Add optional in-app notifications.

**Marketing email:** newsletter, price drops, back in stock, releases, campaigns. Simple audience segments, preview, test send, scheduling and result counts. Send only to people who opted in. Never pre-tick the box; record consent time and source; include sender details and one-click unsubscribe; check consent again at send time.

**Language:** English first with every string in i18n files, and French translations before launch.

---

# 19. DATABASE

Normalized PostgreSQL, Flyway migrations, `ddl-auto=validate`. Never edit an applied migration. Add tables in the phase that needs them.

Cover at least: User, Role, Permission, CustomerProfile, UserAddress, Brand, Category, Product, Colourway, ProductImage, ProductVariant, Size, Color, Location (warehouse/store), Inventory, StockReservation, StockMovement, StockTransfer, Supplier, PurchaseOrder, Cart, CartItem, Wishlist, WishlistItem, Order, OrderItem, OrderStatusHistory, Payment, PaymentEvent, Shipment, ReturnRequest, Refund, Coupon, Promotion, CouponRedemption, GiftCard, GiftCardTransaction, ProductReview, ReviewImage, LoyaltyAccount, LoyaltyTransaction, Reward, Release, ReleaseEntry, SupportTicket, SupportMessage, NewsletterSubscriber, Campaign, Notification, ContentSection, TaxRate, Setting, OutboxMessage, AuditLog.

Put foreign keys, unique and check constraints in the schema. Index foreign keys and real filters. Choose delete behaviour on purpose. Add created and updated timestamps. Use optimistic locking on admin edits. No N+1 queries. Keep an ER diagram in `docs/database.md`.

---

# 20. SECURITY, PERFORMANCE AND TESTING

**Security**
- `HttpOnly`, `Secure`, `SameSite=Lax` session cookies; new session ID at login; no tokens in `localStorage`
- CSRF protection, with only the signature-verified webhook exempt; strict CORS; Content Security Policy compatible with Stripe
- Argon2id or BCrypt; single-use expiring reset tokens; messages that do not reveal whether an email exists
- Rate limits on login, reset, coupons, gift cards, order tracking, draws and contact form
- Ownership checks on every order, address, return and ticket, with tests that try another user's ID
- Explicit request DTOs, parameterized queries, sanitized rich text
- Product, review and support uploads follow the file checks in section 7; support attachments stay private
- Never log passwords, tokens, card data or full addresses

**Performance and SEO:** LCP under 2.5s, INP under 200ms, CLS under 0.1 on a mid-range phone. Responsive images, lazy loading, code splitting, unique titles, canonical URLs, product structured data, sitemap and robots.txt. Record the SEO limits of client-side rendering in `docs/DECISIONS.md`.

**Operations:** structured logs with request ID, health checks, metrics for payment failures, webhook failures, outbox backlog and expired reservations.

**Tests**
- Unit: pricing, tax, promotions, rewards, status transitions, refund limits
- Integration with Testcontainers: last-pair race, duplicate webhook, idempotent checkout, reservation expiry, coupon limit race, draw run twice, permissions
- Frontend: Vitest and Testing Library
- Playwright main journey: register, search, filter by brand and size, choose size, add to bag, apply coupon, pay in Stripe test mode, see order and reduced stock, admin ships it, customer tracks it
- Playwright others: guest checkout, pickup, return, exchange, draw, admin adds a shoe with images, publishes it, and it appears in the shop
- Automated accessibility checks on home, list, product, bag and checkout

---

# 21. PHASES

Stop after each and wait for "next".

**Foundation**
1. Repository, Docker Compose (PostgreSQL, Redis, Mailpit), Spring Boot, React, design system, logo, layout, i18n, error handling, CI, docs

**Priority 1: Storefront**
2. Catalogue, image storage, image manifest and seed images, homepage, navigation, product lists, filters, smart search, product page
3. Registration, login, verification, reset, profile, addresses, permissions, staff MFA, wishlist
4. Locations, stock, reservations, cart, guest cart merge
5. Pricing, tax, coupon engine, shipping, Stripe, webhooks, orders, order email
6. Order history, tracking, invoices, reviews and ratings

**Priority 2: Business management**
7. Admin shell, products, categories, brands, add-a-shoe flow, image manager, CSV, audit log
8. Inventory, warehouses, transfers, suppliers, purchase orders
9. Orders, picking, packing, shipping, pickup queue, refunds, customers, staff
10. Promotions, gift cards, homepage content, settings, dashboard, analytics

**Priority 3: Advanced**
11. Returns and exchanges
12. Rewards program
13. Releases, reminders, purchase limits, draws
14. Store locator, support tickets, in-app notifications
15. Email campaigns, sales reports

**Launch**
16. French, accessibility, security, performance, SEO, full end-to-end run
17. Production Dockerfiles, deployment guide, backup and restore, Spring Boot 4 upgrade decision, launch checklist

**A phase is done when** it runs from a clean clone using the README, all tests pass, the browser console is clean, it works at 360px and 1440px and by keyboard, and docs are current.

**The project is done when** every module in section 1 works end to end against the real backend and database, and every item in `docs/PROGRESS.md` has been verified.

---

# 22. START NOW

1. Inspect the repository, study `docs/references/`, and check Java, Node and Docker versions.
2. Summarize your understanding in 10 lines or fewer.
3. List any contradictions or risks in this spec.
4. Show the Phase 1 file plan.
5. Build Phase 1, run it, test it, then stop.
