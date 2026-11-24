plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lwq.baoku.feature.toolbox"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 26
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
    // Deliberately the only project dependency. The toolbox renders whatever tools it is
    // handed and never imports one, which is what keeps tools free to live in their own
    // modules without depending back on this one.
    implementation(project(":core:feature-api"))
}
