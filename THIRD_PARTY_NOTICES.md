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

## LibADB Android (vendored)

- 来源: https://github.com/MuntashirAkon/libadb-android (tag 3.1.1)
- 许可: Apache-2.0 / GPL-3.0-or-later 双许可，本项目按 Apache-2.0 使用
- 位置: `libadb/`
- 本地修改: 仅两处，见 `libadb/PATCHES.md`
  - `AdbConnection` 增加「任意输入/输出流」构造函数，用于 USB OTG 传输
  - `KeyPair` 与 4 参构造改为 public，供手机端直接构造连接

## BouncyCastle

- `org.bouncycastle:bcprov-jdk15to18` / `bcpkix-jdk15to18` 1.87
- 许可: Bouncy Castle License (MIT 风格)
- 用途: 生成 ADB 认证所需的 RSA 密钥与自签名证书

## spake2-java

- `com.github.MuntashirAkon.spake2-java:spake2-java:3.0.0`
- 许可: Apache-2.0
- 用途: LibADB 的无线调试配对支持（本项目暂未使用配对功能）
