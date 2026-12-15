package meshsurvey.ui

import kotlinx.coroutines.runBlocking
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainTile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A tool asking for a missing terrain tile gets it from the internet on the spot, once; ocean and failures are not retried. */
class AutoFetchTerrainStoreTest {
    private class Fake(val answer: (Int, Int) -> String) : TerrainStore {
        val kept = HashMap<String, TerrainTile>(); val ocean = HashSet<String>(); var downloads = 0
        override suspend fun list() = kept.values.map { TerrainStore.Entry(Terrain.tileName(it.latS, it.lonW), it.latS, it.lonW, 1) }
        override suspend fun load(latS: Int, lonW: Int) = kept[Terrain.tileName(latS, lonW)]
        override suspend fun delete(name: String) = kept.remove(name) != null
        override suspend fun import(fileName: String, bytes: ByteArray) = emptyList<TerrainStore.Result>()
        override suspend fun noData() = ocean.toSet()
        override suspend fun download(latS: Int, lonW: Int): TerrainStore.Result {
            downloads++
            val n = Terrain.tileName(latS, lonW)
            return when (answer(latS, lonW)) {
                "land" -> { kept[n] = TerrainTile(latS, lonW, 3, ShortArray(9) { 100 }); TerrainStore.Result.Saved(n) }
                "ocean" -> { ocean += n; TerrainStore.Result.NoData(n) }
                else -> TerrainStore.Result.Failed(n, "no network connection")
            }
        }
    }

    @Test fun aMissingTileIsDownloadedWhenAToolNeedsIt(): Unit = runBlocking {
        val fake = Fake { _, _ -> "land" }
        val auto = AutoFetchTerrainStore(fake)
        assertNotNull(auto.load(38, -121))
        assertNotNull(auto.load(38, -121))
        assertEquals(1, fake.downloads)                         // the second time it is on the device
        assertNull(TerrainFetch.status.value)                   // the "downloading" note is gone afterwards
    }

    @Test fun oceanFailuresAndTheOffSwitchCostNoFurtherDownloads(): Unit = runBlocking {
        val fake = Fake { lat, _ -> if (lat == 0) "ocean" else "fail" }
        var on = true
        val auto = AutoFetchTerrainStore(fake) { on }
        assertNull(auto.load(0, -140)); assertNull(auto.load(0, -140))       // ocean: asked once, then remembered
        assertNull(auto.load(40, -100)); assertNull(auto.load(40, -100))     // a failure is not retried in this run
        assertEquals(2, fake.downloads)
        assertTrue(TerrainFetch.problem.value!!.contains("N40W100"))
        on = false
        assertNull(auto.load(41, -100)); assertEquals(2, fake.downloads)      // switched off: nothing is fetched
    }
}
