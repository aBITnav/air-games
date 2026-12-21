#!/usr/bin/env bash
# Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
# Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
# SPDX-License-Identifier: LicenseRef-EASL-1.0
# https://eabhisoft.github.io/eAbhiSoft/license.html

set -euo pipefail

# Build release APK and sideload to a connected Android phone (e.g. Samsung Galaxy Fold) over USB.
# Prerequisites on phone: Settings -> Developer options -> USB debugging ON.

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if [ -z "${JAVA_HOME:-}" ] && [ -d "$HOME/.airgames-toolchain" ]; then
  JDK_DIR="$(find "$HOME/.airgames-toolchain" -maxdepth 2 -name "Contents" -type d | head -n 1)"
  if [ -n "$JDK_DIR" ]; then
    export JAVA_HOME="$JDK_DIR/Home"
  fi
fi

ADB="$(command -v adb || true)"
if [ -z "$ADB" ] && [ -x "$HOME/.airgames-toolchain/sdk/platform-tools/adb" ]; then
  ADB="$HOME/.airgames-toolchain/sdk/platform-tools/adb"
fi

echo "==> Building release APK..."
./gradlew --no-daemon assembleRelease
APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
echo "==> Built: $APK ($(du -h "$APK" | cut -f1))"

if [ -n "$ADB" ]; then
  echo "==> Waiting for USB device..."
  "$ADB" start-server >/dev/null 2>&1 || true
  if "$ADB" get-state >/dev/null 2>&1; then
    echo "==> Installing on device..."
    "$ADB" install -r "$APK"
    echo "==> Launching Air Games..."
    "$ADB" shell monkey -p com.airgames -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
    echo "==> Done!"
  else
    echo "No USB device detected. Plug in your Galaxy Fold with USB debugging enabled, then run:"
    echo "  $ADB install -r \"$APK\""
  fi
else
  echo "adb not found. Copy $APK to your phone to install."
fi
