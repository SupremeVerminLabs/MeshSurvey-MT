plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.mp)
}

// Version comes from the git tag in CI (e.g. v0.1.3 -> 0.1.3, versionCode = run number); defaults for local builds.
val appVersion = (System.getenv("APP_VERSION") ?: "0.1.0").removePrefix("v")
val appVersionCode = (System.getenv("APP_VERSION_CODE") ?: "1").toInt()

// Pre-alpha toolkit variant (branch experimental/toolkit-prealpha): its own application id and label so it installs next to
// the stable app, never the private release key, never a tagged release.
val toolkitPrealpha = (findProperty("meshsurvey.toolkitPrealpha") as String?) == "true"
// Design test build (CI job "preview" on astra-* branches): its own application id and name so it installs next to the stable
// app with its own data, signed with the public test key only, never released through the update channels.
val designPreview = (findProperty("meshsurvey.designPreview") as String?) == "true"

// The private release key is used only when the keystore file and all three secrets are present.
val hasReleaseKey = !toolkitPrealpha && !designPreview && !System.getenv("ANDROID_KEYSTORE_FILE").isNullOrBlank() &&
    File(System.getenv("ANDROID_KEYSTORE_FILE")).isFile &&
    !System.getenv("ANDROID_KEYSTORE_PASSWORD").isNullOrEmpty() &&
    !System.getenv("ANDROID_KEY_ALIAS").isNullOrEmpty() &&
    !System.getenv("ANDROID_KEY_PASSWORD").isNullOrEmpty()

android {
    namespace = "meshsurvey.android"
    compileSdk = 35
    defaultConfig {
        applicationId = if (toolkitPrealpha) "meshsurvey.lite.toolkit" else if (designPreview) "meshsurvey.lite.redesign" else "meshsurvey.lite"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = if (toolkitPrealpha) "$appVersion-toolkit-prealpha" else if (designPreview) "$appVersion-redesign-test" else appVersion
        buildConfigField("boolean", "TOOLKIT_PREALPHA", toolkitPrealpha.toString())
        // Field Edition launcher icon for the toolkit install only; the stable app keeps its own icon.
        manifestPlaceholders["meshSurveyAppIcon"] = if (toolkitPrealpha) "@mipmap/ic_meshsurvey_field" else "@mipmap/ic_launcher"
        resValue("string", "app_name", if (toolkitPrealpha) "MeshSurvey Toolkit PRE-ALPHA" else if (designPreview) "MeshSurvey Redesign test" else "MeshSurvey Lite")
    }
    signingConfigs {
        // PUBLIC test key committed to the repository. Debug builds always use it, so debug APKs install over
        // each other. Anyone can sign an APK with it, so release builds only use it when no private key is given.
        create("ciTest") {
            storeFile = file("ci-test.keystore")
            storePassword = "meshsurvey-test"
            keyAlias = "meshsurvey-test"
            keyPassword = "meshsurvey-test"
        }
        // PRIVATE release key, supplied only through the environment (GitHub Actions secrets in CI). Nothing about
        // it is stored in the repository.
        if (hasReleaseKey) {
            create("release") {
                storeFile = File(System.getenv("ANDROID_KEYSTORE_FILE"))
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("ciTest") }
        release {
            isMinifyEnabled = false
            // Tagged releases set REQUIRE_RELEASE_KEY=true: a missing key fails the build instead of quietly
            // shipping an APK signed with the public test key.
            if (toolkitPrealpha && System.getenv("REQUIRE_RELEASE_KEY") == "true") {
                throw GradleException("The pre-alpha toolkit build must never be released (REQUIRE_RELEASE_KEY is set)")
            }
            if (!hasReleaseKey && System.getenv("REQUIRE_RELEASE_KEY") == "true") {
                throw GradleException("REQUIRE_RELEASE_KEY is set but the private release key is not available")
            }
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "ciTest")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // Bundled data shared with desktop (offline place names for the History tab).
    sourceSets["main"].assets.srcDir(rootProject.file("data/resources"))
}

dependencies {
    implementation(project(":ui"))
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    implementation(libs.usb.serial)
    // Node builder AR placement (optional at runtime: phones without Google Play Services for AR get the 3D view).
    implementation(libs.arcore)
    implementation(compose.material3)
}
