plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lwq.baoku.probe"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.lwq.baoku.probe"
        minSdk = 26
        targetSdk = 37
        versionCode = 7
        versionName = "0.7.0-probe"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.activity:activity-compose:1.13.0")

    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.4")
}
