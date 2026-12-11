plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.lwq.baoku.core.reminder"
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

dependencies {
    api(project(":core:data"))

    // The notification's tap target is the task detail deep link, which lives in
    // `:core:feature-api` next to the route contract. Resolving it here keeps the scheme and
    // host in one place instead of being spelled a second time in a notification builder.
    // `implementation`, not `api`: callers of this module never see a feature-api type.
    implementation(project(":core:feature-api"))

    // NotificationCompat / ContextCompat only; the module needs nothing else from the platform.
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
}
