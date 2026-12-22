#!/bin/sh
# Switches the shop to another release: ./deploy/update.sh v1.0.1
# Downloads first, so the shop is away only while the new version starts (about half a minute).
set -eu
cd "$(dirname "$0")/.."

new=${1:-}
if ! printf '%s\n' "$new" | grep -Eqx 'v[0-9]+\.[0-9]+\.[0-9]+'; then
  echo "Usage: ./deploy/update.sh v1.2.3" >&2
  exit 2
fi
old=$(sed -n 's/^SHOP_VERSION=//p' .env)
[ -n "$old" ] || { echo "Nothing was changed: .env has no SHOP_VERSION." >&2; exit 2; }

SHOP_VERSION=$new docker compose -f compose.prod.yaml pull --quiet frontend backend
umask 077
sed "s/^SHOP_VERSION=.*/SHOP_VERSION=$new/" .env > .env.new
mv .env.new .env

if docker compose -f compose.prod.yaml up -d --wait --wait-timeout 180; then
  echo "The shop now runs $new (before: $old)."
else
  echo "$new did not start properly. See why:  docker compose -f compose.prod.yaml logs --tail 50 backend" >&2
  echo "Before going back to $old, read \"Going back\" in the deployment guide: the database may have changed." >&2
  exit 1
fi
