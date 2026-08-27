#!/usr/bin/env bash
# RE-002 · Read-only pull of com.miui.screenshot base.apk for offline JADX/DexKit analysis.
# Pulls to re-artifacts/ (git-ignored). Does NOT modify the device. Does NOT replace any system APK.
# NEVER pull/inspect user screenshots — only the app binary.
set -euo pipefail

ADB="adb"
SERIAL="${1:-}"
if [ -n "$SERIAL" ]; then ADB="adb -s $SERIAL"; fi

REPO_ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT_DIR="$REPO_ROOT/re-artifacts"
mkdir -p "$OUT_DIR"

VC="$($ADB shell dumpsys package com.miui.screenshot 2>/dev/null | grep -Ei 'versionCode' | head -n1 | grep -oE '[0-9]+' | head -n1 || true)"
VC="${VC:-unknown}"

APK_PATH="$($ADB shell pm path com.miui.screenshot 2>/dev/null | sed 's/^package://' | tr -d '\r' | head -n1)"
if [ -z "$APK_PATH" ]; then
  echo "ERROR: could not resolve com.miui.screenshot apk path." >&2
  exit 1
fi

DEST="$OUT_DIR/com.miui.screenshot-$VC.apk"
echo "Pulling (read-only):"
echo "  from: $APK_PATH"
echo "  to:   $DEST"
$ADB pull "$APK_PATH" "$DEST"

echo
echo "Done. $DEST is git-ignored (see .gitignore). Analyze with JADX/DexKit per jadx-notes.md."
echo "Reminder: do not commit APKs; do not overwrite the device's /product MIUIScreenshot.apk."
