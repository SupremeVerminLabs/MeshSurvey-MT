plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.mp)
}

kotlin {
    jvmToolchain(17)
    androidTarget()
    jvm("desktop")

    sourceSets {
        // JVM code shared by the Android and desktop targets (java.net/java.io), compiled into both.
        androidMain {
            kotlin.srcDir("src/jvmShared/kotlin")
            // BackHandler for the Android phone navigation (already used by the Android app module)
            dependencies {
                implementation(libs.activity.compose); implementation(libs.jcodec); implementation(libs.zxing.core)
                // live camera for the Sun arc and site views (AR); used only while those views are open
                implementation(libs.camerax.camera2); implementation(libs.camerax.lifecycle); implementation(libs.camerax.view)
            }
        }
        val desktopMain by getting {
            kotlin.srcDir("src/jvmShared/kotlin"); resources.srcDir("src/jvmShared/resources")
            // MP4 clips of the Network view (pure-Java H.264, also on Android above); QR codes for passport tags (zxing)
            dependencies { implementation(libs.jcodec); implementation(libs.zxing.core) }
        }
        // tests of the JVM code (terrain store, HTTP), run on the desktop JVM in CI
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
                // Drives the real Network view with mouse, keys and text and captures it offscreen (NetworkUiTest)
                @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
                implementation(compose.uiTest)
                implementation(compose.desktop.currentOs)
                // reads saved MP4 clips back frame by frame (NetworkClipTest)
                implementation(libs.jcodec.javase)
            }
        }
        commonMain.dependencies {
            api(project(":core"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.coroutines.core)
        }
    }
}

android {
    namespace = "meshsurvey.ui"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    // bundled pictures (device boards), read as Java resources by bundledBytes() in jvmShared
    sourceSets["main"].resources.srcDirs("src/jvmShared/resources")
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

// Show assertion details and the Network view tests' notes in the CI log, where the report files can't be downloaded.
tasks.withType<Test>().configureEach {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }
}
tasks.withType<Test>().configureEach { maxHeapSize = "2g" }
