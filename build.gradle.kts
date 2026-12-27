import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
}

group = "app.linkload"

// Release builds pass -PappVersion=1.2.3 (the GitHub workflow takes it from the tag). MSI needs MAJOR.MINOR.BUILD.
val appVersion: String = (findProperty("appVersion") as String?)?.removePrefix("v") ?: "1.2.0"
version = appVersion

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.swing)
    implementation(libs.serialization.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.ktor3)
    implementation(libs.filekit.dialogs.compose)
    implementation(libs.logback.classic)
    implementation(libs.jna)

    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

// The running app reads its own version (for the updater) from this generated resource.
val generateVersionResource by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    val v = appVersion
    inputs.property("version", v)
    outputs.dir(out)
    doLast {
        val f = out.get().file("linkload-version.txt").asFile
        f.parentFile.mkdirs()
        f.writeText(v)
    }
}
sourceSets.main {
    resources.srcDir(generateVersionResource)
}

// Ship the license list inside the app (Settings → About → Third-party licenses).
tasks.processResources {
    from("THIRD_PARTY_NOTICES.md")
}

compose.desktop {
    application {
        mainClass = "app.linkload.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8")

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb, TargetFormat.AppImage)
            packageName = "LinkLoad"
            packageVersion = appVersion
            description = "Download videos, audio and images from YouTube, X and Twitch"
            vendor = "LinkLoad"
            copyright = "© 2026 LinkLoad"
            // java.net.http (tool downloads), jdk.unsupported (Skiko), java.naming (logback)
            modules("java.net.http", "jdk.unsupported", "java.naming", "java.management")

            windows {
                iconFile.set(project.file("packaging/icon.ico"))
                menuGroup = "LinkLoad"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "6f1f6d2e-1c55-4f7a-9f63-3b3f1a8e5c21"
            }
            macOS {
                iconFile.set(project.file("packaging/icon.icns"))
                bundleID = "app.linkload"
            }
            linux {
                iconFile.set(project.file("packaging/icon.png"))
                packageName = "linkload"
            }
        }

        buildTypes.release.proguard {
            isEnabled.set(false)
        }
    }
}
