# PC 测试台

用电脑（adb）驱动手表做 KernelSU 相关实验，避免手表端 App 的内存占用干扰结果。

## 用法

```powershell
$env:ADB = 'G:\source\oww211-kernelsu\_android_sdk\platform-tools\adb.exe'
$env:DEVICE_SERIAL = '2319eeda'

cd G:\source\oww211-kernelsu\OWW211-KSU\pc-test

# 最常用：重启 -> 喷雾 -> 加载 -> 功能验证 -> 采样 5 分钟
.\run.ps1 -Reboot -Soak 300

# 只加载并验证（前提：本次开机还没喷雾过）
.\run.ps1

# 模块挂载实验（tmpfs upper overlay）
.\run.ps1 -MountTest

# Zygisk Next 实验（需要 pc-test\zips\zygisk-next.zip）
.\run.ps1 -Zygisk
```

## 它做了什么

1. 推资产（m.img / 喷雾脚本 / su / ksud / busybox / ko / blocks）到 `/data/local/tmp`
2. 跑 `_sumy_escalate.sh` 拿 uid0 的 `.dfr` 通道
3. 腾内存（杀 Shizuku、清后台、丢页缓存、压碎片）后 `insmod`
4. 验证：模块在位 / SELinux / `su -c id` / `CapEff` / `ksud debug version` / `module list`
5. 可选：模块挂载实验、Zygisk 实验、内存采样

日志在 `logs\run-<时间>.log`。

## 为什么要有它

手表只有 860MB，App 自己是几十 MB 的负担；而且喷雾**一次开机只能成功一次**，
手工反复试很容易把状态搞乱。这个脚本把顺序固定下来，每步的输出去哪都可查。

## 注意

- `kernelsu.ko` 默认用本目录下的（从已验证的 APK 里解出来的稳定版，
  sha `48ae6edd…`）；没有才回退到 `dist\kernelsu.ko`
- 喷雾一次开机只能一次：脚本跑第二次会失败，加 `-Reboot` 重来
- 手表崩了的话 adb 会掉线，脚本会报「设备掉线」，重启手表即可
