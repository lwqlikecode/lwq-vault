plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lwq.baoku.core.designsystem"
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

// api, not implementation: every feature module inherits the same Compose and
// Miuix surface from here, so the two never drift apart between modules.
dependencies {
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.material3)
    api(libs.miuix.ui)
    api(libs.miuix.icons)

    // implementation, not api: LwqGlass is the only thing allowed to touch backdrop
    // internals, and the public surface it exposes must stay free of miuix blur types.
    implementation(libs.miuix.blur)

    // Needed to style the system bars of the dialog window our picker creates.
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
