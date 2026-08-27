#!/usr/bin/env bash
# RE-001 · Read-only device/package baseline collector.
# Collects VERSION/PACKAGE metadata ONLY. Never captures screen content or user data.
# Output feeds docs/reverse-engineering/hyperos-3-a16-fuxi/package-info.md (DESIGN §14/§71).
#
# Usage:  scripts/re/device-facts.sh [SERIAL]
#   SERIAL optional; if omitted uses the single connected device.
set -euo pipefail

ADB="adb"
SERIAL="${1:-}"
if [ -n "$SERIAL" ]; then ADB="adb -s $SERIAL"; fi

echo "== connected devices =="
adb devices -l || true

echo
echo "== device identity (getprop) =="
for p in ro.product.device ro.product.model ro.build.fingerprint \
         ro.build.version.sdk ro.build.version.release \
         ro.mi.os.version.code ro.mi.os.version.name ro.miui.ui.version.name; do
  printf "%-32s %s\n" "$p" "$($ADB shell getprop "$p" 2>/dev/null | tr -d '\r')"
done

echo
echo "== target package: com.miui.screenshot =="
$ADB shell dumpsys package com.miui.screenshot 2>/dev/null \
  | grep -Ei 'versionName|versionCode|minSdk|targetSdk' | head -n 8 | tr -d '\r'
echo "apk path:"
$ADB shell pm path com.miui.screenshot 2>/dev/null | tr -d '\r'

echo
echo "== related system packages (version only) =="
for pkg in com.android.systemui com.xiaomi.aiasst.vision com.miui.contentcatcher com.xiaomi.scanner; do
  vc="$($ADB shell dumpsys package "$pkg" 2>/dev/null | grep -Ei 'versionCode' | head -n1 | tr -d '\r')"
  printf "%-28s %s\n" "$pkg" "${vc:-<not found>}"
done

echo
echo "== screen-recognition permission on screenshot (pipeline check) =="
$ADB shell dumpsys package com.miui.screenshot 2>/dev/null \
  | grep -i 'READ_SCREEN_RECOGNITION_PROVIDER' | tr -d '\r' || echo "(not granted / not present)"

echo
echo "Done. This script is READ-ONLY: no screen capture, no writes to the device."
