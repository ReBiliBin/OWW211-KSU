plugins {
    id("com.android.application")
}

// 版本号跟内置 KernelSU 走：v0.2.0-32763（前面是我们的版本，后面是 KSU 版本）
val ksuVersion = file("src/main/java/com/oww/jailbreak/ksu/KsuAssets.kt")
    .readText()
    .let { Regex("MANAGER_VERSION_CODE\\s*=\\s*(\\d+)").find(it) }
    ?.groupValues?.get(1)
    ?: error("无法从 KsuAssets.kt 读取 MANAGER_VERSION_CODE")

// 自动构建版：CI 用最新 ko / Manager / ksud 打包，界面标注"非正式版"
val autoBuild = (project.findProperty("autoBuild") as String?)?.toBoolean() == true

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
        versionCode = 20_000 + ksuVersion.toInt()
        versionName = "0.2.0-$ksuVersion" + if (autoBuild) "-auto" else ""

        buildConfigField("boolean", "AUTO_BUILD", autoBuild.toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
