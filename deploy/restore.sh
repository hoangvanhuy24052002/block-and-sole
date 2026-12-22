#!/bin/sh
# Rebuilds the shop from a backup. Read "Restoring" in docs/deployment.md first.
#   ./deploy/restore.sh                       shows the copies
#   ./deploy/restore.sh <copy> [--replace]    restores one ("latest" or its ID); --replace if this shop has accounts
#   ./deploy/restore.sh held                  what waits for a decision after a restore
#   ./deploy/restore.sh release emails|<no>   send it now
#   ./deploy/restore.sh done emails|<no>      it was already sent or refunded: mark it, send nothing
#   ./deploy/restore.sh resume                turn emails and background work back on
#   ./deploy/restore.sh cleanup               delete the databases kept from before a restore
set -eu
cd "$(dirname "$0")/.."
. deploy/common.sh

live=blockandsole
new=blockandsole_restoring

# Runs SQL from standard input in one transaction and prints the answer.
sql() {
  docker compose exec -T postgres psql -X -U blockandsole -d "$1" -v ON_ERROR_STOP=1 -qAt --single-transaction
}

usage() {
  sed -n '3,9s/^# *//p' "$0" >&2
  exit 2
}

held() {
  sql $live <<'SQL'
SELECT 'Emails waiting since before the copy: ' || count(*) FROM outbox_message
 WHERE kind = 'EMAIL' AND status = 'PENDING' AND next_attempt_at = 'infinity';
SELECT 'Refund no. ' || m.id || ': order ' || m.subject || ', '
       || COALESCE((SELECT to_char(r.amount - r.gift_card_amount, 'FM999990.00') FROM refund r
                     WHERE m.kind = 'REFUND' AND r.id::text = m.recipient),
                   (SELECT 'the whole ' || to_char(p.amount, 'FM999990.00') FROM payment p
                     WHERE m.kind = 'PAYMENT_REFUND' AND p.provider_ref = m.recipient LIMIT 1), '?')
       || ' CAD, asked for ' || to_char(m.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI') || ' UTC'
  FROM outbox_message m
 WHERE m.kind IN ('REFUND', 'PAYMENT_REFUND') AND m.status = 'PENDING' AND m.next_attempt_at = 'infinity' ORDER BY m.id;
SELECT 'Unpaid order in the copy: ' || order_number || ' (paid since? resend its event in Stripe before "resume")'
  FROM customer_order WHERE status = 'AWAITING_PAYMENT' ORDER BY id;
SELECT 'Paused campaign: ' || name FROM campaign WHERE status = 'PAUSED' ORDER BY id;
SQL
}

# $1: release or done. $2: emails or a number from "held".
decide() {
  case $2 in
    emails) which="kind = 'EMAIL'" ;;
    '' | *[!0-9]*) usage ;;
    *) which="id = $2" ;;
  esac
  which="$which AND status = 'PENDING' AND next_attempt_at = 'infinity'"
  if [ "$1" = release ]; then
    n=$(echo "WITH x AS (UPDATE outbox_message SET next_attempt_at = now(), attempts = 0, last_error = NULL
                          WHERE $which RETURNING 1) SELECT count(*) FROM x;" | sql $live)
  else
    n=$(sql $live <<SQL
UPDATE refund r SET status = 'SUCCEEDED', completed_at = now() FROM outbox_message m
 WHERE m.kind = 'REFUND' AND r.id::text = m.recipient AND r.status = 'PENDING' AND m.id IN (SELECT id FROM outbox_message WHERE $which);
UPDATE payment p SET status = 'REFUNDED', updated_at = now() FROM outbox_message m
 WHERE m.kind = 'PAYMENT_REFUND' AND p.provider_ref = m.recipient AND p.status = 'REFUND_PENDING'
   AND m.id IN (SELECT id FROM outbox_message WHERE $which);
UPDATE refund r SET status = 'SUCCEEDED', completed_at = now() FROM outbox_message m
 WHERE m.kind = 'PAYMENT_REFUND' AND r.payment_ref = m.recipient AND r.reason = 'CANCELLED' AND r.status = 'PENDING'
   AND m.id IN (SELECT id FROM outbox_message WHERE $which);
WITH x AS (UPDATE outbox_message SET status = 'SENT', sent_at = now(), next_attempt_at = now(), body_text = NULL,
                  body_html = NULL, last_error = NULL WHERE $which RETURNING 1) SELECT count(*) FROM x;
SQL
    )
  fi
  [ "$n" -gt 0 ] || fail "Nothing is held under \"$2\"."
  echo "$1: $n"
}

case ${1:-} in
  '') exec ./deploy/backup.sh list ;;
  held) held; exit ;;
  release | done) [ $# -eq 2 ] || usage; decide "$1" "$2"; exit ;;
  resume)
    docker compose --progress quiet up -d --wait --wait-timeout 180 backend
    echo "Emails and background work are on again."
    exit ;;
  cleanup)
    for db in $(echo "SELECT datname FROM pg_database WHERE datname LIKE 'blockandsole\_old\_%'" | sql postgres); do
      echo "DROP DATABASE $db;" | docker compose exec -T postgres psql -X -U blockandsole -d postgres -v ON_ERROR_STOP=1 -q
      echo "Deleted $db."
    done
    exit ;;
esac

copy=$1
printf '%s\n' "$copy" | grep -Eqx 'latest|[0-9a-f]{8,64}' || usage
[ $# -eq 1 ] || [ "$2" = --replace ] || usage

backup_settings
docker compose --progress quiet up -d --wait postgres redis
accounts=0
if [ "$(echo "SELECT to_regclass('app_user') IS NOT NULL" | sql $live)" = t ]; then
  accounts=$(echo "SELECT count(*) FROM app_user" | sql $live)
fi
[ "$accounts" -eq 0 ] || [ "${2:-}" = --replace ] ||
  fail "Nothing was changed: this shop already has $accounts account(s). Add --replace to put the copy in its place."

swapped=
clean_up() {
  code=$?
  trap - EXIT
  if [ "$code" -ne 0 ] && [ -n "$swapped" ]; then
    echo "The restored shop did not start: putting the shop from before back." >&2
    docker compose --progress quiet stop backend
    printf 'ALTER DATABASE %s RENAME TO %s;\nALTER DATABASE %s RENAME TO %s;\n' $live $new "$old" $live | sql postgres &&
      docker compose exec -T redis redis-cli FLUSHALL > /dev/null && docker compose --progress quiet up -d --wait backend ||
      echo "That did not work either. The database from before is still there as $old or $live: see docs/deployment.md." >&2
  fi
  job backup-db rm -f /backup/db.dump || true
  rm -rf "$lock"
  [ "$code" -eq 0 ] || echo "The restore did not finish." >&2
  exit "$code"
}
take_lock
trap clean_up EXIT
trap 'exit 1' HUP INT TERM
start=$(date +%s)

# Everything that can go wrong happens beside the running shop.
job backup snapshots --compact "$copy"
job backup restore --quiet "$copy:/backup" --target /backup
docker compose exec -T postgres psql -X -U blockandsole -d postgres -v ON_ERROR_STOP=1 -q \
  -c "SET client_min_messages = warning" -c "DROP DATABASE IF EXISTS $new" -c "CREATE DATABASE $new"
job backup-db pg_restore --exit-on-error --no-owner --dbname=$new /backup/db.dump
# What waited when the copy was made has probably been sent since: a person decides (D139).
sql $new <<'SQL'
UPDATE outbox_message SET next_attempt_at = 'infinity', claimed_until = NULL, last_error = 'Held after a restore'
 WHERE status = 'PENDING' AND kind <> 'PAYMENT_CANCEL';
UPDATE campaign SET status = 'PAUSED', version = version + 1, updated_at = now() WHERE status = 'SENDING';
UPDATE campaign SET status = 'DRAFT', version = version + 1, updated_at = now() WHERE status = 'SCHEDULED'
RETURNING 'Scheduled campaign, now a draft again: ' || name;
ANALYZE;
SQL
# Files are only added or repaired, never removed. 10001 is the user the shop runs as (backend/Dockerfile).
for folder in media private; do
  job restore-files restore --quiet "$copy:/data/$folder" --target "/data/$folder"
done
job --entrypoint chown restore-files 10001:10001 /data/media /data/private

# The swap: from here the shop is away until the restored one answers.
docker compose --progress quiet stop backend
old=blockandsole_old_$(date -u +%Y%m%d_%H%M%S)
printf 'ALTER DATABASE %s RENAME TO %s;\nALTER DATABASE %s RENAME TO %s;\n' $live "$old" $new $live | sql postgres
swapped=1
docker compose exec -T redis redis-cli FLUSHALL > /dev/null
SHOP_BACKGROUND_WORK=false docker compose --progress quiet up -d --wait --wait-timeout 180

echo "Restored in $(($(date +%s) - start)) seconds. Everyone has to sign in again."
echo "The shop is open, but sends NO emails or refunds and does no background work until you run: ./deploy/restore.sh resume"
echo "Before that, compare these with Stripe (docs/deployment.md, \"Restoring\"):"
held
