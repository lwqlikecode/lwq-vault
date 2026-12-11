// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.lwq.baoku.clipboardprobe"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.lwq.baoku.clipboardprobe"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1-probe"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        debug {
            // Keep the probe debuggable so `adb shell run-as` can pull its private log.
            isMinifyEnabled = false
        }
    }
}

// No dependencies: framework ClipboardManager, framework Activity, framework views.
// Anything else would be noise for a question about platform clipboard delivery.
