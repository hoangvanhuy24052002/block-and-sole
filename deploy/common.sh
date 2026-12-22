# Shared by backup.sh, restore.sh and update.sh, which source it from the shop's folder.
# The rehearsal (docs/setup.md) sets COMPOSE_FILE and COMPOSE_ENV_FILES itself.
export COMPOSE_FILE="${COMPOSE_FILE:-compose.prod.yaml}"
env_file=${COMPOSE_ENV_FILES:-.env}
umask 077

fail() {
  echo "$*" >&2
  exit 1
}

[ -f "$env_file" ] || fail "There is no $env_file here. Copy deploy/env.example and fill it in."
shop_version=$(sed -n 's/^SHOP_VERSION=//p' "$env_file")
[ -n "$shop_version" ] || fail "Nothing was done: $env_file has no SHOP_VERSION."

# Starts one of the backup services of compose.prod.yaml for a single job.
job() {
  docker compose --progress quiet run --rm -T --no-deps "$@" < /dev/null
}

# One backup or restore at a time. A second one waits up to ten minutes. After a crash the lock names a process
# that is gone, and is taken over.
lock=/tmp/block-and-sole-backup.lock
take_lock() {
  waited=0
  until mkdir "$lock" 2> /dev/null; do
    owner=$(cat "$lock/pid" 2> /dev/null || true)
    if [ -n "$owner" ] && [ ! -d "/proc/$owner" ]; then
      rm -rf "$lock"
      continue
    fi
    [ "$waited" -lt "${LOCK_WAIT:-600}" ] || fail "Another backup or restore is still running (process ${owner:-unknown})."
    [ "$waited" -gt 0 ] || echo "Another backup or restore is running: waiting for it."
    sleep 5
    waited=$((waited + 5))
  done
  echo $$ > "$lock/pid"
}

backup_settings() {
  job --entrypoint sh backup -c '
    missing=
    [ -n "$RESTIC_REPOSITORY" ] || missing="$missing BACKUP_REPOSITORY"
    [ -n "$RESTIC_PASSWORD" ] || missing="$missing BACKUP_PASSWORD"
    [ -n "$AWS_ACCESS_KEY_ID" ] || missing="$missing BACKUP_AWS_ACCESS_KEY_ID"
    [ -n "$AWS_SECRET_ACCESS_KEY" ] || missing="$missing BACKUP_AWS_SECRET_ACCESS_KEY"
    [ -z "$missing" ] || { echo "Backups are not set up. Missing in the settings:$missing" >&2; exit 1; }'
}
