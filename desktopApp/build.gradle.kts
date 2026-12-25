plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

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
            // The looks that run while the window is on show follow its lifecycle.
            implementation(libs.lifecycle.runtime.compose)
            // The main thread of a desktop app is the Swing one, and this is what gives it to coroutines.
            implementation(libs.kotlinx.coroutines.swing)
            // The way to call the data protection of Windows from the JVM.
            implementation(libs.jna.platform)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.shumer.revue.desktop.MainKt"
        // The app reads its version from here, so `VERSION` stays the one place that states it.
        jvmArgs("-Drevue.version=${rootProject.file("VERSION").readText().trim()}")
    }
}
