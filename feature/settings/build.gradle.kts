plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lwq.baoku.feature.settings"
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
    implementation(project(":core:feature-api"))
    implementation(project(":core:data"))
    implementation(project(":core:sync"))

    // The reminder settings group reads the two system grants (POST_NOTIFICATIONS through
    // checkSelfPermission, the exact-alarm grant through AlarmManager) and calls rescheduleAll();
    // no screen arms or cancels an alarm directly, and scheduling policy stays in this module.
    // It also merges POST_NOTIFICATIONS / SCHEDULE_EXACT_ALARM into the app manifest.
    implementation(project(":core:reminder"))

    // rememberLauncherForActivityResult for the import/export file pickers and the
    // POST_NOTIFICATIONS request.
    implementation(libs.androidx.activity.compose)

    // LifecycleEventEffect: the reminder grants are changed in system settings, so the rows
    // re-read them on ON_RESUME instead of trusting a value captured at first composition.
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Plain JUnit: the route contract test only reads SettingsFeature's declared route sets,
    // no Compose or Android runtime involved.
    testImplementation(libs.junit)
}
