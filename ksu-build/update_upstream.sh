#!/usr/bin/env bash
# 用上游某个 release 的 Manager / ksud / ko 更新 App 资产并同步版本号
#
#   ./ksu-build/update_upstream.sh <manager.apk> <ksud> [kernelsu.ko] [aapt2]
#
# ksud 必须传上游 release 里的 `ksud-armv7-linux-androideabi`（3,970,912 B），
# **不要**从 Manager APK 里解 libksud.so——那是另一个文件（2,989,068 B），行为不同。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ASSETS="$ROOT/app/src/main/assets/ksu"
MANAGER="${1:?用法: update_upstream.sh <manager.apk> <ksud> [kernelsu.ko] [aapt2]}"
KSUD="${2:?缺少 ksud（ksud-armv7-linux-androideabi）}"
KO="${3:-}"
AAPT2="${4:-aapt2}"

[ -f "$MANAGER" ] || { echo "找不到 $MANAGER"; exit 1; }
[ -f "$KSUD" ]    || { echo "找不到 $KSUD"; exit 1; }

VCODE=$("$AAPT2" dump badging "$MANAGER" 2>/dev/null | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)
[ -n "$VCODE" ] || { echo "无法读取 Manager versionCode（aapt2 路径对吗？）"; exit 1; }

cp "$MANAGER" "$ASSETS/manager.apk"
cp "$KSUD" "$ASSETS/ksud"
chmod 755 "$ASSETS/ksud" || true

bash "$ROOT/ksu-build/update_app_assets.sh" "${KO:-$ASSETS/kernelsu.ko}" "-" "$VCODE"
echo "已同步：manager=$(basename "$MANAGER")  ksud=$(stat -c %s "$ASSETS/ksud") B  版本号=$VCODE"
