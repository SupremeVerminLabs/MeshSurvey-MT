package meshsurvey.core.predict

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Inputs for one predicted coverage map. Defaults follow the Meshtastic Site Planner's where they apply
 * (Continental Temperate climate, vertical polarisation, ground 15 / 0.005 S/m, 301 N-units, 50 % situations, 90 % time).
 */
data class PredictParams(
    val lat: Double,
    val lon: Double,
    /** Transmitter antenna height above ground, m. */
    val txHeightM: Double = 2.0,
    /** Receiver (where you walk or drive) antenna height above ground, m. */
    val rxHeightM: Double = 1.0,
    val txPowerDbm: Double = 22.0,
    val txGainDbi: Double = 2.15,
    val rxGainDbi: Double = 2.15,
    /** Cable and connector loss, both ends together, dB. */
    val cableLossDb: Double = 0.0,
    val freqMhz: Double = 915.0,
    val radiusM: Double = 30_000.0,
    /** NTIA radio climate 1..7 (5 = Continental Temperate, 6 = Maritime Temperate over land). */
    val climate: Int = 5,
    val polarization: Int = Itm.POL_VERTICAL,
    val epsilon: Double = 15.0,
    val sigma: Double = 0.005,
    val n0: Double = 301.0,
    /** Average height of trees and buildings, added to the terrain between the ends (not over water), m. */
    val clutterM: Double = 0.0,
    val situationPct: Double = 50.0,
    val timePct: Double = 90.0,
    /** Lowest band drawn (about the receiver sensitivity), dBm. */
    val floorDbm: Double = -130.0,
    /** Spacing between bands, dB. */
    val stepDb: Double = 5.0,
) {
    /** Problems that make the run impossible or meaningless, in words; empty when the inputs are usable. */
    fun problems(): List<String> {
        val p = ArrayList<String>()
        // written as "not inside the range" so that NaN (which fails every comparison) is refused too
        if (!(lat in -60.0..60.0)) p += "Terrain data (SRTM) covers latitudes 60° S to 60° N only."
        if (!(lon in -180.0..180.0)) p += "Longitude must be between -180 and 180."
        if (!(txHeightM in 0.5..3000.0)) p += "Transmitter height must be 0.5 to 3000 m above ground."
        if (!(rxHeightM in 0.5..3000.0)) p += "Receiver height must be 0.5 to 3000 m above ground."
        if (!(freqMhz in 20.0..20_000.0)) p += "Frequency must be 20 to 20,000 MHz."
        if (!(radiusM in 1_000.0..MAX_RADIUS_M)) p += "Radius must be 1 to ${(MAX_RADIUS_M / 1000).toInt()} km."
        if (climate !in 1..7) p += "Unknown radio climate."
        if (!(situationPct > 0 && situationPct < 100 && timePct > 0 && timePct < 100)) p += "Percentages must be between 0 and 100."
        if (!(clutterM in 0.0..200.0)) p += "Clutter height must be 0 to 200 m."
        if (!(stepDb in 1.0..50.0)) p += "Band step must be 1 to 50 dB."
        if (!(txPowerDbm in -10.0..60.0)) p += "Transmit power must be -10 to 60 dBm."
        if (!(txGainDbi in -20.0..50.0 && rxGainDbi in -20.0..50.0)) p += "Antenna gain must be -20 to 50 dBi."
        if (!(cableLossDb in 0.0..50.0)) p += "Cable loss must be 0 to 50 dB."
        if (!(floorDbm in -200.0..0.0)) p += "Lowest band must be -200 to 0 dBm."
        if (!(epsilon > 0 && sigma >= 0 && n0 > 0 && (polarization == 0 || polarization == 1))) p += "Ground constants are out of range."
        return p
    }

    /** Received power for a basic transmission loss: EIRP − loss + receive gain. */
    fun dbm(lossDb: Double) = txPowerDbm + txGainDbi - cableLossDb + rxGainDbi - lossDb

    companion object { const val MAX_RADIUS_M = 100_000.0 }
}

/** Predicted received power on a regular lat/lon grid (NaN = not computed / beyond the radius). Row 0 is the north edge. */
class CoverageGrid(val north: Double, val west: Double, val dLat: Double, val dLon: Double, val nx: Int, val ny: Int, val dbm: FloatArray) {
    fun at(lat: Double, lon: Double): Float {
        val c = floor((lon - west) / dLon).toInt(); val r = floor((north - lat) / dLat).toInt()
        return if (c in 0 until nx && r in 0 until ny) dbm[r * nx + c] else Float.NaN
    }
    val maxDbm: Float get() { var m = Float.NEGATIVE_INFINITY; for (v in dbm) if (v > m) m = v; return m }
    val computedCells: Int get() = dbm.count { !it.isNaN() }
}

/**
 * Area coverage from one transmitter: terrain profiles along radials from the transmitter to the radius, ITM point-to-point loss
 * from the transmitter to every sample along each radial (the approach SPLAT! and the Meshtastic Site Planner use). Grid cells
 * are centred on the terrain samples; each cell takes the radial sample nearest its centre, and terrain is read from the nearest
 * sample (as SPLAT! does). Terrain points without a tile count as sea level and are reported in [stats].
 *
 * Measured against the Site Planner's own engine (SPLAT!, compiled natively) on the same Bay Area terrain: see
 * docs/TERRAIN_PREDICTION.md for the numbers.
 *
 * The work is split into radials so callers can run them in parallel, show progress and cancel ([run]).
 */
class CoveragePredictor(val params: PredictParams, private val terrain: TerrainSet) {
    val grid: CoverageGrid
    /** Distance between samples along a radial, m. */
    val stepM: Double
    val radialCount: Int
    private val points: Int
    private val latRad = params.lat * PI / 180
    private val lonRad = params.lon * PI / 180
    private val txGround: Double

    class Stats(val samples: Long, val missing: Long, val itmErrors: Long) {
        operator fun plus(o: Stats) = Stats(samples + o.samples, missing + o.missing, itmErrors + o.itmErrors)
        val missingShare get() = if (samples == 0L) 0.0 else missing.toDouble() / samples
    }

    /** After [run]: terrain samples taken, samples on missing terrain (counted as sea level), ITM refusals. */
    var stats = Stats(0, 0, 0); private set

    init {
        require(params.problems().isEmpty()) { params.problems().joinToString(" ") }
        val tx = terrain.tileAt(params.lat, params.lon) ?: throw IllegalArgumentException(
            "No terrain for the transmitter's position (tile ${Terrain.tileName(floor(params.lat).toInt(), floor(params.lon).toInt())}).")
        txGround = tx.nearest(params.lat, params.lon)
        val mPerDegLat = 111_320.0
        val mPerDegLon = 111_320.0 * cos(latRad)
        // cell = the terrain's own spacing, coarsened so the grid stays at most MAX_CELLS cells north-south (east-west is wider away from the equator)
        var cellDeg = terrain.arcSec / 3600.0
        val spanLat = 2 * params.radiusM / mPerDegLat
        val halfLat = params.radiusM / mPerDegLat; val halfLon = params.radiusM / mPerDegLon
        // east-west spans more degrees than north-south away from the equator; the cap applies to the wider side
        while (max(spanLat, 2 * halfLon) / cellDeg > MAX_CELLS) cellDeg *= 2
        val ny = ceil(2 * halfLat / cellDeg).toInt() + 1; val nx = ceil(2 * halfLon / cellDeg).toInt() + 1
        // cell centres on whole multiples of the cell size, so each cell sits on one terrain sample
        val northC = ceil((params.lat + halfLat) / cellDeg) * cellDeg
        val westC = floor((params.lon - halfLon) / cellDeg) * cellDeg
        grid = CoverageGrid(northC + cellDeg / 2, westC - cellDeg / 2, cellDeg, cellDeg, nx + 2, ny + 2, FloatArray(0))
        stepM = min(cellDeg * mPerDegLat, cellDeg * mPerDegLon)
        points = floor(params.radiusM / stepM).toInt()
        // enough radials that neighbours are at most one step apart at the full radius
        radialCount = max(360, ceil(2 * PI * params.radiusM / stepM).toInt())
    }

    /** Per-thread work buffer: value per cell and the (squared, scaled) distance of the sample that set it from the cell centre. */
    class Buffer(n: Int) {
        val dbm = FloatArray(n) { Float.NaN }
        val dist = FloatArray(n) { Float.MAX_VALUE }
    }

    fun newBuffer() = Buffer(grid.nx * grid.ny)

    /** Radials [start] until [start]+[count] into [into] (one buffer per thread); each cell keeps the sample nearest its centre. */
    fun runRadials(start: Int, count: Int, into: Buffer): Stats {
        val p = params
        val pfl = DoubleArray(points + 3)
        val lat = DoubleArray(points + 1); val lon = DoubleArray(points + 1)
        val angR = stepM / EARTH_R
        val txCell = cellIndex(p.lat, p.lon)
        val lonScale = cos(latRad) * cos(latRad)
        var missing = 0L; var total = 0L; var errors = 0L
        for (k in start until min(radialCount, start + count)) {
            val brg = 2 * PI * k / radialCount
            // sample positions along the radial (great circle)
            for (i in 0..points) {
                val a = angR * i
                val la = asin(sin(latRad) * cos(a) + cos(latRad) * sin(a) * cos(brg))
                val lo = lonRad + atan2(sin(brg) * sin(a) * cos(latRad), cos(a) - sin(latRad) * sin(la))
                lat[i] = la * 180 / PI; lon[i] = ((lo * 180 / PI) + 540) % 360 - 180
            }
            pfl[1] = stepM
            pfl[2] = txGround
            for (i in 1..points) {
                val e = terrain.nearest(lat[i], lon[i])
                total++
                if (e == null) missing++
                pfl[i + 2] = e ?: 0.0                        // the receiving end: bare terrain
                if (i >= 2 && p.clutterM > 0) {                // the previous sample is now between the ends: clutter on land only
                    val prev = pfl[i + 1]
                    if (prev > 0.0) pfl[i + 1] = prev + p.clutterM
                }
                pfl[0] = i.toDouble()
                val r = Itm.p2pTls(p.txHeightM, p.rxHeightM, pfl, p.climate, p.n0, p.freqMhz, p.polarization, p.epsilon, p.sigma,
                    MDVAR, p.timePct, LOCATION_PCT, p.situationPct)
                if (!r.ok) { errors++; continue }
                val dbm = p.dbm(r.lossDb).toFloat()
                val idx = cellIndex(lat[i], lon[i])
                if (idx >= 0) {
                    val cLat = grid.north - (idx / grid.nx + 0.5) * grid.dLat; val cLon = grid.west + (idx % grid.nx + 0.5) * grid.dLon
                    val d = ((lat[i] - cLat) * (lat[i] - cLat) + (lon[i] - cLon) * (lon[i] - cLon) * lonScale).toFloat()
                    if (d < into.dist[idx]) { into.dist[idx] = d; into.dbm[idx] = dbm }
                }
                // the transmitter's own cell has no sample at distance 0: it takes the first one out if nothing nearer came
                if (i == 1 && txCell >= 0 && into.dbm[txCell].isNaN()) into.dbm[txCell] = dbm
            }
        }
        return Stats(total, missing, errors)
    }

    private fun cellIndex(lat: Double, lon: Double): Int {
        val c = floor((lon - grid.west) / grid.dLon).toInt(); val r = floor((grid.north - lat) / grid.dLat).toInt()
        return if (c in 0 until grid.nx && r in 0 until grid.ny) r * grid.nx + c else -1
    }

    /** The finished grid from per-thread buffers: per cell, the value from the sample nearest its centre. */
    fun merge(buffers: List<Buffer>): CoverageGrid {
        val n = grid.nx * grid.ny
        val out = FloatArray(n) { Float.NaN }
        val best = FloatArray(n) { Float.MAX_VALUE }
        for (b in buffers) for (i in 0 until n) {
            val v = b.dbm[i]
            if (v.isNaN()) continue
            val d = b.dist[i]
            if (out[i].isNaN() || d < best[i]) { out[i] = v; best[i] = d }
        }
        return CoverageGrid(grid.north, grid.west, grid.dLat, grid.dLon, grid.nx, grid.ny, out)
    }

    /** The whole map on [workers] threads, in chunks so [onProgress] (0..1) moves and cancelling the coroutine stops it. */
    suspend fun run(workers: Int, onProgress: (Float) -> Unit = {}): CoverageGrid = coroutineScope {
        // every worker holds a full-grid buffer (8 bytes a cell): keep them within MAX_BUFFER_BYTES together, for phones
        val n = workers.coerceIn(1, max(1, (MAX_BUFFER_BYTES / (grid.nx.toLong() * grid.ny * 8)).toInt()))
        val perWorker = (radialCount + n - 1) / n
        val done = IntArray(n)          // each worker writes only its own slot
        val parts = (0 until n).map { w ->
            async(Dispatchers.Default) {
                val buf = newBuffer()
                var st = Stats(0, 0, 0)
                var s = w * perWorker
                val end = min(radialCount, (w + 1) * perWorker)
                while (s < end) {
                    coroutineContext.ensureActive()
                    val c = min(CHUNK, end - s)
                    st += runRadials(s, c, buf)
                    s += c
                    done[w] += c
                    onProgress(done.sum().toFloat() / radialCount)
                }
                Pair(buf, st)
            }
        }.awaitAll()
        stats = parts.fold(Stats(0, 0, 0)) { a, b -> a + b.second }
        merge(parts.map { it.first })
    }

    companion object {
        /** Mobile mode, location variability left out: what SPLAT! (and so the Site Planner) uses for point-to-point coverage. */
        const val MDVAR = 12
        const val LOCATION_PCT = 50.0
        const val MAX_CELLS = 1600
        /** Radials per step between cancellation checks and progress updates (small, so Cancel answers quickly at 100 km). */
        const val CHUNK = 4
        const val MAX_BUFFER_BYTES = 100_000_000L
        private const val EARTH_R = 6_371_000.0
    }
}
