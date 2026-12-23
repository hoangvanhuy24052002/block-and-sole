# Code review, 2026-12-21

Whole project at commit `27230a5`, plus the uncommitted files that were present during the review. Eight `block-sole-reviewer` agents, one per area.

- **How it was checked:** by reading the code. No tests, builds or browser runs. Critical and Important findings were checked a second time against the code. Minor findings were not.
- **Line numbers** may have moved: the Spring Boot 4.2.1 upgrade (Phase 17a) was being made in the same folder during the review.
- **Short paths:** `J/` is `backend/src/main/java/com/blockandsole/`, `F/` is `frontend/src/`, `M/` is `backend/src/main/resources/db/migration/`.
- Never edit an applied migration. Database fixes below go in a new one.

## Critical

Fixed 2026-12-22, each with tests that failed first (D142).

- [x] **C1. A customer can be charged and get no order, or no gift card.** `J/payment/PaymentService.java:88`. The Stripe event is saved as handled before it is processed. If processing fails, Stripe's retry is ignored. If the customer does not return to the confirmation page, the order expires with no refund. *Fix:* skip only events that were fully processed (`processed_at`). When a cancel finds the payment succeeded (`J/payment/StripePaymentProvider.java:93`), treat it as a late payment. Add a job that checks old unpaid gift card purchases. Test: first delivery fails, second succeeds.
- [x] **C2. A draw winner loses the held pair by buying something else.** `J/release/DrawService.java:524`, called from `J/order/OrderService.java:180`. Every held pair moves into any order, is sold with it and is marked purchased. *Fix:* move only pairs whose size is on the order. Test: a winner buys socks.
- [x] **C3. A password reset does not cancel a pending email change.** `J/auth/AuthService.java:256`, `:287`, `:342`. The warning email (`J/auth/AccountMailer.java:144`) promises that it does. Someone who knew the old password can still take the account for up to 24 hours. *Fix:* cancel email-change and reset links on password reset, password change and confirmed email change.

## Important

### Payments, orders and refunds

I2 to I9 and I16 were fixed on 2026-12-22, each with tests that failed first (D143). I1 and I10 to I15 were fixed the same day (D144), and I17 to I21 after them (D145). I41, I42, I43 and I50 are fixed too (D146), and the rest, I22 to I40 and I44 to I49, after them (D147, D148).

- [x] **I1. Oversell when payment lands as the hold expires.** `J/order/OrderService.java:268`, `J/inventory/StockService.java:133`. The number of units actually sold is not checked. *Fix:* compare it with the units ordered, or lock the reservations. Very small window.
- [x] **I2. A refund for a cancelled order can be missed.** `J/order/OrderService.java:403`. The retry sweep covers expired orders only. *Fix:* include cancelled orders that are paid.
- [x] **I3. "Edit details" or a reload blocks the customer with their own first order** for up to 15 minutes (last pair, release limit, coupon, gift card, points, draw pair). `F/pages/CheckoutPage.tsx:164`, `J/checkout/CheckoutService.java:200`. *Fix:* cancel the same bag's earlier unpaid order when a new one is placed.
- [x] **I4. Editing details after a failed first try still pays for the old order.** `F/pages/CheckoutPage.tsx:74`, `F/pages/GiftCardPages.tsx:65`. The same key is reused, so the old address or gift card recipient is kept. *Fix:* new key when the details change, and compare a hash on the server. Do together with I3.
- [x] **I5. An item can be refunded twice.** `J/order/OrderService.java:771`. Cancelling an item ignores an earlier staff refund of it. *Fix:* record refund amounts per line and subtract them.
- [x] **I6. Staff can send the same refund twice** by closing and reopening the dialog, or retrying after a timeout. `F/pages/admin/OrderDetailPage.tsx:578`, `J/order/OrderAdminApi.java:113`. *Fix:* a key per dialog, or send the expected refunded total.
- [x] **I7. Typing `1,50` refunds $150.** `F/features/admin/orders/options.ts:65`. *Fix:* accept commas only as thousands separators.
- [x] **I8. Refund and pickup dialogs ignore cancelled units.** `F/pages/admin/OrderDetailPage.tsx:616`, `:696`, `J/order/OrderAdminService.java:467`. Staff may hand over a refunded pair. *Fix:* subtract cancelled units.
- [x] **I9. Failed refunds stop quietly after 8 tries** (about 8 hours), while the order says refunded. `J/notification/OutboxSender.java:118`, `J/settings/SettingsAdminService.java:164`. *Fix:* a failed state, a warning in Settings and a retry button.
- [x] **I10. Late payment keeps the coupon discount without using the coupon, and skips the release limit.** `J/order/OrderService.java:327`. *Fix:* claim the coupon and check the limit again.
- [x] **I11. Late payment keeps the points discount and the points.** `J/rewards/RewardsService.java:259`, `M/V17__rewards.sql:45`. A unique index silently blocks the second charge. *Fix:* allow the second entry and fail loudly if it is not written.
- [x] **I12. A draw winner who pays late** can be refunded as sold out, or have a second pair held. `J/order/OrderService.java:327`, `J/release/DrawService.java:560`. *Fix:* take the held pair back first, then mark the entry purchased.
- [x] **I13. Two checkouts can block each other** when they hold the same sizes in a different order. `J/order/OrderService.java:182`, `:332`, `:379`. *Fix:* reserve in size-id order. Not reproduced.
- [x] **I14. A failed redirect payment shows "Confirming your payment…"** with no way to pay again. `F/pages/OrderConfirmationPage.tsx:19`. *Fix:* add a failed state with a retry.
- [x] **I15. No test covers a declined card.** `backend/src/test/java/com/blockandsole/checkout/CheckoutTest.java`. *Fix:* test failed, then paid, with stock taken once.

### Prices, gift cards and stock

- [x] **I16. Refunds to a replaced gift card go to the disabled card.** `J/giftcard/GiftCardService.java:244`. *Fix:* credit the newest replacement.
- [x] **I17. A promotion can raise the total.** `J/pricing/PriceCalculator.java:128`. 5% off $100 loses free delivery: $104.99 before tax. *Fix:* choose by goods plus delivery.
- [x] **I18. "First order only" coupons work for returning customers.** `J/pricing/CouponService.java:153`. *Fix:* check for earlier paid orders.
- [x] **I19. Checkout fails when a free item is last in the bag** and points or a stackable code are used. `J/pricing/PriceCalculator.java:399`. *Fix:* never give the leftover cent to a $0 line.
- [x] **I20. The product editor's stock step overwrites sales** and creates pairs that do not exist. `J/catalog/ColourwayAdminService.java:277`, `F/features/admin/products/StockStep.tsx:64`. *Fix:* send the quantity the admin saw, refuse a mismatch, and go through `StockLedger`.
- [x] **I21. Shoes from a turned-off brand can still be bought** from a bag or wishlist. `J/cart/CartService.java:455`, `:623`, `:712`. *Fix:* add the brand check to the `colourway_listing` view.
- [x] **I22. The discount report counts points as coupon discount.** `J/analytics/AnalyticsService.java:310`. *Fix:* subtract `reward_discount` and show rewards separately.
- [x] **I23. Offer dates labelled store time use the computer's time zone.** `F/features/admin/products/options.ts:36`, `F/pages/admin/OffersPage.tsx:313`. *Fix:* use `storeTimeToIso` and its inverse everywhere.
- [x] **I24. Two pages share one cache key for locations**, so transfer and staff location lists can be empty. `F/features/admin/productQueries.ts:186`, `F/features/admin/inventory/queries.ts:23`. *Fix:* separate keys.

### Shop pages and releases

- [x] **I25. A search for "null" can empty a product list for everyone** for up to 2 minutes. `J/catalog/ProductFilter.java:127`. *Fix:* a cache key that tells "no search" from the word.
- [x] **I26. Endless loop for some renamed items.** `J/seo/SeoService.java:132`. Rename, rename back, then turn off the brand or parent category. *Fix:* ignore a redirect to the same address and follow one step at most.
- [x] **I27. A customer can put a hidden review back** by deleting and posting again. `J/review/ReviewService.java:249`. *Fix:* remember the moderation.
- [x] **I28. Release reminders can get stuck** behind 200 customers who are not eligible yet. `J/release/ReleaseAlertService.java:209`. *Fix:* filter before the limit.
- [x] **I29. The release page can stay at 00:00:00.** `F/features/releases/Countdown.tsx:32`, `F/pages/ProductPage.tsx:74`. It checks only once. *Fix:* keep checking until the release opens, and keep the page if one check fails.
- [x] **I30. French customers return from Stripe to the English site.** `F/pages/CheckoutPage.tsx:406`, `F/pages/GiftCardPages.tsx:210`. *Fix:* keep `/fr` in the return address and pass the language to Stripe.
- [x] **I31. English error messages on French pages.** `F/features/auth/formErrors.ts:36`, `F/pages/CheckoutPage.tsx:152`, `F/pages/account/ReturnPages.tsx:109`. *Fix:* translate every error code.

### Accounts, privacy and security

- [x] **I32. Old sign-ins can survive a password reset or staff disable** if Redis fails at that moment. `J/auth/SessionManager.java:112`. *Fix:* check a session version per request, or retry through the outbox.
- [x] **I33. No lasting limit on staff two-step guesses** for 30 seconds after a Redis error. `J/auth/MfaService.java:186`. *Fix:* count failures in PostgreSQL.
- [x] **I34. Small images can use up memory.** `J/shared/storage/ImageInspector.java:30`. Calculated, not tested. *Fix:* lower pixel limit for customer uploads and few at a time.
- [x] **I35. Deleting an account leaves personal details** in the outbox, gift cards, audit summaries and return comments. `J/customer/AccountDeletionService.java:107`. *Fix:* clear them, and purge old outbox rows.
- [x] **I36. Marketing can continue after account deletion** when the person signed up in the footer. `J/campaign/SubscriptionService.java:169`, `:291`. *Fix:* link by verified email, and remove that row on deletion.
- [x] **I37. Personal data stays in the browser's memory after sign-out.** `F/features/auth/queries.ts:17`. *Fix:* clear everything except public data.
- [x] **I38. An expired session is not handled.** `F/app/queryClient.ts:10`. *Fix:* on a 401, refresh the session and go to sign in.
- [x] **I39. Some customers never get the 500 welcome points** or their guest orders. `J/auth/AuthService.java:265`, `:352`. *Fix:* run `welcome` wherever an email is first confirmed.
- [x] **I40. Consent and support history can be deleted** although described as append-only. `M/V21__marketing_email.sql:59`, `M/V20__stores_support_notifications.sql:147`. No app code does this. *Fix:* add delete and truncate triggers.

### Email, campaigns, support and deployment

- [x] **I41. A hung mail server stops every background job**, including refunds and order expiry. `backend/src/main/resources/application.yml:52`, `J/notification/OutboxPoller.java:18`. *Fix:* set the three mail timeouts and run the outbox separately. Also turn on STARTTLS for production.
- [x] **I42. Uploads over 1 MB fail on the Docker site.** `frontend/nginx.conf:34`. *Fix:* `client_max_body_size 16m;` in `location /api/`.
- [x] **I43. Double-clicking Schedule on a new campaign sends it twice.** `F/pages/admin/CampaignsPage.tsx:267`. *Fix:* block repeats while busy.
- [x] **I44. Campaign schedule errors disappear** after the automatic save. `F/pages/admin/CampaignsPage.tsx:139`. *Fix:* check the date first and keep the editor open.
- [x] **I45. Price-drop emails can go out without the mailing address.** `J/campaign/CampaignSender.java:194`. *Fix:* do not send while the sender details are empty.
- [x] **I46. A campaign button link with a stray `%` breaks for everyone.** `J/campaign/CampaignContent.java:32`, `J/campaign/EmailLinkController.java:103`. *Fix:* refuse it when saving.
- [x] **I47. Staff can close a ticket without seeing the newest message.** `J/support/Tickets.java:157`. *Fix:* raise the version on customer messages.
- [x] **I48. Some upright phone photos are refused in support.** `J/support/AttachmentStore.java:60`. *Fix:* apply the rotation and re-encode, as D95 says.
- [x] **I49. Saving one part of a store or ticket discards unsaved edits in another.** `F/pages/admin/StoresAdminPage.tsx:100`, `F/pages/admin/SupportInboxPage.tsx:222`. *Fix:* reset only the saved form.

### Spring Boot 4.2.1 upgrade (uncommitted)

- [x] **I50. Requests that leave out a yes/no or number field may be refused.** `backend/src/main/resources/application.yml:40`. This is the new Jackson 3 default. *Fix:* set `spring.jackson.deserialization.fail-on-null-for-primitives: false`, or confirm every form sends them. Not run.

## Minor (not checked a second time)

All fixed on 2026-12-22 (D147 to D149). `NEXT_SESSION_PROMPT.txt` is the owner's own file and was left alone; it and `docs/PHASE_14.md` are now in `.gitignore`.

**Orders, pricing, returns and rewards**
- [x] Cancelling a whole order can overtake a waiting partial refund, leaving the records wrong. `J/order/OrderService.java:526`
- [x] The cancel email can say "Nothing was charged" after a full refund. `J/order/OrderService.java:453`
- [x] The new-bag rate limit can be skipped with made-up cookies. `J/cart/CartController.java:135`
- [x] A guest who signs in while paying loses the confirmation page, and the items stay in the bag. `J/cart/CartService.java:430`
- [x] Store staff see chain-wide figures in the stock report. `J/inventory/InventoryAdminController.java:91`
- [x] Goodwill points on an inactive account can expire within the hour. `J/rewards/RewardsService.java:497`
- [x] The delivery charge can be refunded twice by two simultaneous damaged returns. `J/returns/ReturnAdminService.java:472`
- [x] A held draw pair can outlive a cancelled release. `J/release/DrawService.java:488`
- [x] Deleted accounts stay on draw waitlists. `J/customer/AccountDeletionService.java:113`
- [x] Points are lost when a $0 order is cancelled (not reachable with the default settings). `J/rewards/RewardsService.java:319`
- [x] An exchange of two lines for the same new size can get stuck at receiving. `J/returns/ReturnAdminService.java:417`

**Products and content**
- [x] A CSV without the optional columns erases barcodes, weights and sales. `J/catalog/ProductCsvService.java:362`
- [x] The CSV preview misses duplicate sizes. `J/catalog/ProductCsvService.java:375`
- [x] Uploading a review photo twice and deleting one breaks the other. `J/review/ReviewService.java:265`
- [x] One person can push text into popular searches. `J/search/SearchService.java:55`
- [x] A "Coming soon" product can lose its release date. `J/catalog/ProductAdminSupport.java:51`
- [x] Search engines see "InStock" for colours not released yet. `J/seo/SeoService.java:207`
- [x] Homepage buttons accept `//example.com`. `J/content/ContentAdminService.java:45`
- [x] Very large review page numbers cause an error. `J/review/ReviewService.java:140`

**Campaigns, support and stores**
- [x] An unverified account can take over a guest subscription. `J/campaign/SubscriptionService.java:296`
- [x] Anyone can change a guest subscriber's email language. `J/campaign/SubscriptionService.java:77`
- [x] Marketing already queued is still sent after someone unsubscribes. `J/notification/OutboxSender.java:51`
- [x] The price-drop job ignores the 300-a-minute limit and runs as one transaction. `J/campaign/CampaignSender.java:194`
- [x] Store search misses French province names and accents. `J/store/StoreService.java:50`
- [x] Replies on closed tickets invite an answer the customer cannot send. `J/support/SupportAdminService.java:219`
- [x] The campaign job logs unmasked error text. `J/campaign/CampaignJob.java:32`

**Accounts and logs**
- [x] Sign-in can reveal whether an email has an account. `J/auth/AuthService.java:157`
- [x] "Keep me signed in" is lost after two-step sign-in or a password change. `J/auth/SessionManager.java:95`
- [x] Deleted customers never appear in the admin. `J/auth/CustomerAdminService.java:37`
- [x] Staff who lose their phone and recovery codes cannot be helped. `J/auth/StaffAdminService.java`
- [x] Email addresses can reach the logs through database errors. `J/shared/error/GlobalExceptionHandler.java:60`

**Admin pages and browser tests**
- [x] Stock pages stay out of date after returns and cancellations. `F/features/admin/returns/queries.ts:58`
- [x] Holiday, store photo and brand logo are removed on one click. `F/pages/admin/StoresAdminPage.tsx:291`, `F/pages/admin/BrandsPage.tsx:255`
- [x] Failed loads look like "still counting" or an empty list. `F/pages/admin/CampaignsPage.tsx:167`
- [x] Hidden attachments are sent with an internal note. `F/pages/admin/SupportInboxPage.tsx:266`
- [x] The draws browser test uses up one unit of stock per run. `frontend/e2e/draws.spec.ts:28`
- [x] Browser tests leave data and admin accounts behind, and some checks cannot fail. `frontend/e2e/admin.spec.ts:13`, `frontend/e2e/admin-helpers.ts:5`, `frontend/e2e/support.spec.ts:200`, `frontend/e2e/releases.spec.ts:139`

**Database, backend tests and notes**
- [x] The double-click checkout test sends its requests one after the other. `backend/src/test/java/com/blockandsole/checkout/CheckoutTest.java:108`
- [x] No test for a payment amount that does not match the order. `J/payment/PaymentService.java:60`
- [x] Overlapping tax rates would both be charged (current data is fine). `M/V7__pricing_coupons.sql:5`
- [x] Some tests depend on what others leave behind. `backend/src/test/java/com/blockandsole/inventory/StockServiceTest.java:120`
- [x] `NEXT_SESSION.md` and `NEXT_SESSION_PROMPT.txt` list settled decisions as open. `docs/PHASE_14.md` is reported as not to be committed, but is not in `.gitignore`.

**Shop pages**
- [x] If Stripe's script fails to load, Pay stays disabled with no message. `F/features/checkout/stripe.ts:6`
- [x] Checkout can lock with no payment form after an expired attempt. `F/pages/CheckoutPage.tsx:146`
- [x] The confirmation page labels every discount as a promo code. `F/pages/OrderConfirmationPage.tsx:81`
- [x] Some numbers and "TBA" are not French on `/fr`. `F/pages/CheckoutPage.tsx:30`, `F/pages/ReleasesPage.tsx:195`
- [x] Keyboard focus is probably lost when some dialogs close. `F/components/ui/Dialog.tsx:28`
- [x] Checkout may not fill in a signed-in customer's details after a reload. `F/pages/CheckoutPage.tsx:108`
- [x] The register page's sign-in link forgets where the customer came from, and a deleted review can stay listed briefly. `F/pages/AuthPages.tsx:345`, `F/features/reviews/queries.ts:72`

## Suggested order

1. C1 to C3, each with a test.
2. Quick protection before launch: I41, I42, I50, I7, I43.
3. Money and stock: I1 to I14 (I3 with I4; I10 to I12 together), then I16 to I21.
4. Accounts and privacy: I32 to I40.
5. The other Important findings, then Minor.
