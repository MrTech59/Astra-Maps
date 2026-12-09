import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Release signing comes entirely from the environment, so CI and release
// machines inject their own keystore and the committed build file never
// carries credentials. With no environment set — every developer build, and
// the CI R8-check step — the release build stays unsigned exactly as before.
val releaseKeystorePath: String? = System.getenv("ASTRA_RELEASE_KEYSTORE")
val releaseStorePassword: String? = System.getenv("ASTRA_RELEASE_STORE_PASSWORD")
val releaseKeyAlias: String? = System.getenv("ASTRA_RELEASE_KEY_ALIAS")
val releaseKeyPassword: String? = System.getenv("ASTRA_RELEASE_KEY_PASSWORD")
val releaseSigningConfigured: Boolean =
    releaseKeystorePath != null &&
        releaseStorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.astramaps.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.astramaps.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Tile User-Agent — retained from the approved plan.
        // OSMF tile policy requires an identifying User-Agent for any tile request.
        buildConfigField(
            "String",
            "TILE_USER_AGENT",
            "\"AstraMaps/1.0 (+https://github.com/MrTech59/Astra-Maps/issues)\"",
        )
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = rootProject.file(releaseKeystorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Ship only the ABIs we actually support. The debug build keeps
            // all four so that the x86_64 emulator and the arm64 phone are
            // both covered without extra configuration.
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        disable += setOf(
            // Newer androidx releases would pull compileSdk 36. The pinned
            // toolchain targets SDK 35 by design; see docs/PHASES.md.
            "GradleDependency",
            "AndroidGradlePluginVersion",
            // targetSdk 35 is a deliberate, documented choice. Play's target
            // API requirement is tracked as a Phase 8 item.
            "OldTargetApi",
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

ksp {
    // Room schema export — required to detect schema changes in CI.
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(project(":third_party:brouter"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.maplibre.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.espresso.core)

    // Compose UI tests (Phase 8: the attribution screen and the no-pack start
    // state are compose UI; only a compose test rule can assert on them).
    // Version-managed by the same BOM as the implementation deps.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
