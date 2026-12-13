# v0.2.0-32763

首个公开版本。给 OPPO Watch 3 Pro（OWW211 / ColorOS Watch A.142 / 5.4.134-perf-00522）的一键越狱工具。

## 特性

- 手表本机运行，不需要电脑（首次激活 Shizuku 除外）
- 一键完成提权 + 加载 KernelSU（sKernelSU 32763）
- 越狱成功后 `su` 可用，KernelSU 内核接口正常
  - `su -c id` → `uid=0, u:r=ksu:s0`
  - `ksud debug version` → `Kernel Version: 32763`
  - `ksud module list` 可用
- App 内置 KernelSU Manager 的检查（Manager 需用户自行安装）
- 加载前自动释放内存（停 Shizuku、清后台、丢页缓存、压碎片）

## 安装

1. 手表先安装 **KernelSU Manager**（`who.is.skye.kernalsu`，sKernelSU v3.3.1+83 / 32763）
2. 安装本 APK
3. 确保 Shizuku 已激活并授权本应用
4. 打开 App → 一键越狱

## 已知限制

- **临时 root**：重启后失效，重新点一次一键越狱即可
- 设备只有 860MB 内存，模块初始化偶尔会 `System is deadlocked on memory`；
  失败时重启手表再试一次
- **Zygisk Next / LSPosed 不建议安装**：实测加载后 1~3 分钟内必然 OOM 重启
- 只支持上表中的固件与内核版本

## 免责声明

仅供自己的设备调试与学习使用。刷机、root 有风险，请自行承担。

---

**IceButBin With Gemini&Deepseek** · <https://github.com/ReBiliBin/OWW211-KSU>
