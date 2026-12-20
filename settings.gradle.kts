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

rootProject.name = "upside"
include(":upside", ":upside-compose", ":upside-xml")
// a small app for trying Upside on an emulator against tools/fake_github.py; not published
include(":sample")
