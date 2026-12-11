plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lwq.baoku.feature.calendar"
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
    implementation(project(":core:calendar"))

    // CalendarViewModel + collectAsStateWithLifecycle, same as the task list.
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    // rememberLauncherForActivityResult, for the CALENDAR permission request.
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.junit)
}
