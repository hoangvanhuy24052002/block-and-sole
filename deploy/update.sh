#!/bin/sh
# Switches the shop to another release: ./deploy/update.sh v1.0.1
# Makes a backup and downloads first, so the shop is away only while the new version starts (about half a minute).
# --without-backup skips the backup: only for an urgent fix while the storage cannot be reached.
set -eu
cd "$(dirname "$0")/.."

new=${1:-}
if ! printf '%s\n' "$new" | grep -Eqx 'v[0-9]+\.[0-9]+\.[0-9]+' || { [ $# -gt 1 ] && [ "$2" != --without-backup ]; }; then
  echo "Usage: ./deploy/update.sh v1.2.3 [--without-backup]" >&2
  exit 2
fi
. deploy/common.sh
old=$shop_version

SHOP_VERSION=$new docker compose pull --quiet frontend backend
if [ "${2:-}" != --without-backup ]; then
  ./deploy/backup.sh || fail "Nothing was changed: the shop still runs $old, because the backup before the update failed."
fi
sed "s/^SHOP_VERSION=.*/SHOP_VERSION=$new/" "$env_file" > "$env_file.new"
mv "$env_file.new" "$env_file"

if docker compose --progress quiet up -d --wait --wait-timeout 180; then
  echo "The shop now runs $new (before: $old)."
else
  echo "$new did not start properly. See why:  docker compose -f compose.prod.yaml logs --tail 50 backend" >&2
  echo "Before going back to $old, read \"Going back\" in docs/deployment.md: the database may have changed." >&2
  exit 1
fi
