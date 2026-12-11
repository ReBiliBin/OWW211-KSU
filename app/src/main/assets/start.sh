#!/system/bin/sh
# ============================================================
#  SuMy OWW212 —— 电脑激活脚本（类似 Shizuku 的「通过 adb 启动」）
#  由 App 首次启动时导出到外部 files 目录，用一条 adb 命令执行：
#    adb shell sh /sdcard/Android/data/com.furruka.sumyoww212.next/files/start.sh
#  先检查/清理旧版设置残留并验证，再校验设备和授予激活权限。
#  只需一次，之后永久有效；提权在手表上点几下即可。
# ============================================================
PKG=com.furruka.sumyoww212.next

echo "=== SuMy OWW212 激活开始 ==="

KEY=hidden_api_blacklist_exemptions
if ! CURRENT=$(settings get global "$KEY" 2>&1); then
    echo "[FAIL] 无法读取 $KEY，停止激活。"
    exit 1
fi
case "$CURRENT" in
    'LClass1;->method1('|"LClass1;->method1(
12
--runtime-args
--invoke-with
"*)
        echo "[恢复] 检测到旧版 Zygote 设置残留，正在清空..."
        if ! settings put global "$KEY" ''; then
            echo "[FAIL] 清理失败，请勿直接重启或继续提权。"
            exit 1
        fi
        if ! CURRENT=$(settings get global "$KEY") || [ -n "$CURRENT" ]; then
            echo "[FAIL] 未确认设置为空，请勿直接重启或继续提权。"
            exit 1
        fi
        echo "[OK] 残留已清空并读回确认。"
        ;;
    *'
'*)
        echo "[FAIL] 检测到未知多行设置，停止激活；请按公开恢复文档检查。"
        exit 1
        ;;
esac

# 恢复不受机型限制，只有新的激活才检查目标；不支持的设备不能继续注入。
MODEL=$(getprop ro.product.model)
case "$MODEL" in OWW212|OWW211) ;;
    *) echo "[STOP] 设置检查已完成；型号不受支持，拒绝激活。"; exit 1 ;;
esac
if [ "$(getprop ro.build.version.sdk)" != 30 ]; then
    echo "[STOP] 当前设备不是 Android 11，拒绝激活。"
    exit 1
fi
case "$(getprop ro.build.display.id)" in
    "${MODEL}_11_A.142"|"${MODEL}_11_A.142_"*) ;;
    *) echo "[STOP] 固件不是 ${MODEL}_11_A.142，拒绝激活。"; exit 1 ;;
esac
case "$(uname -r)" in
    5.4.134-perf-00522|5.4.134-perf-00522-*) ;;
    *) echo "[STOP] 内核不匹配，拒绝激活。"; exit 1 ;;
esac

if [ "$MODEL" = OWW211 ]; then
    echo "[OK] 设置检查已完成。OWW211 仅通过 Shizuku 激活，请启动 Shizuku 并授权本应用。"
    echo "不授予 CVE 权限，不执行 CVE 注入。"
    exit 0
fi

echo "[1/3] 授予 WRITE_SECURE_SETTINGS（CVE 自举必需）..."
if ! pm grant "$PKG" android.permission.WRITE_SECURE_SETTINGS 2>&1; then
    echo "[FAIL] WRITE_SECURE_SETTINGS 授权失败，停止激活。"
    exit 1
fi

echo "[2/3] 通知权限（Android 11 无此项，自动跳过）..."
if dumpsys package "$PKG" 2>/dev/null | grep -q POST_NOTIFICATIONS; then
    pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>&1
else
    echo "skip: POST_NOTIFICATIONS not declared on this Android"
fi

echo "[3/3] 加入电池白名单..."
dumpsys deviceidle whitelist +"$PKG" 2>&1

echo "--- 校验 ---"
if dumpsys package "$PKG" 2>/dev/null | grep -q "WRITE_SECURE_SETTINGS: granted=true"; then
    echo "[OK] 激活成功！现在在手表上打开 SuMy，点『开始提权』即可。"
else
    echo "[FAIL] WRITE_SECURE_SETTINGS 未授予，请确认手表已开启 USB 调试并允许了本机。"
    exit 1
fi
echo "=== SuMy OWW212 激活结束 ==="
