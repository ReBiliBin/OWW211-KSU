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

- `versionName` / Release tag 都按这个格式；
- 更新 ko/Manager 后只需改 `KsuAssets.MANAGER_VERSION_CODE`（`ksu-build/update_app_assets.sh`
  会同步 ko 尺寸与 SHA，但版本号需跟着上游 release 手动填），Gradle 会自动拼出版本号与
  `versionCode = 20000 + KSU版本`；
- 只有 App 自身功能变化时才递增前面的 `0.2.x`。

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

所有 release 都是给用户装的，命名统一为 **`v0.2.0-<KSU五位版本号>`**：

| 渠道 | Tag | 标题 | 说明 |
|---|---|---|---|
| auto | `auto-v0.2.0-32763` | `[AUTO] OWW 越狱 v0.2.0-32763` | 每日自动跟进上游，prerelease；关于页标注「自动构建版」 |
| formal | `v0.2.0-32763` | `OWW 越狱 v0.2.0-32763` | 手动触发 `channel=formal`，验证过再发 |

流水线在构建前会把新组件**提交回仓库**（`app/src/main/assets/ksu/` 与
`KsuAssets.MANAGER_VERSION_CODE`），所以 `git clone` 后直接 `./gradlew assembleDebug`
拿到的就是对应版本的最新 KernelSU，不需要自己再同步。

`app-build.yml`（每次 push/PR 跑的那个）只做构建检查，**不发布任何东西**，产物只在该
次 Actions 运行的 artifact 里。

### CI 流水线

| Workflow | 触发 | 作用 |
|---|---|---|
| `app-build.yml` | 改动 `app/**`、Gradle、workflow 文件的 push / PR | 只构建 debug APK 并上传 artifact，做合并前检查 |
| `app-release.yml` | 每日 03:00 UTC / 手动（可选 auto 或 formal） | 编对应版本的 ko → 同步最新 Manager/ksud → 打包 APK → 按上表发布 |

本地模拟自动构建：

```bash
./gradlew assembleDebug -PautoBuild=true
```
## 签名

默认情况下 AGP 使用**自动生成的 debug keystore**：

- 本地：`~/.android/debug.keystore`（证书 `CN=Android Debug`）；
- CI：**每次运行都会新生成一个随机 debug keystore**，所以不同次构建、以及 CI 与本地之间签名不同，
  产物**无法互相覆盖安装**（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。

正式发布前请配置固定签名（生成一次，务必离线备份；丢了就无法给老用户发更新）：

一条命令生成并打印需要的 secrets（PowerShell / cmd 均可）：

```powershell
# PowerShell 7
.\ksu-build\gen-keystore.ps1 -Password "你的密码"

# cmd.exe 或 Windows PowerShell 5.1
powershell -NoProfile -ExecutionPolicy Bypass -File .\ksu-build\gen-keystore.ps1 -Password "你的密码"
```

它会生成 `oww-release.jks` 并输出 4 个 secret 的值；装了 `gh` 并已登录的话加 `-SetSecrets` 可自动写入仓库。

手动生成等价于：

```bash
keytool -genkeypair -keystore oww-release.jks -alias oww \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=OWW211 KSU, O=OWW211, C=CN"
```

在仓库 Settings → Secrets and variables → Actions 添加：

| Secret | 内容 |
|---|---|
| `KSU_KEYSTORE_B64` | `base64 -w0 oww-release.jks` 的输出 |
| `KSU_KEYSTORE_PASSWORD` | keystore 密码 |
| `KSU_KEY_ALIAS` | `oww` |
| `KSU_KEY_PASSWORD` | key 密码 |

配置后 CI 会用固定签名；本地构建同理：

```bash
export KSU_KEYSTORE_PATH=$PWD/oww-release.jks
export KSU_KEYSTORE_PASSWORD=...
export KSU_KEY_ALIAS=oww
export KSU_KEY_PASSWORD=...
./gradlew assembleDebug
```

未配置时流水线会输出一条 warning 并回退 debug 签名。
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
