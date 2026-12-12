package com.oww.jailbreak.ksu

import android.content.Context
import java.io.InputStream

/**
 * APK 内置的 KernelSU 组件与设备端路径。
 *
 * 这些资产就是 `out/` 里已经在 OWW211 实机验证过的成品：
 * - kernelsu.ko  : ARMv7 5.4 LKM（sha256 512fcbd7…）
 * - ksud         : ksud-armv7-linux-androideabi（sha256 005a3418…）
 * - busybox      : ARMv7 busybox（sha256 6fa27019…）
 * - manager.apk  : sKernelSU Manager v3.3.1+83 (32763)，签名在 kernelsu.ko 的白名单内
 *
 * 注意：文件名全部小写、无扩展名歧义，避免 AssetManager 在大小写敏感/不敏感文件系统间行为不一致。
 */
object KsuAssets {
    const val ASSET_DIR = "ksu"

    const val MODULE = "kernelsu.ko"
    const val KSUD = "ksud"
    const val BUSYBOX = "busybox"
    const val MANAGER = "manager.apk"

    /** 与 out/ 成品一致，用于部署前校验，防止打包时被截断。 */
    const val MODULE_SHA256 = "053d825b3b26b459fee2e49965ee7aaceb489fe4ec771c2588ba3537d0abf9ca"
    const val KSUD_SHA256 = "005a34189b29c507e508ddc72fb21cb11f5fa6f06859026052440b20eabf4247"
    const val BUSYBOX_SHA256 = "6fa270197894b4963a08fd34d5ef12d38eb37784e29b1e4fd07249b665cd30d0"

    const val MANAGER_PACKAGE = "who.is.skye.kernalsu"
    const val MANAGER_VERSION_CODE = 32763
    const val MANAGER_VERSION_NAME = "v3.3.1+83"

    const val TMP = "/data/local/tmp"
    const val MODULE_STAGE = "$TMP/kernelsu.ko"
    const val KSUD_STAGE = "$TMP/ksud"
    const val BUSYBOX_STAGE = "$TMP/busybox"
    const val MANAGER_STAGE = "$TMP/_ksu_manager.apk"

    const val ADB_DIR = "/data/adb"
    const val KSU_DIR = "$ADB_DIR/ksu"
    const val KSU_BIN_DIR = "$KSU_DIR/bin"
    const val KSUD_TARGET = "$ADB_DIR/ksud"
    const val BUSYBOX_TARGET = "$KSU_BIN_DIR/busybox"

    /**
     * insmod 参数。
     *
     * 诊断实验：先关掉所有内核钩子特性（su_compat / kernel_umount / sulog /
     * adb_root / selinux_hide / shell_su_adb_only），观察随机内存破坏是否消失。
     * su 由我们自己的 .dfr 脚本提供，不依赖 su_compat。
     */
    const val INSMOD_PARAMS = "allow_shell=1 enforce_selinux=0 " +
        "force_feature=su_compat:0,kernel_umount:0,sulog:0,adb_root:0,selinux_hide:0,shell_su_adb_only:0"

    fun open(ctx: Context, name: String): InputStream = ctx.assets.open("$ASSET_DIR/$name")
}
