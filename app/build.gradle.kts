// 纯 Android 单模块：不应用 kotlin("multiplatform")，不建 commonMain
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// 版本号完全由 CI 注入，源码不硬编码
val ciVersionCode = (System.getenv("APP_VERSION_CODE") ?: "1").toInt()
val ciVersionName = System.getenv("APP_VERSION_NAME") ?: "0.0.0-local"

// 签名库路径由 CI 步骤写入环境变量；本地无密钥时用 AGP 默认签名
val ksPath = System.getenv("SIGNING_KEYSTORE") ?: ""
val hasReleaseKey = ksPath.isNotEmpty() && file(ksPath).exists()

android {
    namespace = "io.github.svparser"
    // AGP 9 的 compileSdk DSL（与 miuix example/android 同写法）。
    // 37 是硬要求：miuix 0.9.4 的 AAR metadata 与官方 BuildConfig.COMPILE_SDK 均为 37。
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }

    defaultConfig {
        applicationId = "io.github.svparser"
        minSdk = 24          // miuix 0.9.4 基线；不引入需要 33 的 miuix-blur
        targetSdk = 37
        versionCode = ciVersionCode
        versionName = ciVersionName
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("ci") {
                storeFile = file(ksPath)
                storeType = "JKS"
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("ci")
        }
    }
}

dependencies {
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
}
