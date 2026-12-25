plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

// The marketing number lives in VERSION and is bumped by hand. The build number is the commit
// count, so it always advances and cannot be forgotten.
val appVersionName: String =
    rootProject.file("VERSION").takeIf { it.exists() }?.readText()?.trim() ?: "0.0"

val appVersionCode: Int = try {
    val process = ProcessBuilder("git", "rev-list", "--count", "HEAD")
        .directory(rootProject.projectDir)
        .redirectErrorStream(true)
        .start()
    process.inputStream.bufferedReader().readText().trim().toIntOrNull() ?: 1
} catch (e: Exception) {
    // A source drop with no git history still has to build.
    1
}

kotlin {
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
        androidMain.dependencies {
            implementation(project(":shared"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.compose.material.icons.core)
            implementation(libs.androidx.activity.compose)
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
    namespace = "com.shumer.revue.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.shumer.revue"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // Debug builds are signed with the standard debug key, so the APK can be side-loaded
    // without a release keystore. The app is not on Play.
    buildTypes {
        getByName("release") { isMinifyEnabled = false }
    }

    // An APK signed with another key cannot be installed over a copy that is already on a phone. So a build
    // made somewhere else, by the Release workflow, is given the keystore the builds on the owner's Mac use.
    val sharedKeystore = System.getenv("REVUE_KEYSTORE")?.takeIf { it.isNotEmpty() }
    if (sharedKeystore != null) {
        signingConfigs.getByName("debug") {
            storeFile = file(sharedKeystore)
            // The values every Android debug keystore has. They are public, not secrets.
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
