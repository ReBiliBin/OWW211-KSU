# 第三方组件声明

本项目分发或使用了以下开源组件，版权归各自作者所有。

| 组件 | 版本 | 许可证 | 用途 | 链接 |
|---|---|---|---|---|
| KernelSU / sKernelSU | 3.3.1+83 (32763) | GPL-3.0 | `kernelsu.ko` 内核模块、`ksud`、Manager | https://github.com/tiann/KernelSU · https://github.com/doubledashdot/sKernelSU |
| BusyBox | 1.36.x | GPL-2.0 | `/data/adb/ksu/bin/busybox` | https://busybox.net |
| Shizuku API | 13.1.5 | Apache-2.0 | uid2000 执行通道 | https://github.com/RikkaApps/Shizuku-API |
| HiddenApiBypass | 6.1 | Apache-2.0 | CVE-2024-31317 自举路径 | https://github.com/LSPosed/AndroidHiddenApiBypass |
| Kotlin / kotlinx.coroutines | 2.4.20 / 1.11.0 | Apache-2.0 | App 运行时 | https://kotlinlang.org |
| OPPOwatch3-pro-dfroot | - | 见上游仓库 | DirtyFrag 载荷（`m.img`、`r.sh`、`blocks`、`dfroot.apk`） | 上游仓库 |
| Android Open Source Project | Android 11 | Apache-2.0 | 系统组件与框架接口 | https://source.android.com |

## GPL 说明

`kernelsu.ko`、`ksud`、KernelSU Manager 均为 GPL-3.0 作品，其完整源码见
<https://github.com/tiann/KernelSU> 与 <https://github.com/doubledashdot/sKernelSU>。
本仓库以 GPL-3.0 整体发布，完整许可证文本见 [LICENSE](LICENSE)。

如你是某个组件的作者且认为本项目的使用方式不当，请通过项目主页联系我们，我们会及时处理。
