
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

plugins {
    // Downloads JDK 21 automatically if it isn't installed.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "LinkLoad"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}
