package meshsurvey.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainTile

/** What the automatic terrain download is doing right now, for a small note on screen. */
object TerrainFetch {
    /** "Downloading terrain N38W121…" while a tile is being fetched, else null. */
    val status = MutableStateFlow<String?>(null)
    /** The last tile that could not be fetched and why, until a later download works. */
    val problem = MutableStateFlow<String?>(null)
    /** The user's switch (Settings → Map tiles), and off in offline mode. Read by the platforms' terrain stores. */
    @kotlin.concurrent.Volatile var enabled: Boolean = true
}

/**
 * Terrain on demand: when a tool (prediction, site finder, link plan, network simulator…) needs a tile that is not on this
 * device, it is downloaded from the public AWS terrain tiles there and then (any land on Earth, all of the USA included),
 * reduced to 90 m and kept. Ocean tiles are remembered and not asked again; a failed tile is not retried until the app
 * restarts, so a dead connection does not stall every tool. [enabled] is the user's "Download terrain automatically" switch.
 */
class AutoFetchTerrainStore(private val inner: TerrainStore, private val enabled: () -> Boolean = { true }) : TerrainStore by inner {
    private val lock = Mutex()
    private val failed = HashSet<String>()

    override suspend fun load(latS: Int, lonW: Int): TerrainTile? {
        inner.load(latS, lonW)?.let { return it }
        if (!enabled()) return null
        val name = Terrain.tileName(latS, lonW)
        return lock.withLock {
            inner.load(latS, lonW)?.let { return@withLock it }     // another tool fetched it while this one waited
            if (name in failed || name in inner.noData()) return@withLock null
            TerrainFetch.status.value = "Downloading terrain $name…"
            try {
                when (val r = inner.download(latS, lonW)) {
                    is TerrainStore.Result.Saved -> { TerrainFetch.problem.value = null; inner.load(latS, lonW) }
                    is TerrainStore.Result.NoData -> null
                    is TerrainStore.Result.Failed -> {
                        failed += name
                        TerrainFetch.problem.value = "Terrain $name could not be downloaded: ${r.reason}. Tools work without it, with less accuracy there."
                        null
                    }
                }
            } finally { TerrainFetch.status.value = null }
        }
    }
}

/** The platforms' terrain store, downloading missing tiles when a tool needs them (see [AutoFetchTerrainStore]). */
fun autoFetching(store: TerrainStore): TerrainStore = AutoFetchTerrainStore(store) { TerrainFetch.enabled }
