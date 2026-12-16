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
        versionCode = 14
        versionName = "1.3.0"
        vectorDrawables { useSupportLibrary = true }
        // 应用名走占位符，dev 变体可以改成「轻记 DEV」，避免两个图标分不清
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    // 签名文件与密码都不进仓库。路径与密码都从 local.properties（已忽略）读取，
    // 也支持环境变量，方便 CI。
    //
    // 密钥默认可以放在仓库外：qingji.storeFile 支持绝对路径。放在仓库目录里曾经
    // 出过事故——git 切换分支时会把未跟踪的 local.keystore 一并删掉，所以推荐放外面。
    val signProps = Properties().apply {
        val f = rootProject.file("local.properties")
        // 必须用 Reader + UTF-8：load(InputStream) 按 ISO-8859-1 解码，
        // 密钥放在 OneDrive（路径含中文）时会变成乱码，file() 直接找不到文件。
        if (f.exists()) f.reader(Charsets.UTF_8).use { load(it) }
    }
    val ksFile: File = signProps.getProperty("qingji.storeFile")?.let { file(it) }
        ?: file("local.keystore")
    val ksPassword: String? = (signProps.getProperty("qingji.storePassword")
        ?: System.getenv("QINGJI_STORE_PASSWORD"))?.takeIf { it.isNotBlank() }
    val hasSigning = ksFile.exists() && ksPassword != null

    signingConfigs {
        val pass = ksPassword
        if (ksFile.exists() && pass != null) {
            create("local") {
                storeFile = ksFile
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
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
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
    testImplementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
