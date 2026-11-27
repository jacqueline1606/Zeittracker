plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "de.zeiterfassung"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.zeiterfassung"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "1.8"
        // Nur ARM (alle üblichen Handys) – hält die APK mit der Texterkennung klein
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Texterkennung für den Foto-Import – läuft komplett auf dem Gerät, ohne Internet
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // FileProvider für das Kamerafoto
    implementation("androidx.core:core:1.13.1")
}
