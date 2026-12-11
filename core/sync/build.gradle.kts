plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.lwq.baoku.core.sync"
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
    api(project(":core:data"))

    // Plain JUnit drives the transport against a local com.sun.net.httpserver.HttpServer, and
    // the pure merge is asserted with no Android runtime at all. Robolectric is needed for the
    // snapshot and engine tests only: the wire format is parsed with org.json, which the
    // platform jar stubs out in a JVM test.
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
