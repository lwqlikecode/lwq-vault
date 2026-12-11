// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
//
// This is a standalone Gradle build, deliberately NOT included from the root
// settings.gradle.kts: it must be buildable and disposable without touching the
// real project's module graph. Repository order mirrors the root build (Aliyun
// mirrors first; dl.google.com does not complete a TLS handshake from this host).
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

rootProject.name = "lwq-clipboard-probe"

// Two separate applications on purpose: the collector and the fixture writer must
// be different UIDs, otherwise "cross-app clipboard read" proves nothing.
include(":collector")
include(":source")
