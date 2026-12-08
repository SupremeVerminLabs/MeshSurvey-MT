package meshsurvey.core

import meshsurvey.core.update.UpdateChannel
import meshsurvey.core.update.Updates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** In-app updates: the update.json published with each alpha and beta build, and which build the app offers. */
class UpdatesTest {
    private val sha = "0123456789abcdef".repeat(4)

    private fun json(channel: String = "alpha", tag: String = "alpha", build: Int = 170, version: String = "0.1.170",
                     apk: String = "MeshSurvey-Lite-$version-dev-untested.apk", msi: String = "MeshSurvey-Lite-$version-dev-untested.msi",
                     hash: String = sha) = """
        {"schema":1,"channel":"$channel","tag":"$tag","version":"$version","build":$build,"commit":"abc1234",
         "files":[{"platform":"android","name":"$apk","sha256":"$hash","size":1234},
                  {"platform":"windows","name":"$msi","sha256":"$hash","size":5678}]}
    """.trimIndent()

    private fun alpha(build: Int) = Updates.parse(json(build = build, version = "0.1.$build"))
    private fun beta(build: Int, version: String = "0.2.0") =
        Updates.parse(json(channel = "beta", tag = "v$version", build = build, version = version))

    @Test fun parsesPublishedManifest() {
        val m = Updates.parse(json())
        assertEquals(UpdateChannel.ALPHA, m.channel)
        assertEquals(170, m.build)
        assertEquals("0.1.170", m.version)
        assertEquals("MeshSurvey-Lite-0.1.170-dev-untested.apk", m.file("android")?.name)
        assertEquals(5678L, m.file("windows")?.size)
        assertEquals("https://github.com/SupremeVerminLabs/MeshSurvey-MT/releases/download/alpha/MeshSurvey-Lite-0.1.170-dev-untested.apk",
            Updates.fileUrl(m, m.file("android")!!))
    }

    @Test fun upperCaseHashIsNormalised() {
        assertEquals(sha, Updates.parse(json(hash = sha.uppercase())).file("android")?.sha256)
    }

    @Test fun rejectsFileNamesThatAreNotPlainNames() {
        for (bad in listOf("../evil.apk", "dir/x.apk", "dir\\x.apk", ".hidden.apk", "x.apk?y=1", "")) {
            assertFailsWith<IllegalArgumentException> { Updates.parse(json(apk = bad)) }
        }
    }

    @Test fun rejectsWrongFileTypeForPlatform() {
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(apk = "x.exe")) }
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(msi = "x.apk")) }
    }

    @Test fun rejectsBadHashes() {
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(hash = "abc")) }
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(hash = "z".repeat(64))) }
    }

    @Test fun rejectsTagThatDoesNotMatchChannel() {
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(channel = "alpha", tag = "v0.2.0")) }
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(channel = "beta", tag = "alpha")) }
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(channel = "nightly")) }
    }

    @Test fun rejectsNonsense() {
        assertFailsWith<IllegalArgumentException> { Updates.parse("not json") }
        assertFailsWith<IllegalArgumentException> { Updates.parse(json(build = 0)) }
        assertFailsWith<IllegalArgumentException> { Updates.parse(json().replace("\"schema\":1", "\"schema\":2")) }
    }

    @Test fun betaChannelIgnoresAlphaBuilds() {
        val offer = Updates.choose(150, "android", UpdateChannel.BETA, beta = beta(160), alpha = alpha(170))
        assertEquals(160, offer?.manifest?.build)
        assertNull(Updates.choose(150, "android", UpdateChannel.BETA, beta = null, alpha = alpha(170)))
    }

    @Test fun alphaChannelOffersTheNewestOfBoth() {
        assertEquals(170, Updates.choose(150, "android", UpdateChannel.ALPHA, beta(160), alpha(170))?.manifest?.build)
        assertEquals(UpdateChannel.BETA, Updates.choose(150, "windows", UpdateChannel.ALPHA, beta(180), alpha(170))?.manifest?.channel)
        assertEquals(170, Updates.choose(150, "windows", UpdateChannel.ALPHA, null, alpha(170))?.manifest?.build)
    }

    @Test fun neverOffersTheSameOrAnOlderBuild() {
        assertNull(Updates.choose(170, "android", UpdateChannel.ALPHA, beta(160), alpha(170)))
        assertNull(Updates.choose(200, "android", UpdateChannel.ALPHA, beta(160), alpha(170)))
    }

    @Test fun manifestInTheWrongSlotIsIgnored() {
        // The beta URL must hold a beta manifest and the alpha URL an alpha one.
        assertNull(Updates.choose(100, "android", UpdateChannel.ALPHA, beta = alpha(170), alpha = null))
        assertNull(Updates.choose(100, "android", UpdateChannel.ALPHA, beta = null, alpha = beta(160)))
    }

    @Test fun noOfferWithoutAFileForThisPlatform() {
        val androidOnly = Updates.parse(json().replace(Regex(""",\s*\{"platform":"windows"[^}]*}"""), ""))
        assertEquals(null, androidOnly.file("windows"))
        assertNull(Updates.choose(100, "windows", UpdateChannel.ALPHA, null, androidOnly))
        assertTrue(Updates.choose(100, "android", UpdateChannel.ALPHA, null, androidOnly) != null)
    }

    @Test fun fixedManifestUrls() {
        assertEquals("https://github.com/SupremeVerminLabs/MeshSurvey-MT/releases/download/alpha/update.json",
            Updates.manifestUrl(UpdateChannel.ALPHA))
        assertEquals("https://github.com/SupremeVerminLabs/MeshSurvey-MT/releases/latest/download/update.json",
            Updates.manifestUrl(UpdateChannel.BETA))
    }

    @Test fun channelSettingRoundTrips() {
        assertEquals(UpdateChannel.BETA, UpdateChannel.fromSetting(null))
        assertEquals(UpdateChannel.BETA, UpdateChannel.fromSetting("garbage"))
        assertEquals(UpdateChannel.ALPHA, UpdateChannel.fromSetting(UpdateChannel.ALPHA.name))
    }

}
