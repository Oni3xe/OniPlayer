pluginManagement {
    repositories {
        google()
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
rootProject.name = "OniPlayer"
include(":app")

// chromekit (git submodule at chromekit/): the shared HUD components, theme and fonts. Never edit it here.
include(":chromekit")
project(":chromekit").projectDir = file("chromekit/android")
