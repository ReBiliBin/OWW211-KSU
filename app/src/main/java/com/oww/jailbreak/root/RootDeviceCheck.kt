package com.oww.jailbreak.root

import android.os.Build
import android.system.Os

internal object RootDeviceCheck {
    fun usesCveBootstrap(): Boolean = RootTargetPolicy.usesCveBootstrap(Build.MODEL.orEmpty())
    fun requiresRootTcp(): Boolean = RootTargetPolicy.requiresRootTcp(Build.MODEL.orEmpty())

    fun rejection(): String? = RootTargetPolicy.rejection(
        model = Build.MODEL.orEmpty(),
        firmware = Build.DISPLAY.orEmpty(),
        kernel = runCatching { Os.uname().release }.getOrDefault(""),
        sdk = Build.VERSION.SDK_INT,
    )
}
