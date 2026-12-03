#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP="$ROOT/app"
RELEASE_TAG="v24.20.0-0"
ARCHIVE_NAME="nodejs-mobile-android-24.20.0-0.zip"
ARCHIVE_URL="https://github.com/digidem/nodejs-mobile/releases/download/${RELEASE_TAG}/${ARCHIVE_NAME}"
ARCHIVE_SHA256="f5ffbaf4f2679fa9180b0758c637c2f8fc8828300f95129badf213a028fb37bb"

if ! command -v node >/dev/null 2>&1 || ! command -v npm >/dev/null 2>&1; then
  echo "ERRO: Node.js >=22 e npm são necessários para preparar as dependências." >&2
  exit 2
fi
NODE_MAJOR="$(node -p 'Number(process.versions.node.split(".")[0])')"
if (( NODE_MAJOR < 22 )); then
  echo "ERRO: Node.js >=22 é necessário (encontrado $(node --version))." >&2
  exit 2
fi
for tool in curl sha256sum unzip python3 readelf; do
  command -v "$tool" >/dev/null 2>&1 || { echo "ERRO: ferramenta necessária ausente: $tool" >&2; exit 2; }
done

TMP="$(mktemp -d "${TMPDIR:-/tmp}/minebot-node-mobile.XXXXXXXX")"
HEADER_STAGE=""
HEADER_BACKUP=""
NATIVE_TMP=""
cleanup() {
  rm -rf "$TMP"
  if [[ -n "$NATIVE_TMP" ]]; then rm -f "$NATIVE_TMP" || true; fi
  if [[ -n "$HEADER_STAGE" ]]; then rm -rf "$HEADER_STAGE" || true; fi
  if [[ -n "$HEADER_BACKUP" && -d "$HEADER_BACKUP" ]]; then
    if [[ -e "$HEADER_BACKUP/include" && ! -e "$APP/nodejs-mobile/include" ]]; then
      mv "$HEADER_BACKUP/include" "$APP/nodejs-mobile/include" || true
    fi
    if [[ ! -e "$HEADER_BACKUP/include" ]]; then
      rm -rf "$HEADER_BACKUP" || true
    fi
  fi
}
trap cleanup EXIT
ARCHIVE="$TMP/$ARCHIVE_NAME"
echo "Baixando nodejs-mobile $RELEASE_TAG (ARM64 será empacotado; o ZIP oficial tem ~78 MB)..."
curl --fail --location --retry 3 --connect-timeout 20 --output "$ARCHIVE" "$ARCHIVE_URL"
ACTUAL_SHA256="$(sha256sum "$ARCHIVE" | cut -d ' ' -f 1)"
if [[ "$ACTUAL_SHA256" != "$ARCHIVE_SHA256" ]]; then
  echo "ERRO: SHA-256 do arquivo não corresponde ao release fixado." >&2
  exit 3
fi

LIB_PATH="bin/arm64-v8a/libnode.so"
HEADER_PATH="include/node/node.h"
unzip -Z1 "$ARCHIVE" | grep -Fxq "$LIB_PATH" || { echo "ERRO: libnode ARM64 ausente no ZIP." >&2; exit 3; }
unzip -Z1 "$ARCHIVE" | grep -Fxq "$HEADER_PATH" || { echo "ERRO: node.h ausente no ZIP." >&2; exit 3; }
mkdir -p "$APP/src/main/jniLibs/arm64-v8a" "$APP/nodejs-mobile"
NATIVE_DEST="$APP/src/main/jniLibs/arm64-v8a/libnode.so"
NATIVE_STAGE="$TMP/libnode.so"
unzip -p "$ARCHIVE" "$LIB_PATH" > "$NATIVE_STAGE"
readelf -h "$NATIVE_STAGE" | grep -q 'AArch64' || {
  echo "ERRO: libnode.so não é ELF AArch64." >&2
  exit 3
}
NATIVE_TMP="$(mktemp "$NATIVE_DEST.tmp.XXXXXXXX")"
cp "$NATIVE_STAGE" "$NATIVE_TMP"
chmod 0644 "$NATIVE_TMP"
mv -f "$NATIVE_TMP" "$NATIVE_DEST"
NATIVE_TMP=""

HEADER_STAGE="$(mktemp -d "$APP/nodejs-mobile/.include-stage.XXXXXXXX")"
unzip -q "$ARCHIVE" 'include/*' -d "$TMP/unpacked"
mv "$TMP/unpacked/include" "$HEADER_STAGE/include"
if [[ -e "$APP/nodejs-mobile/include" ]]; then
  HEADER_BACKUP="$(mktemp -d "$APP/nodejs-mobile/.include-previous.XXXXXXXX")"
  mv "$APP/nodejs-mobile/include" "$HEADER_BACKUP/include"
fi
if ! mv "$HEADER_STAGE/include" "$APP/nodejs-mobile/include"; then
  if [[ -n "$HEADER_BACKUP" && -e "$HEADER_BACKUP/include" ]]; then
    mv "$HEADER_BACKUP/include" "$APP/nodejs-mobile/include"
    rmdir "$HEADER_BACKUP"
    HEADER_BACKUP=""
  fi
  exit 3
fi
rm -rf "$HEADER_STAGE"
HEADER_STAGE=""
if [[ -n "$HEADER_BACKUP" ]]; then
  rm -rf "$HEADER_BACKUP"
  HEADER_BACKUP=""
fi

# Install exactly the package-lock dependency graph, without running package lifecycle scripts.
npm ci --prefix "$ROOT/engine" --omit=dev --ignore-scripts --no-audit --no-fund
python3 "$ROOT/scripts/package-node-android-assets.py" "$ROOT/engine" "$APP/src/main/assets/nodejs-project"
printf '%s\n' 'Runtime preparado: Node 24.20.0-0 / ARM64; arquivos nativos permanecem locais e ignorados pelo Git.'
