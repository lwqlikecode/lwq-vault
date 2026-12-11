// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.lwq.baoku.clipboardsource"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.lwq.baoku.clipboardsource"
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
            isMinifyEnabled = false
        }
    }
}
