plugins {
    id("com.android.application")
}

android {
    namespace = "com.oww.jailbreak.phone"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.oww.jailbreak.phone"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    // 复用手表 App 的同一批资产（ko/ksud/busybox/manager/m.img/blocks/脚本）
    sourceSets["main"].assets.srcDir("../app/src/main/assets")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // ADB 协议客户端（Apache-2.0）：https://github.com/martinmms/dadb
    implementation(project(":libadb"))
    // 自签名证书（生成 ADB 认证用的 X509）
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.87")
}
