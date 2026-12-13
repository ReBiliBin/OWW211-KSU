# 开发文档

面向开发者：构建、内部原理、CI 与发版流程。

## 环境

- JDK 21
- Android SDK：platform `android-37.0`、build-tools `37.0.0`
- Gradle 9.7.1（仓库自带 wrapper；本机也可直接用本地 Gradle）

```powershell
$env:ANDROID_HOME='G:\source\oww211-kernelsu\_android_sdk'
$env:GRADLE_USER_HOME='G:\source\oww211-kernelsu\_gradle_home'
cd G:\source\oww211-kernelsu\OWW211-KSU
& 'G:\source\oww211-kernelsu\_gradle_tools\gradle-9.7.1\bin\gradle.bat' --no-daemon assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。

AGP 9.4.1 自带 Kotlin 支持，**不要**再加 `org.jetbrains.kotlin.android` 插件（会直接报错）。

## 版本号

版本号由两个源码常量拼成，CI 不会修改前段：

```kotlin
// app/src/main/java/com/oww/jailbreak/AppVersion.kt
const val APP_VERSION = "0.2.0"

// app/src/main/java/com/oww/jailbreak/ksu/KsuAssets.kt
const val MANAGER_VERSION_CODE = 32763
```

```
versionName = "0.2.0-32763"        → auto 构建追加 "-auto"
versionCode = 2032763              （0.2.0 → 20，再拼 32763）
```

只有 App 自身功能变化时才改 `APP_VERSION`。

## 仓库结构

```
app/src/main/
├── assets/_sumy_escalate.sh   DirtyFrag 喷写 / 触发脚本（设备侧执行）
├── assets/r.sh                uid0 常驻通道（.dfr 文件协议）
├── assets/m.img / blocks/     载荷镜像与 36 个块
├── assets/dfroot.apk          DirtyFrag 载荷 app（com.furruka.ghost）
├── assets/ksu/                kernelsu.ko / ksud / busybox（Manager 由用户自行安装）
└── java/com/oww/jailbreak/
    ├── MainActivity.kt        状态 / 一键越狱 / 重启 / 实时日志
    ├── AboutActivity.kt       隐藏关于页（点主页标题进入）
    ├── JbLog.kt               全局日志出口（界面 + fsync 落盘）
    ├── root/                  Shell(Shizuku) / .dfr 通道 / Escalation
    └── ksu/                   资产 / 状态 / 越狱编排

ksu-build/                     ko 构建与资产同步脚本
docs/                          截图与文档
```

## 越狱流程（设备侧）

```
① 门禁：OWW211 + A.142 + 5.4.134-perf-00522
② Shizuku shell（uid2000）
③ 喷写前预置（内存充裕时做重活）：
   └─ ko / ksud / busybox → /data/local/tmp
      （Manager 不再打包，只做「是否已安装」检查）
④ 执行 _sumy_escalate.sh：
   stage1(h3+p00..p17) → stage2(p18..p27+h1) → 触发 → 等 ready
⑤ 验证 .dfr/ready + r.sh pid
⑥ 一条 root relay：mkdir/cp/chmod → insmod kernelsu.ko allow_shell=1 enforce_selinux=0
⑦ 校验 su → u:r=ksu:s0
⑧ 完成；15s 后按 MemAvailable 决定是否自动打开 Manager
```

关键约定：

- **喷写之后的每一条 relay 都是风险**：每条都会起一个 Shizuku 进程并唤醒等待队列，而此刻内核链表已被 DirtyFrag 改写。历史上把 `am kill-all`、`drop_caches`、删文件、停用 DF 等塞进这个窗口，都会显著提高 panic 概率。
- **部署顺序与电脑端一致**：先 `cp ksud/busybox`，再 `insmod`。
- **预置/预装必须放在喷写之前**：13MB Manager 安装、18MB 文件写入如果发生在 `ready` 之后，会直接 OOM。

## relay 协议（.dfr）

`RootBridge.execRoot` 把命令 base64 后写入 `/data/local/tmp/.dfr/cmd`，`r.sh` 以 uid0 执行并写 `out`。

```sh
D=/data/local/tmp/.dfr
mkdir $D/request.lock || 等待（>5s 强制清理过期锁）
rm -f $D/out
echo <base64> | base64 -d > $D/cmd.app; mv $D/cmd.app $D/cmd
轮询 $D/out
```

过期锁清理是必需的：App 被 lmkd 杀掉时锁目录会残留，否则后续 relay 永远卡住。

## 稳定性：只保留装钩子这一步

功能版 KSU 的初始化原来会依次执行：装 LSM 钩子 → 缓存 SID → 写 cred 模板 →
提权到 root → 记任务链表 → 应用特性。**逐个开启后定位到**：只有第一步是安全的，
后面任何一步启用，都会在几十秒内把内核堆写坏：

- `Oops - undefined instruction`（`binder_dec_node_nilocked` / `rb_insert_color`）
- 或 `System is deadlocked on memory`（堆被写坏后的连锁反应）

原因是 `setup_ksu_cred` / `escape_to_root` / `track_throne` 要按我们打过补丁的
`task_struct`、`cred` 偏移去写内核结构，偏移只要有一点偏差就会踩坏别的对象。

现在模块初始化只做：`apply_kernelsu_rules`（装 LSM 钩子）。这样 KSU 的核心功能
全部可用，且不写任何任务/凭据结构：

```
su -c id             -> uid=0, u:r=ksu:s0
ksud debug version   -> Kernel Version: 32763
ksud module list     -> []
```

实测：加载后连续运行 50 分钟以上无重启。

另外两点：

- 只读槽位改写（LSM 钩子指针、`sys_call_table`）用 vmap 别名，取页前先按地址区间
  分类（线性映射 `virt_to_page`，模块/vmalloc `vmalloc_to_page`），写之前还会整页
  比对，不一致就拒绝写入并打日志 `OWW211: vmap alias mismatch`，绝不静默写坏内存。
- `set_memory_rw` 不能用于内核 text：ARM32 的 `set_memory_*` 不拆 1MB section，
  碰到 section 会写坏页表，insmod 当场崩。

## 已知不稳定（重要）

实机 pstore 抓到过三类崩溃：

1. `Kernel panic - not syncing: System is deadlocked on memory`
   860MB 设备、空闲内存常只剩十几 MB，一次性大分配会触发直接回收死锁。
   → 对策：重活前置；不要在同一条 relay 里做会引发大量进程退出的操作。
2. `Unable to handle kernel paging request at virtual address fffffff4 / PC is at __wake_up_common+0x84`
   内核链表被 DirtyFrag 写坏后，下一次等待队列唤醒踩空。
   → 对策：喷写后尽量少做动作。
3. 越狱成功后 1~2 分钟自动重启
   DF app 的 P2Service 会复活重喷 `t065 blk0`，把 h1 钩子写坏。
   → 待解决：需要在安全时机停用 DF app，或把钩子页 `mlock` 住（历史上 `sumyd` 就是干这个的）。

调试方法：拿到 uid0 后读 `/sys/fs/pstore/dmesg-ramoops-0`（普通 shell 无权限）。

## CI

| Workflow | 触发 | 作用 |
|---|---|---|
| `app-build.yml` | 改 `app/**`、Gradle、workflow 的 push / PR | 只构建 debug APK 并上传 artifact，**不发版** |
| `ksu-sync.yml` | 每日 03:00 UTC / 手动 | 上游 versionCode 变新时才动作：编 ko、取上游 Manager + `ksud-armv7-linux-androideabi`、更新资产与常量、**开 PR**（不直接改 main） |
| `app-release.yml` | 合并 sync PR / 手动 | 合并后自动发正式版；手动可发 auto（跟随上游）或 formal |

### 发版流程

```
上游发新版
  → ksu-sync 开 PR（ci/ksu-<version>）
  → 设备上验证 PR 构建的包（__MOD__1、su、Manager 加冕）
  → 合并 PR（ksu-build/synced-version.txt 变化会触发正式版构建）
  → 发布 v0.2.0-<KSU>
```

手动发版：Actions → `App release` → `channel=formal`、`confirm=verified`。
formal **只从 main 的已验证资产构建**，不拉上游。

### 签名

默认是 AGP 自动生成的 debug keystore（CI 每次运行都会换，导致无法覆盖安装）。
正式发版前配置固定签名（4 个 Secrets）：

| Secret | 内容 |
|---|---|
| `KSU_KEYSTORE_B64` | `base64 -w0 oww-release.jks` |
| `KSU_KEYSTORE_PASSWORD` | keystore 密码 |
| `KSU_KEY_ALIAS` | `oww` |
| `KSU_KEY_PASSWORD` | key 密码 |

生成 keystore（PowerShell / cmd 均可）：

```powershell
.\ksu-build\gen-keystore.ps1 -Password "你的密码"
```

## ksu-build

| 脚本 | 作用 |
|---|---|
| `build_ko.sh` | 下载 linux-5.4.134、写设备 `.config`、**应用 `patch_headers.py` 结构体布局补丁**、`modules_prepare` + `security/selinux/`、打 KSU 补丁、编译、`verify_ko.py` 校验 |
| `verify_ko.py` | 校验 vermagic / `__versions` CRC / 符号版本，不匹配则失败 |
| `update_app_assets.sh` | 更新 ko 尺寸、`MODULE_SHA256`、`MANAGER_VERSION_CODE` |
| `update_upstream.sh` | 用上游 Manager APK + `ksud-armv7-linux-androideabi` 更新资产 |
| `gen-keystore.ps1` | 生成签名 keystore 并输出 Secrets |

**`patch_headers.py` 不能省**：主线 5.4.134 与 OWW211 有三处结构体布局差异（`struct module` 的
`module_kobject`、`policydb`、`task_struct` 的 WALT 偏移），不把补丁打进内核树就编模块，
偏移会全错，加载后直接写坏内核链表（实机表现：`__wake_up_common` 页错误 panic）。
历史教训：CI 早期版本漏了这一步，产物比验证版大 64 字节且必然崩。

构建输入必须进仓库的原因：`kernelsu.ko` 的 modversions CRC 只能来自**设备内核**，
`Module.symvers` 从设备 `vmlinux.bin` 提取，`.config` 来自设备 `/proc/config.gz`。
用本地编出来的内核去编模块，vermagic/CRC 一定对不上。

`ksud` 必须用上游 release 的 `ksud-armv7-linux-androideabi`（3,970,912 B），
**不要**从 Manager APK 解 `libksud.so`（2,989,068 B，是另一个文件）。

## 待办

- 越狱后自动重启的根因处理（停用 DF / mlock 钩子页）；
- 评估用前台 Service 提升进程优先级，避免 App 被 lmkd 杀掉；
- 固件 OTA 后的适配（重新提取 config/symvers、核对结构体偏移）。
