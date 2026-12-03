#!/usr/bin/env bash
# Reproducibly stage the real Amethyst source build; never overwrites an existing checkout.
set -euo pipefail

readonly REPOSITORY='https://github.com/NamuLauncher/Amethyst-Android.git'
readonly PIN='dde652685a7d91df61bed275a53514cda9e5a86c'
readonly MIN_FREE_KB=2097152 # 2 GiB: source/AARs, recursive submodules and temporary checkout.
DESTINATION="${1:-vendor/amethyst-android}"
case "$DESTINATION" in
  /*) ;;
  *) DESTINATION="$(pwd)/$DESTINATION" ;;
esac
PARENT="$(dirname "$DESTINATION")"

fail() { printf 'Amethyst preparation stopped: %s\n' "$1" >&2; exit 2; }
command -v git >/dev/null 2>&1 || fail 'git is required; nothing downloaded.'
mkdir -p "$PARENT"
[ ! -e "$DESTINATION" ] && [ ! -L "$DESTINATION" ] || fail "destination already exists; refusing to overwrite: $DESTINATION"
FREE_KB="$(df -Pk "$PARENT" | awk 'END {print $4}')"
case "$FREE_KB" in *[!0-9]*|'') fail 'could not verify available disk space; nothing downloaded.';; esac
[ "$FREE_KB" -ge "$MIN_FREE_KB" ] || fail "need at least 2 GiB free before fetching pinned upstream source; found $((FREE_KB / 1024)) MiB. Nothing downloaded."

STAGING="$(mktemp -d "$PARENT/.amethyst-staging.XXXXXX")"
cleanup() { [ -z "${STAGING:-}" ] || rm -rf -- "$STAGING"; }
trap cleanup EXIT HUP INT TERM
CHECKOUT="$STAGING/source"

git clone --depth 1 --filter=blob:none --no-checkout "$REPOSITORY" "$CHECKOUT"
git -C "$CHECKOUT" fetch --depth 1 origin "$PIN"
git -C "$CHECKOUT" checkout --detach "$PIN"
[ "$(git -C "$CHECKOUT" rev-parse HEAD)" = "$PIN" ] || fail 'checked-out commit differs from the lock.'

FREE_KB="$(df -Pk "$PARENT" | awk 'END {print $4}')"
[ "$FREE_KB" -ge 1048576 ] || fail 'less than 1 GiB remains before submodule retrieval; stopped safely.'
git -C "$CHECKOUT" submodule update --init --recursive --depth 1

for required in settings.gradle app_pojavlauncher/build.gradle RUNTIME.md LICENSE; do
  [ -f "$CHECKOUT/$required" ] || fail "pinned checkout lacks required file: $required"
done
[ "$(git -C "$CHECKOUT" rev-parse HEAD)" = "$PIN" ] || fail 'checkout changed during preparation.'
# Do not move user files or replace anything: destination was checked absent above.
mv "$CHECKOUT" "$DESTINATION"
printf 'Prepared upstream source at %s\nCommit: %s\n' "$DESTINATION" "$PIN"
printf 'No Android build, APK, account flow, game launch or license clearance is implied.\n'
