#!/usr/bin/env bash
# Ganti isi folder web/ dengan versi website terbaru dari zip (mis. website_harga_v176.zip).
# Hanya file front-end yang disalin: bot, SQL, skrip server, dan README TIDAK ikut masuk APK.
# Pakai:  bash tools/sync-web.sh /path/website_harga_v176.zip
set -euo pipefail
ZIP="${1:?pakai: bash tools/sync-web.sh file.zip}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

unzip -q "$ZIP" -d "$TMP"
SRC="$(dirname "$(find "$TMP" -name index.html -not -path '*/login/*' -not -path '*/node_modules/*' | head -n1)")"
[ -f "$SRC/index.html" ] || { echo "index.html tidak ditemukan di zip"; exit 1; }

rm -rf "$HERE/web"
mkdir -p "$HERE/web"
cd "$SRC"
find . -type f \
  ! -path './kuroko-bot/*' ! -path './mc-bot/*' ! -path './tele-bot/*' ! -path './tiktok-bot/*' \
  ! -path './skrip-scrape/*' ! -path './supabase-functions/*' ! -path './reels-storage/*' \
  ! -name '*.sql' ! -name '*.md' ! -name 'README.txt' ! -name 'otp-email-template.txt' \
  -print0 | while IFS= read -r -d '' f; do
    mkdir -p "$HERE/web/$(dirname "$f")"
    cp "$f" "$HERE/web/$f"
  done
echo "Selesai: $(find "$HERE/web" -type f | wc -l) file masuk ke web/. Jangan lupa naikkan versionCode/versionName di app/build.gradle."
