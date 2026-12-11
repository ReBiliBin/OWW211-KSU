#!/usr/bin/env bash
# 把新编出的 ko / Manager 同步进 App 资产，并自动更新尺寸与 SHA-256 常量。
#
#   ./ksu-build/update_app_assets.sh dist/kernelsu.ko /path/to/manager.apk 32763
#
# 只改三个地方：
#   app/src/main/assets/ksu/kernelsu.ko
#   app/src/main/assets/ksu/manager.apk
#   KsuJailbreak.kt 的 EXPECTED_SIZE[MODULE]
#   KsuAssets.kt 的 MODULE_SHA256 / MANAGER_VERSION_CODE（传了第三个参数才改）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KO="${1:?用法: update_app_assets.sh <kernelsu.ko> [manager.apk] [ksu_version]}"
MANAGER="${2:-}"
KSU_VERSION="${3:-}"

[ -f "$KO" ] || { echo "找不到 $KO"; exit 1; }

DEST_KO="$ROOT/app/src/main/assets/ksu/kernelsu.ko"
if [ "$(realpath "$KO")" != "$(realpath "$DEST_KO")" ]; then
    cp "$KO" "$DEST_KO"
fi
if [ -n "$MANAGER" ] && [ "$MANAGER" != "-" ]; then
    [ -f "$MANAGER" ] || { echo "找不到 $MANAGER"; exit 1; }
    DEST_APK="$ROOT/app/src/main/assets/ksu/manager.apk"
    if [ "$(realpath "$MANAGER")" != "$(realpath "$DEST_APK")" ]; then
        cp "$MANAGER" "$DEST_APK"
    fi
fi

SIZE=$(stat -c %s "$ROOT/app/src/main/assets/ksu/kernelsu.ko")
SHA=$(sha256sum "$ROOT/app/src/main/assets/ksu/kernelsu.ko" | cut -d' ' -f1)

sed -i "s/KsuAssets.MODULE to [0-9_]*L/KsuAssets.MODULE to ${SIZE}L/" \
    "$ROOT/app/src/main/java/com/oww/jailbreak/ksu/KsuJailbreak.kt"
sed -i "s/const val MODULE_SHA256 = \"[0-9a-f]*\"/const val MODULE_SHA256 = \"${SHA}\"/" \
    "$ROOT/app/src/main/java/com/oww/jailbreak/ksu/KsuAssets.kt"

if [ -n "$KSU_VERSION" ]; then
    sed -i "s/const val MANAGER_VERSION_CODE = [0-9]*/const val MANAGER_VERSION_CODE = ${KSU_VERSION}/" \
        "$ROOT/app/src/main/java/com/oww/jailbreak/ksu/KsuAssets.kt"
    echo "KSU 版本号: $KSU_VERSION（Gradle 会自动把 versionName 拼成 0.2.0-${KSU_VERSION}）"
fi

echo "ko:      $SIZE bytes  sha256=$SHA"
echo "已更新 app/src/main/assets/ksu/ 与两个常量，记得重新构建 APK 并提交。"
