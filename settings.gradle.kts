pluginManagement {
    repositories {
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
include(":feature:settings")
