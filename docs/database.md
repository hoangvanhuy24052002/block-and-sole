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

Also: `size_chart` (US to UK, EU, cm), `search_query_stat` (popular searches), views `variant_online_availability` and `colourway_listing` (current price, discount, available units, primary image).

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
