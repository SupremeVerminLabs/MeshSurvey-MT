package meshsurvey.ui.network

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where the kit's offscreen render writes its six geometry pictures (CI uploads them). */
internal fun kitProof(): String = File(System.getProperty("user.dir"), "build/network-proof").absolutePath

/**
 * Runs the design kit's own JVM tests (tools/network-kit/tests) against the production code. The copies in this folder are made
 * by tools/network-kit-port.py and differ from the kit only by function names and file paths; [copiesMatchTheKit] proves it.
 */
class NetworkKitTest {
    @Test fun parity() = kitParity()
    @Test fun bridge() = kitBridgeCheck()

    @Test fun offscreenRender() {
        kitRender()
        for (t in listOf("web", "galaxy", "terrain")) for (d in listOf("phone", "windows"))
            assertTrue(File(kitProof(), "$t-$d.png").length() > 10_000, "$t-$d.png written")
    }

    @Test fun copiesMatchTheKit() {
        val names = mapOf("Parity" to "kitParity", "BridgeCheck" to "kitBridgeCheck", "Render" to "kitRender")
        val here = File(kitDir().parentFile.parentFile, "ui/src/desktopTest/kotlin/meshsurvey/ui/network/kit")
        for ((f, fn) in names) {
            val kit = File(kitDir(), "tests/$f.kt").readText()
                .replace("fun main()", "fun $fn()")
                .replace("File(\"reference/", "File(kitDir(),\"reference/").replace("File(\"proof\")", "File(kitProof())")
                .replace("File(\"proof/", "File(kitProof(),\"")
            assertEquals(kit, File(here, "Kit$f.kt").readText(), "Kit$f.kt drifted from tools/network-kit/tests/$f.kt")
        }
    }
}
