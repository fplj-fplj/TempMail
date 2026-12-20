import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * Release signing is driven entirely by environment variables so that:
 *   - CI can sign with the keystore supplied through GitHub Actions secrets
 *   - a fresh clone with no environment variables still configures and builds,
 *     just without a signing config on the release variant
 * No credentials are ever hard-coded here.
 */
val keystoreFilePath: String = System.getenv("KEYSTORE_FILE") ?: "keystore/tempmail-release.keystore"
val keystorePassword: String = System.getenv("KEYSTORE_PASSWORD").orEmpty()
val keystoreAlias: String = System.getenv("KEY_ALIAS").orEmpty()
val keystoreKeyPassword: String = System.getenv("KEY_PASSWORD") ?: keystorePassword

val releaseKeystore = rootProject.file(keystoreFilePath)
val hasReleaseKeystore = releaseKeystore.exists() &&
    keystorePassword.isNotBlank() &&
    keystoreAlias.isNotBlank() &&
    keystoreKeyPassword.isNotBlank()

/** Optional pre-filled API base URL. Empty means "ask the user in Settings". */
val defaultApiBaseUrl: String = System.getenv("DEFAULT_API_BASE_URL") ?: ""

android {
    namespace = "com.tempmail.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tempmail.app"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toIntOrNull() ?: 1
        versionName = System.getenv("VERSION_NAME") ?: "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Exposed to code via BuildConfig.DEFAULT_API_BASE_URL.
        buildConfigField("String", "DEFAULT_API_BASE_URL", "\"$defaultApiBaseUrl\"")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = keystorePassword
                keyAlias = keystoreAlias
                keyPassword = keystoreKeyPassword
                // Modern, widely supported signature schemes.
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        // Pairs with Kotlin 1.9.24 per the official Compose/Kotlin compatibility map.
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            // Surface assertion messages, causes and stack traces in the build
            // output. The Gradle default hides expected/actual values, which made
            // a failing assertion in CI impossible to diagnose.
            it.testLogging {
                events("failed", "skipped")
                exceptionFormat =
                    org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showStackTraces = true
                showCauses = true
            }
        }
    }

    lint {
        // Never fail the release build over style/lint findings; we still get a report.
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    implementation("androidx.activity:activity-compose:1.9.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // The core icon set only ships a handful of glyphs; the icons this UI uses
    // (ContentCopy, Key, Login, Download, AdminPanelSettings, MarkEmailRead,
    // DoneAll) live in the extended set. R8 strips the unused ones, and the
    // `material-icons-core` artifact is a transitive dependency of it.
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

/** Convenience: print where the release APK landed after a build. */
tasks.matching { it.name == "assembleRelease" }.configureEach {
    doLast {
        val apk = layout.buildDirectory
            .file("outputs/apk/release/app-release.apk").get().asFile
        if (apk.exists()) {
            println("release APK: ${apk.absolutePath} (${apk.length() / 1024} KiB)")
        }
    }
}
