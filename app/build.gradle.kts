plugins {
    id("com.android.application")
}

// 版本号跟内置 KernelSU 走：v0.2.0-32763（前面是我们的版本，后面是 KSU 版本）
val ksuVersion = file("src/main/java/com/oww/jailbreak/ksu/KsuAssets.kt")
    .readText()
    .let { Regex("MANAGER_VERSION_CODE\\s*=\\s*(\\d+)").find(it) }
    ?.groupValues?.get(1)
    ?: error("无法从 KsuAssets.kt 读取 MANAGER_VERSION_CODE")

// 本项目功能版本写在源码里（AppVersion.kt），CI 不会改
val appVersion = file("src/main/java/com/oww/jailbreak/AppVersion.kt")
    .readText()
    .let { Regex("APP_VERSION\\s*=\\s*\"([^\"]+)\"").find(it) }
    ?.groupValues?.get(1)
    ?: error("无法从 AppVersion.kt 读取 APP_VERSION")

// 自动构建版：CI 用最新 ko / Manager / ksud 打包，界面标注"非正式版"
val autoBuild = (project.findProperty("autoBuild") as String?)?.toBoolean() == true

// 固定签名：CI 用 secrets 提供 keystore，本地可用环境变量；都没有则回退 debug 签名
val ksuKeystorePath = System.getenv("KSU_KEYSTORE_PATH")?.takeIf { File(it).exists() }
val ksuKeystorePassword = System.getenv("KSU_KEYSTORE_PASSWORD") ?: ""
val ksuKeyAlias = System.getenv("KSU_KEY_ALIAS") ?: "oww"
val ksuKeyPassword = System.getenv("KSU_KEY_PASSWORD") ?: ksuKeystorePassword

android {
    namespace = "com.oww.jailbreak"
    compileSdk {
        version = release(37) { minorApiLevel = 0 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.oww.jailbreak"
        minSdk = 30
        targetSdk = 37
        versionCode = appVersion.replace(".", "").toInt() * 100_000 + ksuVersion.toInt()
        versionName = "$appVersion-$ksuVersion" + if (autoBuild) "-auto" else ""

        buildConfigField("boolean", "AUTO_BUILD", autoBuild.toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    signingConfigs {
        if (ksuKeystorePath != null) {
            create("ksu") {
                storeFile = File(ksuKeystorePath)
                storePassword = ksuKeystorePassword
                keyAlias = ksuKeyAlias
                keyPassword = ksuKeyPassword
            }
        }
    }

    // 有固定 keystore 时，debug 与 release 都用它，保证本地/CI 产物可以互相覆盖安装
    buildTypes {
        getByName("debug") {
            if (ksuKeystorePath != null) signingConfig = signingConfigs.getByName("ksu")
        }
        getByName("release") {
            if (ksuKeystorePath != null) signingConfig = signingConfigs.getByName("ksu")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
