# OWW211-KSU

**OPPO Watch 3 Pro（OWW211）手表本机一键越狱 —— KernelSU 临时 root**

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL%203.0-blue.svg)](LICENSE)
![Platform](https://img.shields.io/badge/Platform-OWW211%20%2F%20Android%2011-informational)
![Kernel](https://img.shields.io/badge/Kernel-5.4.134--perf--00522--gb29f81177a79-informational)

不接电脑、不刷机：在手表上点一下，App 会依次完成
**Shizuku 通道 → DirtyFrag 页缓存提权 → uid0 → 部署 ksud/busybox → 加载 `kernelsu.ko`**，
随后 KernelSU Manager 即可正常管理 root（越狱模式，重启后失效）。

> 仅支持 **OWW211 / ColorOS Watch 国行 A.142 / 内核 `5.4.134-perf-00522-gb29f81177a79`**。
> 其它内核 **严禁** 尝试加载本模块（`kernelsu.ko` 与内核 ABI 强绑定）。

## 截图

| 主页 | 关于 | KernelSU Manager |
|---|---|---|
| ![home](docs/home.png) | ![about](docs/about.png) | ![manager](docs/manager.png) |

## 特性

- **纯本机**：越狱全流程在手表内完成，电脑只在首次激活 Shizuku 时用一次。
- **临时 root**：只修改内核内存与页缓存，**不写任何分区**，重启完全恢复。
- **极简实现**：单 Activity + 原生 View，无 Compose / 无前台 Service，尽量降低 860MB 内存设备上的峰值占用。
- **完整日志**：命令、输出、返回码、耗时实时刷在界面上，同时落盘 `files/jailbreak.log`。
- **安全退出**：临时 root 的唯一安全退出方式是重启（App 内「重启手表」）。

## 使用

1. **一次性**：激活 Shizuku 并授权本应用（Shizuku 的启动脚本需要一次 adb，之后由 Shizuku 自身保持）。
2. 打开 App → 点「一键越狱」→ 保持屏幕点亮。
3. 成功后点「打开 KERNELSU」，在 Manager 中授权需要的应用。
4. 重启手表即恢复未越狱状态；重启后再点一次即可。

## 构建

环境：JDK 21、Android SDK（platform 37.0 / build-tools 37.0.0）、Gradle 9.7.1（仓库自带 wrapper）。

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

AGP 9.4.1 自带 Kotlin 支持，**不要**再添加 `org.jetbrains.kotlin.android` 插件（会直接报错）。

### 版本号规则

App 的版本号跟随内置 KernelSU 版本：

```
v0.2.0-32763
  │     └── 内置 KernelSU / Manager 的五位版本号（取自 KsuAssets.MANAGER_VERSION_CODE）
  └──────── 本项目的功能版本
```

- 前段写在 `AppVersion.kt` 的 `APP_VERSION`，**只有 App 功能变化时才手动改**；
  后段 `MANAGER_VERSION_CODE` 由同步脚本随上游更新；
- Gradle 读取两个常量拼出 `versionName` 和 `versionCode`，CI 不写这两个文件里的前段；
- `ksu-build/update_app_assets.sh` 会同步 ko 尺寸/SHA 与 KSU 版本号，但不会碰 `APP_VERSION`。

## 工作原理（简述）

```
Shizuku (uid2000) ──> _sumy_escalate.sh
     │  DirtyFrag：把 36 个块写进 /system/lib/liblog.so 的页缓存
     │  触发 vold / init / WifiHAL → r.sh (uid0) 常驻，.dfr 文件通道
     ▼
insmod kernelsu.ko (allow_shell=1 enforce_selinux=0)
     ▼
部署 /data/adb/ksud、busybox → 校验 su → Manager 加冕
```

提权脚本与资产来自 [OPPOwatch3-pro-dfroot](https://github.com/)，与电脑端
`load_kernelsu.sh` / `run.sh` 使用同一套载荷。

## 已知限制

- **一次开机只能喷写一次**：喷写成功后若后续失败，`h1` 钩子会残留在页缓存里，必须重启再试。
- **不要执行 `ksud unload`**：卸载 LKM 时 KSU 会尝试停 zygote/重启服务，而 liblog 里的
  dfroot 钩子还在，`init` 会直接崩。请用「重启手表」退出。
- **不要编译 `com.android.settings`**：该设备只有 860MB RAM，dex2oat 会把内核压进
  `System is deadlocked on memory`。本 App 在 `ready` 出现后直接跳过 compile。
- 越狱成功后请尽快 `insmod`：`ready` 到 `insmod` 之间的窗口越长，钩子被回收/写坏的概率越大。

## 跟进新版 sKernelSU

Manager 来自上游 [sKernelSU](https://github.com/doubledashdot/sKernelSU)。上游发新版后，
**旧 ko 的 `KSU_VERSION` 会和新 Manager 不匹配**，所以由一条流水线自动跟进。

`ksu-build/` 里的东西为什么必须进仓库：`kernelsu.ko` 的 modversions CRC 只能来自**设备内核**，
`Module.symvers` 是从设备 `vmlinux.bin` 提取的；`.config` 也是设备 `/proc/config.gz` 的导出。
用本地编出来的内核去编模块，vermagic/CRC 一定对不上。

本地手动跑同样的流程：

```bash
git clone --depth 1 --branch v3.3.1+83 https://github.com/doubledashdot/sKernelSU.git upstream
KSU_SRC="$PWD/upstream" WORK=/tmp/ksu-build ./ksu-build/build_ko.sh
./ksu-build/update_app_assets.sh dist/kernelsu.ko <新版 Manager.apk> <KSU版本号>
./gradlew assembleDebug
```

## Release 与版本号

版本号由**源码里的两个常量**拼成，CI 不会擅自改前段：

```
app/src/main/java/com/oww/jailbreak/AppVersion.kt   APP_VERSION = "0.2.0"
app/src/main/java/com/oww/jailbreak/ksu/KsuAssets.kt MANAGER_VERSION_CODE = 32763

versionName = "0.2.0-32763"          （auto 构建再带 -auto）
versionCode = 2032763                （0.2.0 -> 20，再拼 32763）
```

| 渠道 | Tag | 标题 | 说明 |
|---|---|---|---|
| auto | `auto-v0.2.0-32763` | `[AUTO] OWW 越狱 v0.2.0-32763` | 跟随上游最新 release 现场构建，prerelease；关于页标注「自动构建版」 |
| formal | `v0.2.0-32763` | `OWW 越狱 v0.2.0-32763` | **只从 main 的已验证资产构建**，需要 `confirm=verified`；不拉上游 |

### CI 流水线

| Workflow | 触发 | 作用 |
|---|---|---|
| `app-build.yml` | 改动 `app/**`、Gradle、workflow 的 push / PR | 只构建 debug APK 并上传 artifact，**不发版** |
| `ksu-sync.yml` | 每日 03:00 UTC / 手动 | 上游 versionCode 变新时才动作：编 ko、取上游 Manager + `ksud-armv7-linux-androideabi`、更新资产与常量，然后**开 PR**（不直接改 main） |
| `app-release.yml` | 合并 sync PR / 手动 | 合并后自动发正式版；手动可发 auto（跟随上游）或 formal |

### 为什么同步走 PR

CI 编出来的 `kernelsu.ko` 与人工验证过的那份**字节不同**（构建树里的 `compile.h` 等元信息差异），
只能证明 vermagic/CRC 匹配，不能证明运行时不崩。因此：

1. `ksu-sync` 只开 PR，PR 正文里写明设备验证清单；
2. 人工在手表上跑通（`__MOD__1`、`su -c id` = `u:r=ksu:s0`、Manager 加冕）后合并；
3. 合并后 main 上的资产就是验证过的；`ksu-build/synced-version.txt` 变化会**自动触发正式版发布**
   （`app-release.yml` 的 push 触发，只认这个标记文件，改其它文件不会误发）。

`ksud` 必须用上游 release 的 `ksud-armv7-linux-androideabi`（3,970,912 B），
**不要**从 Manager APK 里解 `libksud.so`（2,989,068 B，行为不同）。

本地模拟自动构建：

```bash
./gradlew assembleDebug -PautoBuild=true
```
## 目录结构

```
app/src/main/assets/
├── _sumy_escalate.sh   # 喷写 → 中和 → 触发（与 SMOW/dfroot 同一份）
├── r.sh / sumyd        # uid0 通道 / 钩子页 mlock（当前版本不启动 sumyd）
├── m.img / blocks/     # DirtyFrag 载荷（16MB 镜像 + 36 个 16B 块）
├── dfroot.apk          # DF app（libghost.so 载体）
└── ksu/                # kernelsu.ko / ksud / busybox / manager.apk
app/src/main/java/com/oww/jailbreak/
├── MainActivity.kt     # 状态 / 一键越狱 / 打开 Manager / 重启 / 实时日志
├── AboutActivity.kt    # 隐藏关于页（点主页大标题进入）
├── JbLog.kt            # 全局日志出口（界面 + 落盘）
├── root/               # Shell(Shizuku) / .dfr 通道 / CVE 自举 / Escalation
└── ksu/                # 资产 / 状态 / 越狱编排
```

## 致谢

- [KernelSU](https://github.com/tiann/KernelSU) / [sKernelSU](https://github.com/doubledashdot/sKernelSU) —— 内核模块、ksud、Manager
- [Shizuku](https://github.com/RikkaApps/Shizuku-API) —— uid2000 执行通道
- [HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) —— CVE 自举路径
- [OPPOwatch3-pro-dfroot](https://github.com/) —— DirtyFrag 载荷与触发链
- BusyBox、Kotlin、kotlinx.coroutines、AOSP

## 作者

**IceButBin With Gemini&Deepseek**

- 项目主页：<https://github.com/ReBiliBin/OWW211-KSU>

## 许可证

[GPL-3.0](LICENSE)。本项目分发/加载了 GPL-3.0 的 KernelSU 内核模块与用户态程序，
因此整体以 GPL-3.0 发布。第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

> 仅供自己的设备调试与学习使用。请遵守当地法律法规与设备保修条款，风险自负。
