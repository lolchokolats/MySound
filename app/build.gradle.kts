import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Версия NewPipeExtractor. dev-SNAPSHOT = свежая сборка с ветки dev.
// Если сломается — замени на тег из GitHub Releases, например "v0.24.8".
val extractorVersion = "v0.27.1"

android {
    namespace = "com.vlad.mysound"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.vlad.mysound"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "0.2"
    }

    // Постоянный ключ подписи: локально из keystore.properties (не в git), в CI — из секретов.
    val ks = Properties().apply {
        rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    val ksFile = (ks.getProperty("storeFile") ?: System.getenv("MYSOUND_KEYSTORE"))?.let { file(it) }
    val ksPass = ks.getProperty("password") ?: System.getenv("MYSOUND_KEYSTORE_PASSWORD")
    val hasKey = ksFile?.exists() == true && !ksPass.isNullOrEmpty()
    signingConfigs {
        if (hasKey) create("release") {
            storeFile = ksFile
            storePassword = ksPass
            keyAlias = ks.getProperty("alias") ?: System.getenv("MYSOUND_KEY_ALIAS") ?: "mysound"
            keyPassword = ksPass
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation("com.github.TeamNewPipe:NewPipeExtractor:$extractorVersion")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
}
