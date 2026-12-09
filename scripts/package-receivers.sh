#!/usr/bin/env bash
set -euo pipefail

TAG="${1:-v2.0.0}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="$ROOT_DIR/dist/releases"
STAGE_DIR="$ROOT_DIR/build/receiver-stage"

rm -rf "$STAGE_DIR"
mkdir -p "$OUT_DIR" "$STAGE_DIR"

echo "==> Building receivers/web-shared..."
(cd "$ROOT_DIR/receivers/web-shared" && npm ci && npm run build)

# 1. Samsung Tizen (.wgt) — unsigned W3C widget with config.xml at root
TIZEN_STAGE="$STAGE_DIR/tizen"
mkdir -p "$TIZEN_STAGE/dist"
cp "$ROOT_DIR/receivers/tizen-web/config.xml" "$TIZEN_STAGE/config.xml"
sed 's|\.\./web-shared/dist/|./dist/|g; s|CYTV Web TV Receiver|Synch TV Receiver|g' \
  "$ROOT_DIR/receivers/tizen-web/index.html" > "$TIZEN_STAGE/index.html"
cp -R "$ROOT_DIR/receivers/web-shared/dist/." "$TIZEN_STAGE/dist/"

TIZEN_OUT="$OUT_DIR/Synch-${TAG}-tizen-receiver.wgt"
rm -f "$TIZEN_OUT"
(cd "$TIZEN_STAGE" && zip -qr "$TIZEN_OUT" .)
echo "==> Packaged Tizen: $TIZEN_OUT"

# 2. LG webOS (.ipk) — staged with appinfo.json, self-contained index.html, dist/, and icons
WEBOS_STAGE="$STAGE_DIR/webos"
mkdir -p "$WEBOS_STAGE/dist"
cp "$ROOT_DIR/receivers/webos-ipk/appinfo.json" "$WEBOS_STAGE/appinfo.json"
cp "$TIZEN_STAGE/index.html" "$WEBOS_STAGE/index.html"
cp -R "$ROOT_DIR/receivers/web-shared/dist/." "$WEBOS_STAGE/dist/"
cp "$ROOT_DIR/mobile-remote/src/main/res/mipmap-hdpi/ic_launcher.png" "$WEBOS_STAGE/icon.png"
cp "$ROOT_DIR/mobile-remote/src/main/res/mipmap-xxhdpi/ic_launcher.png" "$WEBOS_STAGE/largeIcon.png"

WEBOS_OUT="$OUT_DIR/Synch-${TAG}-webos-receiver.ipk"
rm -f "$WEBOS_OUT"
npx --yes -p @webos-tools/cli ares-package -o "$OUT_DIR" "$WEBOS_STAGE"
GENERATED_IPK="$(ls -t "$OUT_DIR"/*.ipk | head -n 1)"
if [[ "$GENERATED_IPK" != "$WEBOS_OUT" ]]; then
  mv -f "$GENERATED_IPK" "$WEBOS_OUT"
fi
echo "==> Packaged webOS: $WEBOS_OUT"

# 3. Roku OS (.zip) — manifest at zip root
ROKU_OUT="$OUT_DIR/Synch-${TAG}-roku-receiver.zip"
rm -f "$ROKU_OUT"
(cd "$ROOT_DIR/receivers/roku-brightscript" && zip -qr "$ROKU_OUT" .)
echo "==> Packaged Roku: $ROKU_OUT"
