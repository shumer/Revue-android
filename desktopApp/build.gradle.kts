plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

val appVersion: String = rootProject.file("VERSION").readText().trim()

// The desktop app for Windows: a window, the token vault on the data protection of Windows and the app's
// private files. The screens come from `ui`, and everything that can be wrong lives in `shared`.
kotlin {
    jvm()

    sourceSets {
        all {
            languageSettings.optIn("kotlin.time.ExperimentalTime")
        }
        jvmMain.dependencies {
            implementation(project(":ui"))
            // Named, not `currentOs`: the app is for Windows, and Compose 1.7 has no build for Windows on ARM,
            // where the x64 one runs under emulation. So it needs an x64 JDK to run, on any Windows.
            implementation(compose.desktop.windows_x64)
            implementation(compose.material3)
            implementation(libs.compose.material.icons.core)
            // The main thread of a desktop app is the Swing one, and this is what gives it to coroutines.
            implementation(libs.kotlinx.coroutines.swing)
            // The way to call the data protection of Windows from the JVM.
            implementation(libs.jna.platform)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.shumer.revue.desktop.MainKt"
        // The app reads its version from here, so `VERSION` stays the one place that states it.
        jvmArgs("-Drevue.version=$appVersion")

        // The installer: `./gradlew :desktopApp:packageMsi` writes build/compose/binaries/main/msi/Revue-<VERSION>.msi.
        // It carries its own Java, the one of the JDK that built it, so that JDK has to be an x64 one.
        nativeDistributions {
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
            packageName = "Revue"
            packageVersion = appVersion
            description = "A GitHub client for reviewing pull requests"
            vendor = "Revue"
            // What the code reaches without naming it, as `suggestRuntimeModules` found.
            modules("java.instrument", "java.management", "jdk.unsupported")
            windows {
                // Installed for the person, not the machine, so no administrator is asked for.
                perUserInstall = true
                // A folder of its own in the local data of the person. Not `Revue`, the default: that folder
                // holds the accounts and the tokens of the app. One name only, the packager joins a path.
                installationPath = "RevueApp"
                // What the shortcut, the list of programs and the installed app show.
                iconFile.set(project.file("icon.ico"))
                menu = true
                menuGroup = "Revue"
                shortcut = true
                // Stays the same for ever: it is how Windows knows that a newer installer replaces an older one.
                upgradeUuid = "9ce53cd6-f747-4eae-87e3-71613cd25459"
            }
        }
    }
}
