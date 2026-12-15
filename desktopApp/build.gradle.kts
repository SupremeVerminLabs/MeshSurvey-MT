import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.mp)
}

kotlin { jvmToolchain(17) }

// Bundled data shared with Android (offline place names for the History tab).
sourceSets { main { resources.srcDir(rootProject.file("data/resources")) } }

// Set by CI (tools/ci/version.sh); MSI versions must be numeric MAJOR.MINOR.BUILD.
val appVersion = (System.getenv("APP_VERSION") ?: "0.1.0").removePrefix("v")
// CI run number: what the in-app updater compares. 0 for local builds, which therefore never offer updates.
val appBuild = (System.getenv("APP_VERSION_CODE") ?: "0").toInt()
// Pre-alpha toolkit variant (branch experimental/toolkit-prealpha): own data folder, own installer identity, so it never
// touches or upgrades the stable MeshSurvey install or its database.
val toolkitPrealpha = (findProperty("meshsurvey.toolkitPrealpha") as String?) == "true"

dependencies {
    implementation(project(":ui"))
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
    implementation(libs.sqlite.jdbc)
    implementation(libs.jserialcomm)
}

compose.desktop {
    application {
        mainClass = "meshsurvey.desktop.MainKt"
        jvmArgs += listOf("-Dmeshsurvey.version=" + (if (toolkitPrealpha) "$appVersion-toolkit-prealpha" else appVersion), "-Dmeshsurvey.build=$appBuild")
        if (toolkitPrealpha) jvmArgs += listOf("-Dmeshsurvey.toolkit=true")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            // resources/windows/meshsurvey-ble.exe (Windows Bluetooth helper) is built by CI from native/windows-ble
            // before packaging. Without it the app still works; Bluetooth is then reported as unavailable.
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            packageName = if (toolkitPrealpha) "MeshSurveyToolkit" else "MeshSurvey"
            packageVersion = appVersion
            description = if (toolkitPrealpha) "MeshSurvey Toolkit PRE-ALPHA (experimental, not for field use)" else "Passive RF survey and A/B link testing for Meshtastic"
            vendor = "MeshSurvey contributors"
            // Bundle the whole Java runtime: end users install nothing else, and no module can be missing.
            includeAllModules = true
            windows {
                perUserInstall = true      // no administrator rights needed
                menu = true
                menuGroup = if (toolkitPrealpha) "MeshSurvey Toolkit PRE-ALPHA" else "MeshSurvey"
                iconFile.set(project.file(if (toolkitPrealpha) "icons/meshsurvey-field.ico" else "icons/meshsurvey.ico"))
                shortcut = true
                dirChooser = false
                // Fixed upgrade code: a newer MSI replaces the older install instead of installing side by side.
                // The pre-alpha has its own upgrade code, so its installer can never replace the stable app.
                upgradeUuid = if (toolkitPrealpha) "b3a1e7d4-2c58-4e0f-8f6a-91d2c4e5a7b3" else "6f1d1c2e-4b7a-4f5e-9a51-3c2b9d0e7a41"
            }
        }
    }
}
