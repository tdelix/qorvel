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

rootProject.name = "qorvel"
include(":shared")
include(":core")
include(":player")
include(":resources")
include(":ui-app")
include(":app-tv")
include(":test-streams")
include(":server")
include(":spec-store")
include(":sync-client")
project(":spec-store").projectDir = file("spec/store")
include(":benchmark")
include(":desktop")
include(":app-mobile")
include(":migration-check")
