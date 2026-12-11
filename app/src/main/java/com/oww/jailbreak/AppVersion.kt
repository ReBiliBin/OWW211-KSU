package com.oww.jailbreak

/**
 * 本项目自己的功能版本（前段），与内置 KernelSU 版本（后段）拼成完整版本号：
 *
 *     versionName = "$APP_VERSION-$KSU版本"   例如 0.2.0-32763
 *
 * 只有 App 自身功能变化时才改这里；KernelSU 版本来自
 * `KsuAssets.MANAGER_VERSION_CODE`，由同步脚本更新。
 * CI 不会修改这个常量。
 */
const val APP_VERSION = "0.2.0"
