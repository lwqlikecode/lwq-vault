plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lwq.baoku.feature.tasks"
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
    // Reminder scheduling + recurrence evaluation. Screens talk to `TaskReminders` only;
    // they never see an AlarmManager, a PendingIntent or a request code.
    implementation(project(":core:reminder"))

    // ViewModel + collectAsStateWithLifecycle for the task list state.
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // The drag maths in TaskListDrag.kt is plain Kotlin, so it is tested on the JVM
    // without Robolectric: no Compose, no Room, no device.
    testImplementation(libs.junit)
}
