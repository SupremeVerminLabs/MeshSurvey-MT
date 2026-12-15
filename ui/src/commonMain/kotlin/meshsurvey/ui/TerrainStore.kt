package meshsurvey.ui

import meshsurvey.core.predict.TerrainTile

/**
 * Terrain tiles kept on this device for on-device coverage predictions: 3 arc-second (≈90 m) SRTM tiles, about 1–1.5 MB each.
 * A tile a tool needs is downloaded then (see AutoFetchTerrainStore; Settings switch, never in offline mode); area
 * downloads for use without signal still ask first. Nothing is fetched in the background on its own.
 */
interface TerrainStore {
    class Entry(val name: String, val latS: Int, val lonW: Int, val bytes: Long)

    sealed class Result {
        class Saved(val name: String) : Result()
        /** The server has no tile there (open ocean or outside SRTM). Remembered so it is not asked again. */
        class NoData(val name: String) : Result()
        class Failed(val name: String, val reason: String) : Result()
    }

    suspend fun list(): List<Entry>
    suspend fun load(latS: Int, lonW: Int): TerrainTile?
    suspend fun delete(name: String): Boolean
    /** Downloads one tile from the public AWS terrain tiles (≈11 MB for a land tile), reduces it to 90 m and keeps it. */
    suspend fun download(latS: Int, lonW: Int): Result
    /** A tile the user picked: .tif (USGS EarthExplorer GeoTIFF), .hgt, .hgt.gz or a .zip holding those. */
    suspend fun import(fileName: String, bytes: ByteArray): List<Result>
    /** Tiles the server reported as having no data (ocean). */
    suspend fun noData(): Set<String>
}

/** A file picked by the user; [read] loads it only when needed, so several large files are not all held in memory at once. */
class PickedFile(val name: String, val read: () -> ByteArray)

/** Named areas for one-tap terrain downloads. Tile lists are (south, west) corners. */
object TerrainAreas {
    class Area(val name: String, val tiles: List<Pair<Int, Int>>) {
        /** Rough download size: about 11 MB per land tile from the AWS terrain tiles. */
        val downloadMbEstimate get() = tiles.size * 11
        /** Rough stored size: about 1.5 MB per tile at 90 m. */
        val storedMbEstimate get() = (tiles.size * 3 + 1) / 2
    }

    val BAY_AREA = Area("San Francisco Bay Area", listOf(37 to -123, 37 to -122, 38 to -123, 38 to -122))

    /** California from an approximate outline, coast and islands included; all-ocean tiles come back as "no data" and cost nothing. */
    val CALIFORNIA = Area("California", buildList {
        fun row(lat: Int, vararg west: Int) = west.forEach { add(lat to it) }
        row(32, -118, -117, -116, -115)
        row(33, -120, -119, -118, -117, -116, -115)
        row(34, -121, -120, -119, -118, -117, -116, -115)
        row(35, -122, -121, -120, -119, -118, -117, -116, -115)
        row(36, -123, -122, -121, -120, -119, -118, -117, -116)
        row(37, -123, -122, -121, -120, -119, -118)
        row(38, -124, -123, -122, -121, -120, -119)
        row(39, -125, -124, -123, -122, -121)
        row(40, -125, -124, -123, -122, -121)
        row(41, -125, -124, -123, -122, -121)
    })

    val ALL = listOf(BAY_AREA, CALIFORNIA)
}
