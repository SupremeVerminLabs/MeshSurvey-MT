import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
}

kotlin {
    jvmToolchain(17)
    androidTarget()
    jvm("desktop")
    // Kotlin/Native Apple targets require Xcode. Android and desktop still configure on Windows and Linux.
    if (System.getProperty("os.name") == "Mac OS X") {
        val iosTargets = mutableListOf(iosArm64(), iosSimulatorArm64())
        if (providers.gradleProperty("iosIntelTests").orNull == "true") iosTargets += iosX64()
        iosTargets.forEach { target: KotlinNativeTarget ->
            target.compilations.getByName("main").cinterops.create("sqlite") {
                defFile(project.file("src/nativeInterop/cinterop/sqlite.def"))
            }
            target.binaries.all { linkerOpts("-lsqlite3") }
        }
    }

    sourceSets {
        // JVM code shared by the Android and desktop targets (java.net/java.io), compiled into both.
        androidMain { kotlin.srcDir("src/jvmShared/kotlin") }
        val desktopMain by getting { kotlin.srcDir("src/jvmShared/kotlin") }
        commonMain.dependencies {
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        desktopMain.dependencies { implementation(libs.sqlite.jdbc) }
        val desktopTest by getting { dependencies { implementation(libs.sqlite.jdbc) } }
        val androidUnitTest by getting { dependencies { implementation(libs.sqlite.jdbc); implementation(libs.junit) } }
    }
}

android {
    namespace = "meshsurvey.core"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

providers.gradleProperty("iosSimulatorId").orNull?.let { simulatorId ->
    tasks.withType<KotlinNativeSimulatorTest>().configureEach { deviceId = simulatorId }
}
