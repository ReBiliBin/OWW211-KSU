# OWW 越狱

**给 OPPO Watch 3 Pro（OWW211）手表本机用的 KernelSU 一键越狱工具。**

点一下按钮，App 会在手表上自动完成提权和 KernelSU 加载，之后用 KernelSU Manager 管理 root 授权。

> ⚠️ 临时 root：**重启后失效**，重启后重新点一次即可。

![主页](docs/home.png)

## 支持范围

只支持以下设备，**其他机型或内核请勿尝试**：

| 项目 | 要求 |
|---|---|
| 机型 | OPPO Watch 3 Pro（OWW211） |
| 系统 | ColorOS Watch 国行，Android 11，`OWW211_11_A.142` |
| 内核 | `5.4.134-perf-00522-gb29f81177a79` |

## 使用前准备

**先装好 KernelSU Manager**（`who.is.skye.kernalsu`，sKernelSU v3.3.1+83 / 32763）。

> 从 0.2.0 起 Manager 不再打包进本 App：13MB 的安装包会明显挤占这台 860MB 设备的内存。
> 没装 Manager 也能越狱，但装完才方便给 App 授权 root。

再装 **Shizuku** 并激活它（越狱需要借它的 shell 权限，一次性）：

1. 在手表上安装 Shizuku（或 Shevery）；
2. 用一次电脑激活：

```bash
# 找出手表上 Shizuku 的启动库并执行（路径以实际安装为准）
adb shell /data/app/~~xxxx/com.hamondev.shevery-xxxx/lib/arm/libshizuku.so
```

看到 `info: shizuku_server pid is ...` 就表示激活成功。

## 安装

```bash
adb install -r -g OWW-Jailbreak-0.2.0-32763.apk
```

也可以直接把 APK 拷到手表上安装。

## 一键越狱

1. 确认 Shizuku 在运行（App 首页会显示「Shizuku: 已授权」）；
2. 打开 **OWW 越狱**，点「**一键越狱**」；
3. 保持屏幕点亮，等待进度走完（约 1 分钟）；
4. 成功后横幅会变绿「**已越狱 · 模块在位**」，稍等会自动打开 KernelSU；
5. 在 KernelSU Manager 里给需要的 App 授权。

## 使用 root

越狱成功后，命令行或 App 里直接用自带的 su：

```bash
adb shell /data/local/tmp/su -c 'id'
```

> 内核模块现在只负责「加载」，**不再修改任何内核结构**（详见开发文档里的稳定性说明），
> 所以授权走这条 su，而不是 Manager 里的开关。
## 退出越狱

**重启手表即可**，系统完全恢复。

> ❌ 不要执行 `ksud unload`：会直接导致手表重启。

## 常见问题

**Q：点了一键越狱，卡在某一步不动？**
先看日志区最后一行。如果停在「部署并加载 KernelSU」，重启手表再点一次。

**Q：提示「uid0 通道没有响应」？**
说明上一次喷写残留，重启手表后重试。

**Q：提示「Shizuku 未运行 / 未授权」？**
按「使用前准备」重新激活 Shizuku，并在弹窗里允许本应用。

**Q：显示「未越狱」但我刚越狱成功？**
首页状态需要几秒刷新，下拉或重开 App 即可。

**Q：越狱成功后手表自己重启了？**
这是 DirtyFrag 提权链固有的不稳定（见下方「已知限制」）。重启后重新点一次即可。

**Q：越狱成功后能做什么？**
打开 KernelSU Manager 给 App 授权 root，例如终端、文件管理器等。

## 已知限制

- **越狱成功后 1~2 分钟内容易自动重启**：这是提权链（页缓存钩子）本身的固有竞态，成功率并非 100%。建议越狱成功后**尽快完成授权**；失败就重启重试。
- **一次开机只能喷写一次**：失败后请重启再试，不要在同一开机里连续点。
- 内存只有 860MB，运行越狱时请尽量关闭其他应用。
- 只支持上表中的内核版本。

## 免责声明

本项目仅供**自己的设备**调试与学习使用。刷机、root 有风险，可能导致数据丢失或设备异常，请自行承担。请遵守当地法律法规。

## 致谢

- [KernelSU](https://github.com/tiann/KernelSU) / [sKernelSU](https://github.com/doubledashdot/sKernelSU)
- [Shizuku](https://github.com/RikkaApps/Shizuku-API)
- [OPPOwatch3-pro-dfroot](https://github.com/lokkl-LZY/OPPOwatch3-pro-dfroot)（DirtyFrag 提权链）
- [SuMyOWW212-NEXT](https://github.com/Furruka/SuMyOWW212-NEXT) （灵感来源）
- BusyBox、LSPosed HiddenApiBypass、AOSP

## 作者与许可

**IceButBin With Gemini&Deepseek** · <https://github.com/ReBiliBin/OWW211-KSU>

[GPL-3.0](LICENSE)。第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

**开发者**（构建、发版、CI、内部原理）请看 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。
