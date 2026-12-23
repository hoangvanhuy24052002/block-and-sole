# Database

PostgreSQL 17. Flyway migrations in `backend/src/main/resources/db/migration`. Hibernate runs with `ddl-auto=validate`, so the schema is defined only by migrations.

## Rules
- Never edit an applied migration; add `V<n+1>__...sql`.
- Add tables in the phase that needs them.
- Foreign keys, unique and check constraints live in the schema. Index every foreign key and every real filter column.
- Money: `NUMERIC(12,2)`. Time: `TIMESTAMPTZ` (UTC). Every table has `created_at` and `updated_at`; admin-edited tables have `version` for optimistic locking.
- Choose `ON DELETE` behaviour on purpose; orders keep copies of product data and never cascade.

## Extensions
- `pg_trgm` (V1): typo-tolerant search (`word_similarity`, `similarity`) on product, brand and category names.

## Catalogue (Phase 2)

Catalogue reads use `JdbcClient` SQL read models rather than JPA entities (see D13), so these tables have no entity classes.

```mermaid
erDiagram
    BRAND ||--o{ PRODUCT : makes
    CATEGORY ||--o{ CATEGORY : "parent of"
    PRODUCT ||--o{ PRODUCT_CATEGORY : "listed in"
    CATEGORY ||--o{ PRODUCT_CATEGORY : contains
    PRODUCT ||--|{ COLOURWAY : "comes in"
    COLOURWAY ||--o{ PRODUCT_VARIANT : "sized as"
    COLOURWAY ||--o{ PRODUCT_IMAGE : "shown by"
    PRODUCT_VARIANT ||--o{ INVENTORY : "stocked as"
    LOCATION ||--o{ INVENTORY : holds
    MEDIA_ASSET ||--o{ CONTENT_SECTION : illustrates
    PRODUCT {
        bigint id PK
        varchar slug UK
        varchar status "DRAFT ACTIVE COMING_SOON ARCHIVED"
        text search_text
        tsvector search_vector "generated, GIN"
    }
    COLOURWAY {
        varchar style_code UK
        numeric price
        numeric sale_price "below price; optional window"
    }
    PRODUCT_VARIANT {
        varchar sku UK
        varchar size
        varchar size_system "US_M US_W US_Y US_C ..."
        varchar width
    }
    PRODUCT_IMAGE {
        varchar storage_key
        char upload_hash "skip unchanged uploads"
        boolean is_primary "one per colourway (partial unique index)"
    }
    INVENTORY {
        int on_hand
        int reserved "never above on_hand"
    }
```

Also: `size_chart` (US to UK, EU, cm), `search_query_stat` (popular searches), views `variant_online_availability` and `colourway_listing` (active colours of active brands: current price, discount, available units, primary image).

## Accounts (Phase 3a)

```mermaid
erDiagram
    APP_USER ||--o{ USER_ROLE : has
    ROLE ||--o{ USER_ROLE : "given to"
    ROLE ||--o{ ROLE_PERMISSION : bundles
    PERMISSION ||--o{ ROLE_PERMISSION : "part of"
    APP_USER ||--o| CUSTOMER_PROFILE : has
    APP_USER ||--o{ USER_ADDRESS : saves
    APP_USER ||--o{ USER_TOKEN : "emailed"
    APP_USER {
        bigint id PK
        varchar email UK "lower case"
        varchar password_hash "{bcrypt}..."
        varchar first_name
        varchar last_name
        varchar status "ACTIVE, SUSPENDED, DISABLED"
        timestamptz email_verified_at
        int failed_login_count
        timestamptz locked_until "15-minute pause"
        timestamptz password_changed_at
        bigint version
    }
    ROLE {
        varchar code PK "CUSTOMER, STAFF, INVENTORY_MANAGER, ORDER_MANAGER, ADMIN"
        boolean is_staff "needs MFA (Phase 3b)"
    }
    PERMISSION {
        varchar code PK "e.g. account.manage"
    }
    CUSTOMER_PROFILE {
        bigint user_id PK, FK
        varchar phone
        date birth_date
        varchar preferred_language "en until French ships"
    }
    USER_ADDRESS {
        bigint id PK
        bigint user_id FK
        varchar province "check: 13 codes"
        varchar postal_code "check: A1A 1A1"
        varchar country "CA"
        boolean is_default "partial unique: one per user"
    }
    USER_TOKEN {
        bigint id PK
        bigint user_id FK
        varchar purpose "VERIFY_EMAIL, RESET_PASSWORD"
        char token_hash UK "SHA-256; raw token only in the email"
        timestamptz expires_at
        timestamptz used_at "single use"
    }
```

Also `outbox_message`: email queued in the same transaction as the change that causes it, delivered afterwards with retries (`PENDING` → `SENT` or `FAILED` after 8 attempts). Bodies are cleared once sent, because they can hold single-use links.

Permissions per role are seeded in V4 (spec section 5). ADMIN has every staff permission plus `account.manage`; customer-only permissions (wishlist, reviews, rewards, returns, support tickets) stay with CUSTOMER.

## Two-step sign-in, email change, wishlist (Phase 3b)

```mermaid
erDiagram
    APP_USER ||--o| USER_MFA : "staff only"
    APP_USER ||--o{ USER_RECOVERY_CODE : has
    APP_USER ||--o| WISHLIST : keeps
    WISHLIST ||--o{ WISHLIST_ITEM : holds
    COLOURWAY ||--o{ WISHLIST_ITEM : "saved as"
    PRODUCT_VARIANT ||--o{ WISHLIST_ITEM : "size, optional"
    USER_MFA {
        bigint user_id PK, FK
        varchar secret_ciphertext "AES-GCM; key from MFA_ENCRYPTION_KEY"
        timestamptz confirmed_at
        varchar pending_secret_ciphertext "new app until confirmed"
        bigint last_used_step "no code used twice"
    }
    USER_RECOVERY_CODE {
        bigint id PK
        bigint user_id FK
        char code_hash "SHA-256"
        timestamptz used_at "single use"
    }
    WISHLIST {
        bigint id PK
        bigint user_id UK, FK
    }
    WISHLIST_ITEM {
        bigint id PK
        bigint wishlist_id FK
        bigint colourway_id FK
        bigint variant_id FK "NULL = any size"
        timestamptz created_at
    }
```

`wishlist_item` is unique on (wishlist, colourway, variant) with `NULLS NOT DISTINCT`, so a colour without a size is saved once too. `user_token` gained purpose `CHANGE_EMAIL` and a `new_email` column (set for that purpose only).

## Stock and bag (Phase 4)

```mermaid
erDiagram
    INVENTORY ||--o{ STOCK_MOVEMENT : "history of"
    INVENTORY ||--o{ STOCK_RESERVATION : holds
    APP_USER ||--o| CART : "one per account"
    CART ||--o{ CART_ITEM : contains
    PRODUCT_VARIANT ||--o{ CART_ITEM : "size in"
    STOCK_MOVEMENT {
        bigint id PK
        bigint variant_id FK
        bigint location_id FK
        int on_hand_change
        int reserved_change
        varchar reason "RESERVED, RELEASED, EXPIRED, SOLD, ADJUSTMENT..."
        varchar reference "e.g. reservation:42"
        bigint user_id FK "NULL = system"
    }
    STOCK_RESERVATION {
        bigint id PK
        bigint variant_id FK
        bigint location_id FK
        int quantity
        varchar reference "the checkout"
        varchar status "ACTIVE, RELEASED, EXPIRED, CONSUMED"
        timestamptz expires_at "15 minutes"
    }
    CART {
        bigint id PK
        bigint user_id UK, FK "or"
        char guest_token_hash UK "SHA-256 of the cookie"
        varchar notice "MERGE_CAPPED"
    }
    CART_ITEM {
        bigint id PK
        bigint cart_id FK
        bigint variant_id FK
        int quantity "1 to 10"
        boolean saved_for_later
        numeric price_seen
    }
```

`stock_movement` is append-only (a trigger refuses UPDATE and DELETE). A cart belongs to exactly one account or one guest (check constraint), and holds each variant once.

## Pricing and coupons (Phase 5a)

```mermaid
erDiagram
    COUPON ||--o{ COUPON_TARGET : "limited to / excludes"
    COUPON ||--o{ COUPON_REDEMPTION : "used by"
    COUPON |o--o{ CART : "applied to"
    APP_USER |o--o{ COUPON_REDEMPTION : "used"
    TAX_RATE {
        bigint id PK
        char province
        varchar tax_type "GST PST HST QST"
        numeric rate "7,5 fraction"
        date effective_from
        date effective_to
    }
    TAX_EXEMPTION {
        bigint id PK
        char province
        varchar tax_type
        varchar tax_category
        date effective_from
        date effective_to
    }
    COUPON {
        bigint id PK
        varchar code UK "upper case"
        varchar type "PERCENT FIXED FREE_SHIPPING BUY_X_GET_Y"
        numeric value
        int total_limit
        int per_customer_limit
        int times_used "never above total_limit"
        numeric min_spend
        boolean members_only
        boolean include_releases
        boolean stackable
    }
    COUPON_TARGET {
        bigint id PK
        bigint coupon_id FK
        varchar target_type "PRODUCT BRAND CATEGORY"
        bigint target_id
        boolean excluded
    }
    COUPON_REDEMPTION {
        bigint id PK
        bigint coupon_id FK
        bigint user_id FK
        char email_hash "SHA-256"
        varchar reference UK "checkout"
        varchar status "CLAIMED REDEEMED RELEASED"
    }
```

Delivery prices are settings (`shipping.standard-price`, `shipping.free-threshold`, `shipping.express-price`, `shipping.pickup-price`). `cart.coupon_id` is set to NULL if the coupon is deleted.

## Orders and payments (Phase 5b)

```mermaid
erDiagram
    CUSTOMER_ORDER ||--|{ ORDER_ITEM : contains
    CUSTOMER_ORDER ||--o{ ORDER_TAX : "taxed by"
    CUSTOMER_ORDER ||--o{ ORDER_STATUS_HISTORY : "changes"
    CUSTOMER_ORDER ||--o{ PAYMENT : "paid by"
    CUSTOMER_ORDER ||--o{ CHECKOUT_REQUEST : "placed by"
    APP_USER |o--o{ CUSTOMER_ORDER : places
    CART |o--o{ CUSTOMER_ORDER : "bought from"
    PRODUCT_VARIANT |o--o{ ORDER_ITEM : "copied from"
    LOCATION |o--o{ CUSTOMER_ORDER : "pickup at"
    COUPON |o--o{ CUSTOMER_ORDER : "applied"
```

- `customer_order`: `order_number` (`BS-` + 8), owner (`user_id` or `guest_token_hash`), contact, delivery method with either a shipping address or a pickup store, `tax_province`, money columns with a check that the total adds up, `status` and `payment_status` (separate), `expires_at`, `paid_at`.
- `order_item`: copied SKU, names, size, tax category, unit price, quantity, line subtotal, discount, line total.
- `order_tax`: one row per tax type (GST, HST, PST, QST) with rate and amount.
- `order_status_history`: `field` (`ORDER` or `PAYMENT`), from, to, note, who, when.
- `payment`: provider and its reference (unique), amount, status; at most one open or succeeded payment per order.
- `payment_event`: unique (provider, event id), so each webhook is handled once.
- `checkout_request`: (owner, `Idempotency-Key`) → order; `details_hash` (V26) of the details sent with the key.
- `outbox_message.kind` now also allows `PAYMENT_CANCEL` and `PAYMENT_REFUND` (provider work retried like email).

## Shipments and reviews (Phase 6)

```mermaid
erDiagram
    CUSTOMER_ORDER ||--o{ SHIPMENT : "sent as"
    SHIPMENT ||--|{ SHIPMENT_ITEM : contains
    ORDER_ITEM ||--o{ SHIPMENT_ITEM : "shipped in"
    PRODUCT ||--o{ PRODUCT_REVIEW : "reviewed in"
    APP_USER |o--o{ PRODUCT_REVIEW : writes
    PRODUCT_REVIEW ||--o{ REVIEW_IMAGE : has
    PRODUCT_REVIEW ||--o{ REVIEW_VOTE : "voted helpful"
    PRODUCT_REVIEW ||--o{ REVIEW_REPORT : "reported in"
```

- `shipment`: carrier (Canada Post, Purolator, UPS, FedEx, DHL, other), tracking number (checked format), https tracking URL, status `SHIPPED` / `OUT_FOR_DELIVERY` / `DELIVERED`, `delivered_at` set exactly when delivered.
- `shipment_item`: which order items and how many.
- `customer_order.cancelled_at`; index on `lower(email)` for guest tracking. `stock_movement.reason` also allows `CANCELLED`.
- `product_review`: rating 1–5, title, body, fit, size, author name, `status` `PUBLISHED` / `HIDDEN` with `hidden_reason` set exactly when hidden, moderator and time, `helpful_count`, `open_reports`, `demo`. One per product per user (partial unique index). `user_id` becomes NULL if the account is deleted. Verified purchase is not stored (D43).
- `review_image`: stored file, size, format, position (at most 4, checked in the service).
- `review_vote` (review, user) and `review_report` (reason, note, resolved_at; one per user per review).

## Audit log (Phase 7a)

```mermaid
erDiagram
    APP_USER ||--o{ AUDIT_LOG : "acted in"
    AUDIT_LOG {
        bigint id PK
        timestamptz occurred_at
        bigint actor_id FK
        varchar actor_name
        varchar action
        varchar entity_type
        varchar entity_id
        varchar summary
        jsonb before_data
        jsonb after_data
        varchar request_id
    }
```

- `audit_log` is append-only: triggers refuse `UPDATE`, `DELETE` and `TRUNCATE`. Written in the same transaction as the change (`AuditService.record`, propagation MANDATORY).
- `actor_name` is the name at the time, never the email. `actor_id` is `ON DELETE RESTRICT`: accounts with entries are anonymised, not deleted (Phase 16).
- Indexes: time (newest first), (entity_type, entity_id), actor.
- Brand and category admin edits use the existing `version` columns for optimistic locking.

## Product admin (Phase 7b)

- `product_image` gains `deleted_by` and `file_removed_at` (only after `deleted_at`). Deleting a photo sets `deleted_at`; `ImageCleanupJob` removes the file after the grace period (unless another live row uses the same key) and sets `file_removed_at`. Index `product_image_cleanup_idx` finds rows waiting for clean-up.
- `brand` gains `logo_storage_provider`, `logo_storage_key`, `logo_width`, `logo_height`, `logo_format` and `logo_permission`. Check `brand_logo_complete`: either all are empty or all are set with a non-blank permission note. Old `logo_url` values without a stored file were cleared.
- Index `product_updated_idx` (updated_at, newest first) for the admin product list.
- Stock set in the editor writes `stock_movement` rows (`OPENING_BALANCE` for a new location row, `ADJUSTMENT` for changes) with reference `admin-product-editor` and the user id.

## Inventory admin (Phase 8)

- `stock_movement` gains `adjustment_reason` (COUNT, DAMAGED, LOST, FOUND, OTHER; only on ADJUSTMENT rows) and `note` (up to 300 characters); index `stock_movement_reason_idx`. Staff changes record `user_id`; transfer and purchase-order movements carry the TR- or PO- number as reference.
- Setting `inventory.low-stock-threshold` (default 5, not public).
- `stock_transfer` (number `TR-1001` up from `stock_transfer_number_seq`, from ≠ to, status DRAFT / IN_TRANSIT / RECEIVED / CANCELLED with checks that sent and received times match the status, who created, sent and received it, `version`) and `stock_transfer_line` (one row per size, quantity 1–99,999, `received_quantity` ≤ quantity; set when received).
- `supplier` (name unique ignoring case, contact, email, phone, address, lead time 0–365 days, notes, active, `version`).
- `purchase_order` (number `PO-1001` up, supplier, delivery location, status DRAFT / SENT / PARTLY_RECEIVED / RECEIVED / CANCELLED with matching timestamps, expected date, note, `version`) and `purchase_order_line` (one row per size, ordered 1–99,999, received ≤ ordered, optional `unit_cost` NUMERIC(10,2)).

## Orders and people admin (Phase 9)

- `app_user`: status adds INVITED (staff invitation not yet accepted); `status_reason` (up to 300 characters, required when SUSPENDED) and `status_changed_at`; `assigned_location_id` (the store a staff member works at; pickup orders and stock lookup for that store); `invited_by`.
- `user_token` purpose adds INVITE (staff invitation link, 7 days).
- `order_note` and `customer_note`: staff-only notes (up to 1000 characters, author, time), append-only.
- `customer_order.refunded_total` (0 to total; backfilled for orders already refunded in full) and index `customer_order_status_idx` (status, newest first) for the work queue.
- `refund` (order, payment reference, amount > 0, reason PRICE_ADJUSTMENT / DAMAGED / LATE_DELIVERY / MISSING_ITEM / GOODWILL / OTHER, note, status PENDING → SUCCEEDED, who issued it, when completed) and `refund_item` (optional units per order item, with the `amount` given back for them, V26).
- `outbox_message` kind adds REFUND (one task per refund; the idempotency key sent to Stripe is `bs-refund-{id}`).
- `shipment.created_by`: the staff member who shipped the box.

## Promotions and site content (Phase 10a)
- `promotion` and `promotion_target`: same rule columns as coupons without code, limits or stacking. `customer_order.promotion_id` (ON DELETE RESTRICT), `promotion_name` and `promotion_discount` (never more than `discount`).
- `content_section.section_type` adds BANNER and the product lists (NEW_ARRIVALS, CATEGORIES, TRENDING, UPCOMING, BRANDS, SALE); one row per type except EDITORIAL and BANNER (partial unique index).
- `faq_entry` (topic, question, answer, position, visible, version), `footer_link` (column, label, href, position, visible, version), `content_page` (slug shipping, returns, privacy or terms; title, body, `legal_reviewed`, version).
- New settings: `store.phone`, `store.address`, `returns.window-days`, `social.instagram`, `social.tiktok`, `social.youtube`, `social.facebook`, `social.x`.

## Gift cards and analytics (Phase 10b)
- `gift_card`: `code_hash` (SHA-256 of the normalised code, unique) and `last4` only; `initial_amount`, `balance` (never below 0), `status` ACTIVE/DISABLED with `status_reason`, `source` PURCHASE/ADMIN/REISSUE, recipient, sender and message, `replaces_id` (reissue), `created_by`, `version`.
- `gift_card_transaction`: append-only ledger (a trigger refuses UPDATE and DELETE). `kind` ISSUE, REDEEM, RELEASE, REFUND, TRANSFER_OUT, TRANSFER_IN; signed `amount` (a check ties the sign to the kind), `balance_after`, optional `order_id`, note and user.
- `gift_card_purchase`: `purchase_number` GC-XXXXXXXX, `request_key_hash` (unique; unlocks the confirmation), buyer and recipient, `amount` (whole dollars 10–500), `status` AWAITING_PAYMENT/PAID, `payment_status` PENDING/FAILED/PAID, `provider_ref` (unique), `gift_card_id` once issued.
- `customer_order` gains `gift_card_id` and `gift_card_amount` (0 to total). `refund` gains `gift_card_amount`; `payment_ref` may be empty (a refund only to the gift card); reason CANCELLED added, with older full refunds backfilled as CANCELLED rows so reports see them.
- Indexes on `customer_order(paid_at)` and `refund(created_at)` for the reports. Footer link "Gift cards".

## Returns and exchanges (Phase 11)
- `return_request`: `return_number` RT-XXXXXXXX, `order_id`, `user_id` (null for guests), `type` RETURN/EXCHANGE, `method` MAIL/STORE, `reason`, `comment`, `status` REQUESTED/APPROVED/REJECTED/RECEIVED/COMPLETED, `decision_note`, `received_location_id`, `refund_id` and `refund_amount`, `delivery_refunded`, `replacement_order_id` (unique), timestamps for each step, `version`.
- `return_item`: `order_item_id`, `quantity`, exchange variant and size, `condition` SELLABLE/NOT_SELLABLE/REFUSED (REFUSED needs `inspection_note`), `refund_amount` and `refund_note`.
- `return_status_history`: from/to status, note, user, time.
- `customer_order` gains `exchange_return_id` (unique; set on the free replacement order of an exchange) and `held_for_return` (only with an exchange). `order_item` gains `cancelled_quantity` (0 to quantity). Refund reasons RETURN and ITEM_CANCELLED (the stock movement reason RETURNED, allowed since V9, is now used). Permission `returns.receive` (STAFF, ORDER_MANAGER, ADMIN). The returns policy draft is rewritten to match D74 (still needs legal review).

## Rewards (Phase 12)
- `loyalty_account`: `user_id` (key, RESTRICT on delete), `balance` (≥ 0), `last_activity_at` (last earn or spend; expiry counts from it).
- `loyalty_transaction` (append-only, a trigger refuses UPDATE and DELETE): `kind` EARN, EARN_REVERSAL, REDEEM, REDEEM_RETURN, SIGNUP, BIRTHDAY, REVIEW, ADJUST, EXPIRE; `points` (sign checked by kind), `balance_after` (≥ 0), `spend` (only on EARN and EARN_REVERSAL: what counts for the level), `order_id` (exactly for the order kinds), `ref` (unique per account: `review:<product>`, `birthday:<year>`), `note`, `created_by`. Unique: one EARN per order, one SIGNUP per account.
- `cart.reward_points`; `customer_order.reward_points` and `reward_discount` (both zero or both set).
- `promotion.min_level`, `early_level`, `early_starts_at` (both or neither, early start before the start); `coupon.min_level`. Levels: STARTER, STREET, GOLD, ELITE.
- Homepage section type REWARDS (section `rewards-invitation`); settings `rewards.*` (rates per level, level spend, step points and value, cap, bonuses, review limit, expiry months).

## Releases and reminders (Phase 13a)
- `product_release`: one per colourway (`colourway_id` unique), `release_at`, `state` SCHEDULED/DELAYED/CANCELLED, `purchase_limit` (1–10, default 1), `members_only` (default true), `early_minutes` (null = setting, 0–1440), `note` (≤ 300, plain text), `version`, `created_by`. Index on `release_at`.
- `stock_alert`: `user_id` (cascade), `kind` RELEASE/RESTOCK, `colourway_id`, `variant_id` (only and always for RESTOCK), `sent_at`. Partial unique indexes: one waiting RELEASE per customer and colourway, one waiting RESTOCK per customer and size.
- `release_purchase`: (`order_id`, `release_id`) key, `quantity`, `user_id`, `email_hash` and `address_hash` (SHA-256 hex, nothing readable), indexed for the limit count (D83).
- Setting `rewards.elite-early-release-minutes` (30).

## Draws (Phase 13b)
- `product_release` gains `method` (FIRST_COME/DRAW), `entry_opens_at` (draws only, before `release_at`), `drawn_at` and `drawn_by` (set once by the draw run), `draw_closed_at` (holds and waitlist settled).
- `draw_entry`: one per (`release_id`, `user_id`), `variant_id`, `status` ENTERED/WITHDRAWN/WON/WAITLIST/OFFERED/PURCHASED/EXPIRED/NOT_SELECTED, `draw_rank` (random place within the size; set once drawn), `pay_by` (set iff WON/OFFERED; the hold is stock reservation `DRAW-<id>`), `order_id` while an order pays for it, `version`.
- `draw_event`: append-only audit trail (update trigger), `event`, `entry_id?`, `detail`, `actor_id?`.
- `content_page` slug `draws` (rules, needs legal review) and footer link "Draw rules".

## Stores, support and notifications (Phase 14)
- `location` gains store details: `slug` (unique, kebab-case), `address_line1/2`, `postal_code` (`A1A 1A1`), `phone`, `description`, `time_zone` (default America/Toronto), `offers_pickup` (default true; checkout and tax only offer stores with it), `listed` (default false; only a STORE with slug, address, city, province and postal code can be listed).
- `store_hours`: (`location_id`, `day_of_week` 1–7) key, `opens_at` < `closes_at`; no row = closed. `store_holiday_hours`: one per (`location_id`, `holiday_date`), both times or none (closed), `note`. `store_image`: up to 4 per store (checked in the service), `storage_key`, size, `alt_text`, `position`.
- `support_ticket`: `ticket_number` (`SR-` + 8), `user_id` (null for guests; set null if the account goes), `email`, `name`, `guest`, `category`, `priority`, `status`, `subject`, `order_number?`, `location_id?`, `assigned_to?`, `resolved_at`, `closed_at`, `last_message_at`, `version`.
- `support_link`: guest links; `token_hash` (SHA-256, unique), `expires_at` (180 days). The token itself is never stored.
- `support_message`: `author_type` CUSTOMER/STAFF, `author_id?`, `body` (≤ 5,000, plain text), `internal` (staff only).
- `support_attachment`: `storage_key` (private root `SUPPORT_FILES_ROOT`, never public), `media_type` JPEG/PNG/WebP, `file_size` ≤ 5 MB, `width`, `height`, `content_hash`.
- `support_event`: append-only history (update trigger): OPENED, CUSTOMER_REPLY, STAFF_REPLY, NOTE, STATUS, PRIORITY, ASSIGNED, STORE, AUTO_CLOSED with `from_value`, `to_value`, `actor_id?`.
- Permission `support.manage` granted to ORDER_MANAGER (STAFF and ADMIN had it since V4).
- `notification`: `user_id` (cascade), `topic` ORDER/SUPPORT/RELEASE/DRAW, `title` (≤ 150), `body` (≤ 500), `link` (site path only), `read_at`; indexes for the list and the unread count. Removed after 90 days.
- `notification_preference`: (`user_id`, `topic`) key, `in_app`, `email`. No row = both on.
- FAQ entries (exchanges, authenticity, contacting us, pickup stores) and footer links "Contact us" and "Find a store".

## Marketing email and campaigns (Phase 15)
- `subscriber`: one per person who ever gave marketing consent. `email` (lower case), `user_id` (unique, cascade; null for guests), `unsubscribe_key` (43 characters, unique; the key in every unsubscribe link), `confirm_token_hash` (SHA-256, unique) with `confirm_expires_at` (7 days) and `confirmed_at` for double opt-in, `last_digest_on` (price-drop digest). Guest rows have a unique email (partial index `WHERE user_id IS NULL`); an account's row follows the account's current email.
- `subscriber_topic`: (`subscriber_id`, `topic` NEWS/RELEASES/PRICE_DROPS) key, `source` FOOTER/ACCOUNT/REGISTRATION/CHECKOUT/ADMIN, `subscribed_at`, `confirmed_at` (null until the emailed link is opened). Leaving deletes the row. Someone may be sent marketing only when the topic is confirmed and, for an account, the email is verified and the account active (D101).
- `consent_event`: append-only (update trigger) record of every change: `email` at the time, `topic` (null only for CONFIRMED), `action` GRANTED/CONFIRMED/WITHDRAWN, `source` (the above plus EMAIL_LINK), `campaign_id?` (set null if the campaign goes).
- `campaign`: `name`, `topic` NEWS/RELEASES, `subject`, `preheader`, `blocks` JSONB (at most 30), `audience` JSONB, `status` DRAFT/SCHEDULED/SENDING/PAUSED/SENT/CANCELLED, `scheduled_at`, `started_at`, `finished_at`, `created_by`, `updated_by`, `version`.
- `campaign_link`: the store pages a campaign links to (`path` starts with `/`, not `//`; unique per campaign) and their `clicks`.
- `campaign_recipient`: the audience fixed when sending starts: `subscriber_id` (set null), `recipient_key` (unique; in tracked links), `status` PENDING/QUEUED/SKIPPED, `outbox_message_id`, `queued_at`, `first_click_at`, `clicks`; one row per subscriber per campaign.
- `outbox_message` gains `priority` (0 service, 1 marketing; service email always goes first) and `list_unsubscribe` (the one-click address for the header); the due index is now (`priority`, `next_attempt_at`).
- `colourway_price_now(colourway_id)`: the price shown in the shop now (sale price while the sale runs), used by the price-drop digest; `wishlist_item.seen_price` is the price last told to the person (backfilled; set when the item is saved and after each digest).
- Permission `campaign.manage` granted to ADMIN.

## French and account deletion (Phase 16a)
- `locale` (`en`/`fr`, default `en`) on `app_user` (replaces `customer_profile.preferred_language`), `customer_order`, `gift_card_purchase`, `support_ticket` and `subscriber`: the language emails go out in (D110, D117).
- Optional French next to the English (D112): `content_section` `eyebrow_fr`, `headline_fr`, `vertical_text_fr`, `panel_title_fr`, `body_fr`, `cta_label_fr`; `faq_entry` `question_fr`, `answer_fr`; `footer_link` `label_fr`; `content_page` `title_fr`, `body_fr`; `category` `name_fr`, `description_fr`; `product` `description_fr`, `fit_note_fr`, `seo_title_fr`, `seo_description_fr`. Settings `store.slogan.fr`, `store.announcement.fr`, `store.delivery-note.fr`. Reads use `COALESCE(NULLIF(btrim(x_fr), ''), x)` (`Lang.col`). The search text (`product.search_text`) also holds French category names, gender words and the French description.
- Deletion (D113): `app_user.status` gains DELETED with `deleted_at` (set exactly when DELETED). The row stays as an empty placeholder (`deleted-<id>@deleted.invalid`, no name, an unknown password) so orders, refunds, draws and the audit log keep their links. `product_review.author_deleted` shows "Former customer". `consent_event.subscriber_id` is now nullable with `ON DELETE SET NULL`; its append-only trigger allows only cutting that link and replacing `email` with `sha256:<hash>` (D118).
- V23 fills in the French for the seeded content: homepage rails and rewards invitation, FAQ entries (matched by the English question), footer labels (by link), the shipping, returns, privacy, terms and draw rules pages, and the French slogan, announcement and delivery note. Every update only fills an empty French field, so nothing the owner wrote is replaced. The English privacy page gains a paragraph on downloading and deleting, only if it is still the original draft.

## Old addresses (Phase 16b)
- `slug_redirect (kind PRODUCT|BRAND|CATEGORY, old_path, target_id)`, primary key `(kind, old_path)`: filled by triggers on `product.slug`, `brand.slug` and `category.path` changes (so sub-categories that follow their department are covered), emptied by triggers when the item is deleted. Lookups join to the item, so the newest slug always wins and a live item with the same address beats a redirect (D123).

## ER diagram (Phase 1)

```mermaid
erDiagram
    SETTING {
        varchar setting_key PK "e.g. store.name; format checked"
        text value
        varchar description
        boolean is_public "exposed by GET /api/v1/site"
        bigint version "optimistic lock"
        timestamptz created_at
        timestamptz updated_at
    }
```

## Migrations

| Version | Contents |
|---|---|
| V1 `foundation` | `pg_trgm`; `setting` table; seed store name, slogan, announcement, support email, country, currency, time zone |
| V2 `catalogue` | Brands, categories, products, colourways, variants, images, locations, inventory, search stats, media assets, homepage sections; availability and listing views; `store.delivery-note` setting |
| V3 `size_chart` | Size conversions for men, women, big kids and little kids |
| V4 `accounts` | Users, roles, permissions (seeded per spec section 5), customer profiles, addresses, email tokens, email outbox |
| V5 `mfa_email_change_wishlist` | Staff authenticator secrets and recovery codes, email change tokens, wishlists; `account.manage` for every staff role |
| V6 `stock_cart` | Stock movements (append-only, opening entries for existing stock), reservations, bags and bag lines |
| V7 `pricing_coupons` | Tax rates and exemptions with dates (BC PST children's footwear), delivery-price settings, coupons, coupon targets and uses, `cart.coupon_id` |
| V9 `shipments_reviews` | Shipments and shipped items, order `cancelled_at` and email index, stock movement reason `CANCELLED`, product reviews, review images, votes and reports, permission `review.moderate` |
| V10 `admin_audit` | Append-only audit log for admin changes |
| V11 `product_admin` | Image deletion tracking for delayed file clean-up, brand logo columns with a required permission note, product list index |
| V12 `inventory_admin` | Adjustment reason and note on stock movements, low-stock setting, transfers, suppliers, purchase orders |
| V13 `orders_people_admin` | Invited, suspended and disabled accounts with reasons, staff store assignment, invitation tokens, order and customer notes, refunds and refunded totals, refund outbox tasks, who shipped each box |
| V14 `promotions_content_settings` | Automatic promotions and targets, promotion on orders, banner and product-list homepage sections, FAQ entries, footer links, policy pages, phone, address, return window and social settings |
| V15 `gift_cards_analytics` | Gift cards, append-only gift card ledger, gift card purchases, gift card part on orders and refunds, refund reason CANCELLED with backfill, report indexes, footer link |
| V16 `returns_exchanges` | Returns, returned items and their history, exchange replacement orders held until the return arrives, cancelled units per order line, refund reasons RETURN and ITEM_CANCELLED, permission `returns.receive`, new returns policy draft |
| V17 `rewards` | Points ledger (append-only) and balances, points on bags and orders, minimum level and early access on promotions and codes, REWARDS homepage section, rewards settings |
| V18 `releases` | Colourway releases with limit, members-only switch and Elite window; release and restock reminders; release purchases for limits; Elite early release setting |
| V19 `draws` | Draw method and entry window on releases; draw entries, append-only draw events; draw rules page and footer link |
| V20 `stores_support_notifications` | Store details, weekly and holiday hours, store photos; support tickets, guest links, messages, private attachments, append-only ticket history; `support.manage` for ORDER_MANAGER; in-app notifications and preferences; FAQ entries and footer links |
| V21 `marketing_email` | Subscribers, topics and append-only consent events; campaigns, their links and recipients; outbox priority and List-Unsubscribe; `colourway_price_now()`, wishlist `seen_price`; permission `campaign.manage` |
| V22 `french_account_data` | Language on accounts, orders, gift card purchases, tickets and subscribers; optional French columns for admin content, categories and products; French settings; DELETED accounts with `deleted_at`; reviews by deleted accounts; consent history that outlives the subscriber |
| V23 `french_content` | French for the seeded homepage, FAQ, footer and policy pages; privacy page paragraph on download and deletion |
| V24 `slug_redirects` | Old product and brand slugs and category paths, kept by triggers, for redirects (D123) |
| V25 `privacy_backups` | Privacy page sentence on backups in both languages, only in unedited, unreviewed text (D141) |
| V26 `refund_lines_checkout_details` | `refund_item.amount`, `details_hash` on `checkout_request` and `gift_card_purchase`, `customer_order.replaced` (D143) |
| V27 `late_payment_points` | An order's points can be spent once more when its payment arrives late (`ref` `late:<order id>`) (D144) |
| V28 `listing_needs_active_brand` | `colourway_listing` leaves out colours whose brand is turned off, so they cannot be bought from a bag or wishlist (D145) |
| V29 `account_safety` | `app_user.session_epoch`; `user_mfa.failed_codes` and `locked_until`; consent and support history refuse deleting; one allowed change to `audit_log` when a customer is forgotten (D147) |
| V30 `hidden_review_memory` | Keeps a moderator's decision when a customer deletes a hidden review (D147) |
| V8 `orders_payments` | Orders, order items, order taxes, status history, payments, processed payment events, checkout requests; outbox kinds for payment cancel and refund; `store.tax-number` setting |
