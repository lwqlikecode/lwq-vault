plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.lwq.baoku.core.database"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
