plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.lwq.baoku.core.data"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            // Robolectric reads the merged manifest/resources, so the debug unit-test
            // variant has to carry them.
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    api(project(":core:database"))

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
