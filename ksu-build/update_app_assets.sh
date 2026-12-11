#!/usr/bin/env bash
# 把新编出的 ko / Manager 同步进 App 资产，并自动更新尺寸与 SHA-256 常量。
#
#   ./build/update_app_assets.sh dist/kernelsu.ko /path/to/manager.apk
#
# 只改三个地方：
#   app/src/main/assets/ksu/kernelsu.ko
#   app/src/main/assets/ksu/manager.apk
#   KsuJailbreak.kt 的 EXPECTED_SIZE[MODULE] 与 KsuAssets.kt 的 MODULE_SHA256
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KO="${1:?用法: update_app_assets.sh <kernelsu.ko> [manager.apk]}"
MANAGER="${2:-}"

[ -f "$KO" ] || { echo "找不到 $KO"; exit 1; }

cp "$KO" "$ROOT/app/src/main/assets/ksu/kernelsu.ko"
if [ -n "$MANAGER" ]; then
    [ -f "$MANAGER" ] || { echo "找不到 $MANAGER"; exit 1; }
    cp "$MANAGER" "$ROOT/app/src/main/assets/ksu/manager.apk"
fi

SIZE=$(stat -c %s "$ROOT/app/src/main/assets/ksu/kernelsu.ko")
SHA=$(sha256sum "$ROOT/app/src/main/assets/ksu/kernelsu.ko" | cut -d' ' -f1)

sed -i "s/KsuAssets.MODULE to [0-9_]*L/KsuAssets.MODULE to ${SIZE}L/" \
    "$ROOT/app/src/main/java/com/oww/jailbreak/ksu/KsuJailbreak.kt"
sed -i "s/const val MODULE_SHA256 = \"[0-9a-f]*\"/const val MODULE_SHA256 = \"${SHA}\"/" \
    "$ROOT/app/src/main/java/com/oww/jailbreak/ksu/KsuAssets.kt"

echo "ko:      $SIZE bytes  sha256=$SHA"
echo "已更新 app/src/main/assets/ksu/ 与两个常量，记得重新构建 APK 并提交。"
