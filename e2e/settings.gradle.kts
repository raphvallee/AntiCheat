// The end-to-end test tools (docs/false-positive-testing.md, section 7): a separate build, so the plugin build never
// configures their plugins. Run from the repository root with ./gradlew -p e2e <task>.
pluginManagement {
    repositories {
        // Fabric Loom, for the Line's client agent.
        maven("https://maven.fabricmc.net/")
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://maven.fabricmc.net/")
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "e2e"

// The plugin itself: me.raph:AntiCheat resolves to the root project (its API to compile against, its shadow jar to
// run on the test servers).
includeBuild("..")

include("agent", "line", "proxy", "stage")
