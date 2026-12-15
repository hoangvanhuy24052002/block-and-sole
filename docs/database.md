# Database

PostgreSQL 17. Flyway migrations in `backend/src/main/resources/db/migration`. Hibernate runs with `ddl-auto=validate`, so the schema is defined only by migrations.

## Rules
- Never edit an applied migration; add `V<n+1>__...sql`.
- Add tables in the phase that needs them.
- Foreign keys, unique and check constraints live in the schema. Index every foreign key and every real filter column.
- Money: `NUMERIC(12,2)`. Time: `TIMESTAMPTZ` (UTC). Every table has `created_at` and `updated_at`; admin-edited tables have `version` for optimistic locking.
- Choose `ON DELETE` behaviour on purpose; orders keep copies of product data and never cascade.

## Extensions
- `pg_trgm` (V1), for typo-tolerant search in Phase 2.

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
