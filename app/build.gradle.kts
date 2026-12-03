import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.qingji.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.qingji.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.1.1"
        vectorDrawables { useSupportLibrary = true }
        // 应用名走占位符，dev 变体可以改成「轻记 DEV」，避免两个图标分不清
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    val localKs = file("local.keystore")

    // 密码绝不进仓库：优先读 local.properties（已在 .gitignore），其次读环境变量。
    // 两者都没有时视为「没有可用签名」，release 回退 debug 签名而不是用空密码去开文件。
    val ksPassword: String? = run {
        val p = Properties()
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { p.load(it) }
        (p.getProperty("qingji.storePassword")
            ?: System.getenv("QINGJI_STORE_PASSWORD"))?.takeIf { it.isNotBlank() }
    }
    val hasSigning = localKs.exists() && ksPassword != null

    signingConfigs {
        val pass = ksPassword
        if (localKs.exists() && pass != null) {
            create("local") {
                storeFile = localKs
                storePassword = pass
                keyAlias = "qingji"
                keyPassword = pass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 没有可用签名时回退 debug，保证包能装；但换签名就无法覆盖升级，
            // 官方发布包必须用同一份 keystore 签。
            signingConfig = if (hasSigning) {
                signingConfigs.getByName("local")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            if (hasSigning) signingConfig = signingConfigs.getByName("local")
        }
        // 开发自测专用变体：独立包名，可与稳定版共存，账本数据互不影响。
        // 日常验证新功能一律装这个，别拿真实账本做实验。
        create("dev") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-DEV"
            manifestPlaceholders["appLabel"] = "轻记 DEV"
            signingConfig = if (hasSigning) {
                signingConfigs.getByName("local")
            } else {
                signingConfigs.getByName("debug")
            }
            matchingFallbacks += listOf("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        // lintVital 会额外拉一堆 maven 依赖，网络不稳时直接卡死打包；
        // 发版走 assembleRelease，静态检查单独用 ./gradlew lint 跑。
        checkReleaseBuilds = false
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-service:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")

    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
