#!/usr/bin/env bash
# 用上游最新 release 的 Manager / ksud / ko 更新 App 资产（自动构建版用）
#
#   ./ksu-build/update_upstream.sh <manager.apk> [kernelsu.ko] [aapt2路径]
#
# 做的事：
#   1. 从 Manager APK 里取出 lib/armeabi-v7a/libksud.so -> assets/ksu/ksud
#   2. 复制 Manager APK -> assets/ksu/manager.apk
#   3. 传了 ko 的话替换 assets/ksu/kernelsu.ko
#   4. 读 APK 的 versionCode 作为 KSU 版本号，更新 KsuAssets.MANAGER_VERSION_CODE
#      （Gradle 会据此把 versionName 拼成 0.2.0-<code>）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ASSETS="$ROOT/app/src/main/assets/ksu"
MANAGER="${1:?用法: update_upstream.sh <manager.apk> [kernelsu.ko] [aapt2]}"
KO="${2:-}"
AAPT2="${3:-aapt2}"

[ -f "$MANAGER" ] || { echo "找不到 $MANAGER"; exit 1; }

VCODE=$("$AAPT2" dump badging "$MANAGER" 2>/dev/null | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)
[ -n "$VCODE" ] || { echo "无法读取 Manager versionCode（aapt2 路径对吗？）"; exit 1; }

cp "$MANAGER" "$ASSETS/manager.apk"
unzip -p "$MANAGER" lib/armeabi-v7a/libksud.so > "$ASSETS/ksud"
chmod 755 "$ASSETS/ksud" || true

if [ -n "$KO" ]; then
    [ -f "$KO" ] || { echo "找不到 $KO"; exit 1; }
fi

# ko 交给 update_app_assets 拷贝（它会跳过同一文件的 cp）
# 第二个参数用 "-" 表示不换 Manager（避免依赖空参数，WSL 会吞掉空参数）
bash "$ROOT/ksu-build/update_app_assets.sh" "${KO:-$ASSETS/kernelsu.ko}" "-" "$VCODE"
echo "上游组件已更新：manager=$(basename "$MANAGER") ksud=$(stat -c %s "$ASSETS/ksud") bytes versionCode=$VCODE"
