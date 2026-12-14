# Zygisk on OWW211 — 实验记录（2026-12-14 夜）

目标：在手表上跑通任意开源 Zygisk 实现（优先 ReZygisk，AGPL-3.0）。

## 结论（先说结果）

**结构性不可能，不是代码问题。**

Zygisk 的注入必须发生在 **zygote 启动的那一刻**。在这台设备上：

| 尝试 | 结果 |
|---|---|
| `stop` / `start`（init 命令） | `Unable to stop service 'zygote'`（被 init 拒绝） |
| `setprop ctl.stop zygote` + 稍后 `start` | zygote 被杀 → init 判定启动失败 → **整机重启** |
| `setprop ctl.stop zygote` + **立即** `start`（无间隔） | 同上，仍然重启 |
| `zygisk-ptrace32 trace <zygote_pid> --restart` | 杀掉 zygote 后不再复活 → 重启 |
| `ksud soft-reboot`（保持内核） | 能成功一次（Zygisk Next 的 daemon 起来了），之后仍然重启 |

原因：**Android init 有启动失败检测**——zygote/system_server 意外死亡就 `reboot()`。
而我们没有解锁 bootloader，KSU 只能开机后 `insmod`，**永远赶不上 zygote 启动**。

## 但这轮把路铺好了

### ReZygisk 在 ARM32 上编译成功

产物（armv7a, API 30）：

```
bin/armeabi-v7a/zygiskd          38,720 B
lib/armeabi-v7a/libzygisk.so     79,208 B
lib/armeabi-v7a/libzygisk_ptrace.so  61,732 B
```

`zygisk-ptrace32` = `libzygisk_ptrace.so` 改名，是 ptrace 注入器。

### 构建踩的坑（下次直接照做）

1. **NDK**：ReZygisk 的 `common.mk` 硬编码 `linux-x86_64` 工具链 → Windows 版 NDK 不够用，
   要在 WSL 里用 Linux 版 NDK（r27c）。
2. **zip 里的符号链接**：用 Python `zipfile` 解压 NDK 会把 `clang -> clang-18` 变成普通文件
   （内容就是 "clang-18"）。修法见 `_work/fix_ndk_symlinks.py`：扫描 bin/ 里 <64 字节、
   内容像文件名的普通文件，重建为符号链接。
3. **子模块**：`loader/src/external/{plti,csoloader}` 是 submodule，浅克隆不会拉。
   WSL 里 git 连 GitHub 会 TLS 中断，改用 Windows 端 clone 再拷进 WSL。
4. **CRLF**：Git for Windows 的 clone 带 CRLF，拷进 WSL 后要 `sed -i 's/\r$//'`，
   否则 Makefile/脚本会出怪问题。
5. **签名**：`scripts/sign.py` 需要 Python `cryptography`（WSL 没 pip）→ 把 Makefile 里
   `sign.py` 那行改成 `|| true`，跳过签名。
6. **校验文件**：KSU 的模块安装器会校验每个文件的 `<name>.sha256`。
   跳过签名后要自己补：对 zip 里每个文件算 sha256 写成 `<name>.sha256`（纯 hash，一行）。
7. **machikado.arm**：Android 12+ 才需要的预编译组件，源码里没有。
   Android 11 设备可以直接从 `customize.sh` 里删掉那 4 行 `extract 'machikado.*'`。
8. **`zip` 命令**：WSL 没装 zip，Makefile 里那条要换成 python 打包（或 apt install zip）。

### 装上去之后是能跑的

```
/data/adb/modules/rezygisk/          ← ksud module install 成功
10975  1  zygisk-ptrace32   S        ← monitor 守护进程
/data/adb/rezygisk/init_monitor      ← 控制 socket
```

`ksud post-fs-data` 会执行它的 `post-fs-data.sh`，monitor 就位，等待**新的 zygote**。
问题只在于：这台设备上造不出"新的 zygote"而不重启整机。

## 如果以后想真正跑通 Zygisk

只有一条路：**让 KSU 在开机时就存在**。

```
解锁 bootloader
  → 刷入带 KSU 的 boot（或用 ksuinit 的 LKM 方案）
  → post-fs-data 在 zygote 之前跑
  → Zygisk 正常注入
```

解锁的唯一已知路线是 keymaster TA 那条（见 `OWW251` 工具包的分析）：
改 RPMB 里的设备状态骗过 verifiedboot。但需要 OWW211 的签名 firehose loader +
keymaster 分区回读，目前都没有。

## 相关文件

- 构建脚本：`_work/build_rezygisk5.sh`（含签名/zip 绕过）
- NDK 修复：`_work/fix_ndk_symlinks.py`
- 打包补校验：`_work/patch_nomachikado2.py`
- 模块 zip：`_work/ReZygisk-v0.1.0-nomachikado.zip`
- 测试脚本：`_work/rz_*.sh`

## 补充：userspace reboot 也试过了（用户指出的标准做法）

别的设备越狱后是跑一次 **soft reboot / userspace reboot** 来激活模块——这个思路是对的，
而且这台设备的 init 确实带了 userspace reboot 的实现：

```
strings /system/bin/init | grep userspace
  → userspace-reboot-requested trigger
  → reboot,userspace
  → sys.init.userspace_reboot.in_progress
  → init.userspace_reboot.is_supported
/system/etc/init/hw/init.rc 里也有 userspace-reboot 的 action
```

但实测三种入口全部变成整机重启（kernel uptime 归零）：

| 命令 | 结果 |
|---|---|
| `reboot userspace`（toybox） | 整机重启 |
| `setprop sys.powerctl reboot,userspace` | 整机重启 |
| `ksud soft-reboot` | 有一次成功（daemon 起来了），之后仍整机重启 |

推测：这家 OTA 的 init 虽然保留了 userspace-reboot 的字符串/action，但实际执行时
`userspace-reboot` 的 trigger 没有把 zygote 正常拉起，init 的启动失败检测接管 → 整机重启。

**结论不变**：在这台设备上无法让 zygote 重新启动而不重启整机，Zygisk 注入时机永远拿不到。

## 决定性证据：这台设备的 userspace reboot 根本没启用

用 root（.dfr 通道，uid 0）直接查属性和设属性：

```
is_supported=[]                                    ← init.userspace_reboot.is_supported 为空
setprop sys.powerctl reboot,userspace
  → Failed to set property 'sys.powerctl' to 'reboot,userspace'.
  → setprop_rc=1                                   ← init 直接拒绝
uptime 106.53 65.64                                ← 没有重启，setprop 失败
```

结论：

- init 的二进制里**保留了** `userspace-reboot-requested`、`reboot,userspace` 这些字符串
  （所以 `strings /system/bin/init` 能搜到，`init.rc` 里也有 `on userspace-reboot-requested`），
  但运行时 `init.userspace_reboot.is_supported` **是空的**——这套机制在这台设备上没启用。
- 因此 `ksud soft-reboot` 设置 `sys.powerctl` 会失败，随后走它的 fallback（整机重启）。
- 昨晚 23:51 那次"软重启成功"（uptime 连续、zygote 换了 pid、zn-daemon 起来）最可能是
  Zygisk Next 注入把 zygote 弄死后框架自动重启的假象，而不是真正的 userspace reboot。

这就是为什么「别的设备越狱后跑一次 soft reboot 激活模块」在这台表上无效：
**它的 init 不提供 userspace reboot**。

## 更正：软重启其实"启动了"，但卡在停 zygote

用户观察到：`ksud soft-reboot` 之后**没有开机第一屏**，直接进了表盘（但表盘加载异常），
待一会儿后自动重启。这说明 userspace reboot **确实开始了**，不是完全不存在。

用 uptime + 属性跟踪到的真实过程：

```
[11:43:22] uptime 159  boot_completed=0  zygote 439   ← 软重启开始
[11:43:52] uptime 174  boot_completed=0               ← init 执行 on userspace-reboot-requested
                                                         （第一件事就是清空 sys.boot_completed，
                                                          所以 uptime 连续但框架已停）
[11:44:11] uptime 14                                  ← 约 4 分钟后整机重启
```

另一次（无 swapfile 时）持续 6 分钟以上：

```
uptime 179 → 453 连续增长，boot_completed 一直是 0，zygote 439 始终活着
```

关键证据——**init 停不掉 zygote**：

```
service zygote /system/bin/app_process -Xzygote /system/bin --zygote --start-system-server
    class main
stop zygote
  → Unable to stop service 'zygote'    rc=1
  → zygote 还在跑
kill -9 <zygote>
  → 整机重启（init 判定启动失败）
```

所以链条是：

1. init 的 userspace reboot 需要先停掉 zygote；
2. 这台 OPPO 的 init **拒绝停 zygote**（`Unable to stop service 'zygote'`）；
3. 于是 userspace reboot 卡住（框架停着、表盘半死），数分钟后看门狗/框架失败 → 整机重启；
4. 用户看到的"没有第一屏、进表盘、再重启"就是这个过程。

结论不变但原因更准确：**不是"没有软重启"，而是"软重启卡在停 zygote 这一步"**。
要让 Zygisk 拿到新 zygote，仍然只能让 KSU 在开机时就存在（解锁 BL）。
