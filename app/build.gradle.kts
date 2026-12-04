import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

/**
 * Release signing material, resolved without ever committing a password.
 *
 * Lookup order, first hit wins:
 *  1. environment variables (CI, or a shell that exports them),
 *  2. `keystore.properties` at the repo root (gitignored),
 *  3. `local.properties` (gitignored, and where the SDK path already lives).
 *
 * The keystore file itself lives under `keystore/` and is gitignored by extension. Keeping the
 * same key across builds is what lets an update install over the previous release; generating a
 * fresh one per machine would force every user to uninstall first.
 */
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
    val local = rootProject.file("local.properties")
    if (local.exists()) local.inputStream().use { load(it) }
}

fun signingValue(env: String, key: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("OPENTRACK_KEYSTORE", "opentrack.storeFile")
    ?: "keystore/opentrack-release.jks"
val releaseStorePassword = signingValue("OPENTRACK_KEYSTORE_PASSWORD", "opentrack.storePassword")
val releaseKeyAlias = signingValue("OPENTRACK_KEY_ALIAS", "opentrack.keyAlias") ?: "opentrack"
val releaseKeyPassword = signingValue("OPENTRACK_KEY_PASSWORD", "opentrack.keyPassword")
val releaseKeystoreFile = rootProject.file(releaseStoreFile)
val hasReleaseSigning = releaseKeystoreFile.exists() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.opentrack.health"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.opentrack.health"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    // Declared before buildTypes on purpose: Gradle evaluates the android block top-down, and a
    // `signingConfigs.getByName("release")` below would fail with "SigningConfig with name
    // 'release' not found" if the config were created later in the file.
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // Both schemes: v1 for anything below Android 7, v2/v3 for modern devices and
                // for Play's key-rotation checks.
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // R8 both shrinks and optimises. The debug APK is ~73 MB purely because
            // material-icons-extended ships every icon; with minification the same app lands in
            // the low tens of MB and starts faster, since R8 also removes the reflection paths
            // the libraries only use in debug.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                // A missing keystore must not break `assembleDebug` or a CI smoke build. The
                // release APK is then unsigned, which is a loud, obvious failure at install time
                // rather than a confusing one at build time.
                logger.warn(
                    "Release keystore not found at ${releaseKeystoreFile.path}; the release APK will be unsigned.",
                )
                null
            }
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
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}


dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.splashscreen)
    // Ships the baseline profile and installs it ahead-of-time, so the first cold start after an
    // update is already compiled instead of being interpreted for the first few frames.
    implementation(libs.androidx.profileinstaller)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.androidx.health.connect)
    implementation(libs.osmdroid)
    implementation(libs.play.services.location)

    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
}
