plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.luckyme258.zflyhub"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.luckyme258.zflyhub"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // 固定签名：CI 每次都是新 runner，不固定就会换 key → adb install -r 直接报
    // INSTALL_FAILED_UPDATE_INCOMPATIBLE。这把是 smallDou 同源的 debug 自签证书
    // （applicationId 不同，可以和 smallDou 共存）。
    signingConfigs {
        create("fixed") {
            storeFile = file("zflyhub-debug.p12")
            storePassword = "android"
            keyAlias = "doubaocat"
            keyPassword = "android"
            storeType = "pkcs12"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // 网络：桌面端的 WinHTTP 那套在这里换成 OkHttp，语义一致（见 data/GhClient）
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
