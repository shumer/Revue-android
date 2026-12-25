plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

// The screens, shared by the Android app and the desktop app. Nothing here is written for one platform:
// what a platform does differently comes in from outside, through `Platform` and `PlatformUi`.
kotlin {
    jvm()

    androidTarget {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
            }
        }
    }

    sourceSets {
        all {
            languageSettings.optIn("kotlin.time.ExperimentalTime")
            // The id of a pending comment is a Uuid, experimental like Instant.
            languageSettings.optIn("kotlin.uuid.ExperimentalUuidApi")
            // Top bars, bottom sheets, pull to refresh and flow rows are still experimental in Material 3 1.3.
            languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3Api")
            languageSettings.optIn("androidx.compose.foundation.layout.ExperimentalLayoutApi")
        }
        commonMain.dependencies {
            // The screens show the models of `shared`, so whoever uses the screens sees them too.
            api(project(":shared"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.compose.material.icons.core)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.okhttp)
            implementation(libs.markdown.renderer.m3)
            implementation(libs.markdown.renderer.coil3)
        }
    }
}

// The fonts of code are Compose resources, so the desktop app gets them with the screens. The name of the
// generated class is fixed, so it stays the same wherever the resources live.
compose.resources {
    publicResClass = true
    packageOfResClass = "com.shumer.revue.ui.resources"
    generateResClass = always
}

android {
    namespace = "com.shumer.revue.ui"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.android.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
