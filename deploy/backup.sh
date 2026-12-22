#!/bin/sh
# Copies the whole shop (database and uploaded files) to S3, encrypted before it leaves the server (D129).
#   ./deploy/backup.sh         one copy now; the hourly timer runs this
#   ./deploy/backup.sh check   removes what no kept copy needs and reads a quarter of the stored data; weekly timer
#   ./deploy/backup.sh list    shows the copies
# The signal to BACKUP_PING_URL goes out only when a copy is complete.
set -eu
cd "$(dirname "$0")/.."
. deploy/common.sh

action=${1:-run}
case $action in
  run | check) ;;
  list)
    backup_settings
    exec docker compose --progress quiet run --rm -T --no-deps backup snapshots --host block-and-sole
    ;;
  *)
    echo "Usage: ./deploy/backup.sh [check|list]" >&2
    exit 2
    ;;
esac

clean_up() {
  # The database copy on the server is not encrypted: never leave it behind.
  job backup-db rm -f /backup/db.dump /backup/db.part || true
  rm -rf "$lock"
}

backup_settings
take_lock
trap clean_up EXIT
trap 'exit 1' HUP INT TERM

if [ "$action" = check ]; then
  job backup unlock --quiet
  job backup prune --quiet
  # Another quarter each week, so everything is read about once a month.
  job backup check --quiet --read-data-subset "$(($(date +%s) / 604800 % 4 + 1))/4"
  echo "The stored copies are in order."
  exit 0
fi

# The database first: every file it mentions is then in the same copy. Reading the whole file back proves it is
# complete; the search proves it is a shop and not an empty database.
job backup-db sh -c '
  set -e
  rm -f /backup/db.dump /backup/db.part
  pg_dump --format=custom --compress=0 --file=/backup/db.part
  pg_restore --file=/dev/null /backup/db.part
  pg_restore --list /backup/db.part | grep -q "TABLE DATA public customer_order "
  mv /backup/db.part /backup/db.dump' || fail "No backup was made: the database could not be copied."

# restic alone would keep trying for 15 minutes.
code=0
answer=$(job --entrypoint timeout backup 120 restic cat config 2>&1) || code=$?
case $code in
  0) ;;
  10)
    echo "No copies there yet: preparing the storage for the first one."
    job backup init --quiet
    ;;
  12) fail "No backup was made: BACKUP_PASSWORD does not open the stored copies." ;;
  *)
    echo "$answer" >&2
    fail "No backup was made: the storage cannot be reached."
    ;;
esac

job backup backup --quiet --host block-and-sole --tag "$shop_version" --exclude '.upload-*.tmp' --exclude 'up-*.tmp' \
  /backup/db.dump /data/media /data/private || fail "The backup is not complete."
# Everything from the last day stays, so a copy made just before an update survives the next one in the same hour.
job backup forget --quiet --host block-and-sole --group-by host \
  --keep-within 24h --keep-hourly 24 --keep-daily 30 --keep-monthly 3

job --entrypoint sh backup -c '[ -z "$BACKUP_PING_URL" ] || wget -q -T 10 -O /dev/null "$BACKUP_PING_URL"' ||
  echo "The backup is complete, but its signal could not be sent." >&2
echo "Backup complete ($shop_version)."
