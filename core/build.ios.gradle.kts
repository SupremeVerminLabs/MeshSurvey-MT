import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    val iosTargets = mutableListOf(iosArm64(), iosSimulatorArm64())
    if (providers.gradleProperty("iosIntelTests").orNull == "true") iosTargets += iosX64()
    iosTargets.forEach { target ->
        target.compilations.getByName("main").cinterops.create("sqlite") {
            defFile(project.file("src/nativeInterop/cinterop/sqlite.def"))
        }
        target.binaries.all { linkerOpts("-lsqlite3") }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

providers.gradleProperty("iosSimulatorId").orNull?.let { simulatorId ->
    tasks.withType<KotlinNativeSimulatorTest>().configureEach { deviceId = simulatorId }
}
