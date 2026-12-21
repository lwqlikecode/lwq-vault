// Google's Maven is not reachable from this host: a request to dl.google.com fails
// during the TLS handshake, and when it does connect the read hangs instead of
// timing out. Aliyun mirrors are listed first for that reason; the official
// repositories stay as a fallback for anything the mirrors do not carry, and the
// HTTP timeouts in gradle.properties keep that fallback from stalling a build.
// Mirror completeness was verified by fetching androidx.room:room-runtime:2.8.5 and
// com.google.devtools.ksp from them before switching.
pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "lwq-vault"

include(":app")

include(":core:designsystem")
include(":core:database")
include(":core:data")
include(":core:sync")
include(":core:reminder")
include(":core:calendar")
include(":core:feature-api")

include(":feature:tasks")
include(":feature:calendar")
include(":feature:corpus")
include(":feature:toolbox")
include(":feature:settings")
include(":feature:vndb")
