package meshsurvey.core.predict

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A 1°×1° elevation tile in the SRTM layout: [size]×[size] samples in metres, rows north to south, columns west to east,
 * both edges included (1201 = 3 arc-second / ≈90 m, 3601 = 1 arc-second / ≈30 m). [latS]/[lonW] are the south and west edges.
 * Void samples are stored as [Terrain.VOID].
 */
class TerrainTile(val latS: Int, val lonW: Int, val size: Int, val data: ShortArray) {
    init {
        // a whole number of arc-seconds between samples, at most 3601 (1"): any other size gives a wrong spacing (and 0 for
        // larger tiles, which the coverage grid cannot use)
        require(size in 2..3601 && 3600 % (size - 1) == 0) { "unsupported tile size $size (expected 1201 or 3601 samples)" }
        require(data.size == size * size) { "tile data ${data.size} does not match ${size}×$size" }
    }
    val name get() = Terrain.tileName(latS, lonW)
    /** Arc-seconds between samples (1 or 3 for SRTM). */
    val arcSec get() = 3600 / (size - 1)

    fun sample(row: Int, col: Int): Short = data[row * size + col]

    /**
     * Elevation of the sample nearest to a point, metres; voids count as sea level. This is what the coverage sweep uses:
     * each SRTM sample stands for its own cell, as in SPLAT! and the Site Planner (a transmitter on a summit then sits on the
     * summit's sample instead of on a value blended with the slopes around it).
     */
    fun nearest(lat: Double, lon: Double): Double {
        val n = size - 1
        val r = kotlin.math.round((latS + 1 - lat) * n).toInt().coerceIn(0, n)
        val c = kotlin.math.round((lon - lonW) * n).toInt().coerceIn(0, n)
        val s = data[r * size + c]
        return if (s <= Terrain.VOID_MAX) 0.0 else s.toDouble()
    }

    /** Like [nearest], but a void sample is unknown (null) instead of sea level. The site finder uses this. */
    fun nearestKnown(lat: Double, lon: Double): Double? {
        val n = size - 1
        val r = kotlin.math.round((latS + 1 - lat) * n).toInt().coerceIn(0, n)
        val c = kotlin.math.round((lon - lonW) * n).toInt().coerceIn(0, n)
        val s = data[r * size + c]
        return if (s <= Terrain.VOID_MAX) null else s.toDouble()
    }

    /** Bilinear elevation in metres at a point inside this tile; voids count as sea level (0 m). */
    fun elevation(lat: Double, lon: Double): Double {
        val n = size - 1
        val r = ((latS + 1 - lat) * n).coerceIn(0.0, n.toDouble())
        val c = ((lon - lonW) * n).coerceIn(0.0, n.toDouble())
        val r0 = min(r.toInt(), n - 1); val c0 = min(c.toInt(), n - 1)
        val fr = r - r0; val fc = c - c0
        fun v(rr: Int, cc: Int): Double { val s = data[rr * size + cc]; return if (s <= Terrain.VOID_MAX) 0.0 else s.toDouble() }
        return v(r0, c0) * (1 - fr) * (1 - fc) + v(r0, c0 + 1) * (1 - fr) * fc + v(r0 + 1, c0) * fr * (1 - fc) + v(r0 + 1, c0 + 1) * fr * fc
    }
}

/** Several tiles; looks up the tile for each point. Points without a tile are unknown (null). */
class TerrainSet(tiles: Collection<TerrainTile>) {
    private val byKey = HashMap<Long, TerrainTile>()
    init {
        for (t in tiles) require(byKey.put(key(t.latS, t.lonW), t) == null) { "two terrain tiles for ${t.name}" }
    }
    val tiles: Collection<TerrainTile> get() = byKey.values
    private fun key(latS: Int, lonW: Int) = latS.toLong() * 1000 + lonW
    fun tileAt(lat: Double, lon: Double): TerrainTile? {
        // a point exactly on a shared edge belongs to either tile; prefer the one that has data
        val la = floor(lat).toInt(); val lo = floor(lon).toInt()
        val onLat = lat == la.toDouble(); val onLon = lon == lo.toDouble()
        return byKey[key(la, lo)] ?: (if (onLat) byKey[key(la - 1, lo)] else null)
            ?: (if (onLon) byKey[key(la, lo - 1)] else null)
            ?: (if (onLat && onLon) byKey[key(la - 1, lo - 1)] else null)
    }
    fun has(lat: Double, lon: Double) = tileAt(lat, lon) != null
    fun elevation(lat: Double, lon: Double): Double? = tileAt(lat, lon)?.elevation(lat, lon)
    fun nearest(lat: Double, lon: Double): Double? = tileAt(lat, lon)?.nearest(lat, lon)
    /** Nearest sample, or null where there is no tile or the sample is void: never a made-up sea level. */
    fun known(lat: Double, lon: Double): Double? = tileAt(lat, lon)?.nearestKnown(lat, lon)
    /** Finest sample spacing among the tiles, arc-seconds. */
    val arcSec: Int get() = byKey.values.minOfOrNull { it.arcSec } ?: 3
}

object Terrain {
    /** HGT void value. GeoTIFF exports may use −32767 instead; both count as void. */
    const val VOID: Short = -32768
    const val VOID_MAX: Short = -32767

    /** "N37W122": south-west corner, as SRTM and the AWS terrain tiles name them. */
    fun tileName(latS: Int, lonW: Int): String {
        val ns = if (latS >= 0) "N" else "S"
        val ew = if (lonW >= 0) "E" else "W"
        return ns + abs(latS).toString().padStart(2, '0') + ew + abs(lonW).toString().padStart(3, '0')
    }

    /** South / west edges from a tile file name: "N37W122.hgt", "N37W122.hgt.gz", "n37_w122_1arc_v3.tif" (USGS EarthExplorer). */
    fun parseName(fileName: String): Pair<Int, Int>? {
        val m = Regex("([NSns])(\\d{1,2})_?([EWew])(\\d{1,3})").find(fileName.substringAfterLast('/').substringAfterLast('\\')) ?: return null
        val lat = m.groupValues[2].toInt() * (if (m.groupValues[1].equals("S", true)) -1 else 1)
        val lon = m.groupValues[4].toInt() * (if (m.groupValues[3].equals("W", true)) -1 else 1)
        if (lat !in -90..89 || lon !in -180..179) return null
        return lat to lon
    }

    /** Public AWS Open Data terrain tiles (the same source the Meshtastic Site Planner uses): 1 arc-second HGT, gzipped. */
    fun skadiUrls(latS: Int, lonW: Int): List<String> {
        val n = tileName(latS, lonW)
        val base = "https://elevation-tiles-prod.s3.amazonaws.com"
        return listOf("$base/v2/skadi/${n.take(3)}/$n.hgt.gz", "$base/skadi/${n.take(3)}/$n.hgt.gz")
    }

    /** Tiles (south, west) touching a circle of [radiusM] around a point. */
    fun tilesFor(lat: Double, lon: Double, radiusM: Double): List<Pair<Int, Int>> {
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * max(0.05, cos(lat * PI / 180)))
        val out = ArrayList<Pair<Int, Int>>()
        for (la in floor(lat - dLat).toInt()..floor(lat + dLat).toInt()) for (lo in floor(lon - dLon).toInt()..floor(lon + dLon).toInt())
            if (la in -90..89) out += la to (((lo + 180) % 360 + 360) % 360 - 180)
        return out.distinct()
    }

    /** Tiles inside a box (inclusive of partly covered tiles). */
    fun tilesInBox(south: Double, west: Double, north: Double, east: Double): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (la in floor(south).toInt()..(ceil(north).toInt() - 1)) for (lo in floor(west).toInt()..(ceil(east).toInt() - 1)) out += la to lo
        return out
    }

    /** An HGT file (big-endian int16, square); the size comes from the byte count. */
    fun fromHgt(bytes: ByteArray, latS: Int, lonW: Int): TerrainTile {
        val cells = bytes.size / 2
        val size = kotlin.math.sqrt(cells.toDouble()).roundToInt()
        require(size * size * 2 == bytes.size && (size == 1201 || size == 3601)) { "not an SRTM .hgt file (${bytes.size} bytes)" }
        val d = ShortArray(cells)
        for (i in 0 until cells) d[i] = (((bytes[2 * i].toInt() and 0xFF) shl 8) or (bytes[2 * i + 1].toInt() and 0xFF)).toShort()
        return TerrainTile(latS, lonW, size, d)
    }

    fun toHgt(t: TerrainTile): ByteArray {
        val out = ByteArray(t.data.size * 2)
        for (i in t.data.indices) { val v = t.data[i].toInt(); out[2 * i] = (v shr 8).toByte(); out[2 * i + 1] = v.toByte() }
        return out
    }

    /**
     * A GeoTIFF elevation tile as USGS EarthExplorer exports SRTM ("GeoTIFF 1 Arc-second"): one 1°×1° tile, 16-bit signed
     * integers, uncompressed, in strips or tiles, either byte order. Anything else (compressed, floating point, several bands,
     * not 1°×1°) is refused with a message.
     */
    fun fromGeoTiff(b: ByteArray): TerrainTile = try { readGeoTiff(b) } catch (e: IndexOutOfBoundsException) {
        throw IllegalArgumentException("the TIFF file is truncated or damaged")
    } catch (e: NegativeArraySizeException) {
        throw IllegalArgumentException("the TIFF file is truncated or damaged")
    }

    private fun readGeoTiff(b: ByteArray): TerrainTile {
        require(b.size > 16) { "file too small for a TIFF" }
        val le = when { b[0] == 'I'.code.toByte() && b[1] == 'I'.code.toByte() -> true; b[0] == 'M'.code.toByte() && b[1] == 'M'.code.toByte() -> false
            else -> throw IllegalArgumentException("not a TIFF file") }
        fun u16(o: Int) = if (le) (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) else ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        fun u32(o: Int): Long = if (le) (u16(o).toLong() or (u16(o + 2).toLong() shl 16)) else ((u16(o).toLong() shl 16) or u16(o + 2).toLong())
        fun f64(o: Int): Double { var v = 0L; for (i in 0..7) { val byte = (b[if (le) o + i else o + 7 - i].toLong() and 0xFF); v = v or (byte shl (8 * i)) }; return Double.fromBits(v) }
        require(u16(2) == 42) { "BigTIFF or unknown TIFF version is not supported" }
        val ifd = u32(4).toInt()
        val n = u16(ifd)
        class Tag(val type: Int, val count: Long, val valueOff: Int)
        val tags = HashMap<Int, Tag>()
        for (i in 0 until n) {
            val e = ifd + 2 + i * 12
            val type = u16(e + 2); val count = u32(e + 4)
            val sz = when (type) { 1, 2, 6, 7 -> 1; 3, 8 -> 2; 4, 9, 11 -> 4; 5, 10, 12 -> 8; else -> 1 } * count
            tags[u16(e)] = Tag(type, count, if (sz <= 4) e + 8 else u32(e + 8).toInt())
        }
        fun ints(code: Int): LongArray? { val t = tags[code] ?: return null
            return LongArray(t.count.toInt()) { i -> if (t.type == 3) u16(t.valueOff + 2 * i).toLong() else u32(t.valueOff + 4 * i) } }
        fun int(code: Int) = ints(code)?.firstOrNull()?.toInt()
        fun doubles(code: Int): DoubleArray? { val t = tags[code] ?: return null; return DoubleArray(t.count.toInt()) { f64(t.valueOff + 8 * it) } }
        val w = int(256) ?: error("no image width"); val h = int(257) ?: error("no image height")
        require(w == h && (w == 1201 || w == 3601)) { "expected a 1201×1201 or 3601×3601 SRTM tile, found ${w}×$h" }
        require((int(258) ?: 1) == 16) { "expected 16-bit samples" }
        require((int(259) ?: 1) == 1) { "compressed GeoTIFF is not supported: download it again uncompressed (EarthExplorer's GeoTIFF is)" }
        require((int(277) ?: 1) == 1) { "expected one band" }
        require((int(339) ?: 1).let { it == 2 || it == 1 }) { "expected integer samples" }
        val scale = doubles(33550) ?: error("no GeoTIFF pixel scale")
        val tie = doubles(33922) ?: error("no GeoTIFF tie point")
        require(abs(scale[0] * (w - 1) - 1.0) < 1e-6 || abs(scale[0] * w - 1.0) < 1e-6) { "not a 1°×1° tile" }
        // RasterPixelIsArea (GeoKey 1025 = 1) puts the tie point on the pixel corner; SRTM samples sit on the pixel centres
        val geoKeys = ints(34735)
        var pixelIsArea = false
        if (geoKeys != null && geoKeys.size >= 4) {
            val nk = geoKeys[3].toInt()
            for (k in 0 until nk) { val base = 4 + 4 * k; if (base + 3 < geoKeys.size && geoKeys[base] == 1025L) pixelIsArea = geoKeys[base + 3] == 1L }
        }
        val west = tie[3] + (if (pixelIsArea) scale[0] / 2 else 0.0) - tie[0] * scale[0]
        val north = tie[4] - (if (pixelIsArea) scale[1] / 2 else 0.0) + tie[1] * scale[1]
        val lonW = west.roundToInt(); val latS = north.roundToInt() - 1
        require(abs(west - lonW) < 0.01 && abs(north - (latS + 1)) < 0.01) { "tile edges are not on whole degrees" }
        val d = ShortArray(w * h)
        fun put(row: Int, col: Int, o: Int) { d[row * w + col] = u16(o).toShort() }
        val stripOffs = ints(273); val tileOffs = ints(324)
        if (stripOffs != null) {
            val rps = int(278) ?: h
            for ((s, off) in stripOffs.withIndex()) {
                var o = off.toInt()
                for (r in s * rps until min(h, (s + 1) * rps)) for (c in 0 until w) { put(r, c, o); o += 2 }
            }
        } else if (tileOffs != null) {
            val tw = int(322) ?: error("no tile width"); val th = int(323) ?: error("no tile height")
            val across = (w + tw - 1) / tw
            for ((t, off) in tileOffs.withIndex()) {
                val tr = t / across; val tc = t % across
                for (r in 0 until th) for (c in 0 until tw) {
                    val row = tr * th + r; val col = tc * tw + c
                    if (row < h && col < w) put(row, col, off.toInt() + 2 * (r * tw + c))
                }
            }
        } else error("no image data")
        // the GeoTIFF's own void value (GDAL_NODATA, text) becomes the HGT void
        val nodata = tags[42113]?.let { t -> (0 until t.count.toInt()).map { b[t.valueOff + it].toInt().toChar() }.joinToString("").trim('\u0000', ' ').toDoubleOrNull() }
        if (nodata != null) { val nv = nodata.roundToInt(); for (i in d.indices) if (d[i].toInt() == nv) d[i] = VOID }
        return TerrainTile(latS, lonW, w, d)
    }

    /**
     * 1 arc-second → 3 arc-second (3601 → 1201 samples) by area-weighted averaging, voids left out (GDAL "average" resampling,
     * as the Meshtastic Site Planner does before its standard 90 m runs).
     */
    fun downsample(t: TerrainTile, dst: Int = 1201): TerrainTile {
        if (t.size == dst) return t
        val src = t.size
        val ratio = src.toDouble() / dst
        // For each output index: the source indices it overlaps and how much of each (overlap of [x, x+1) with [d·r, (d+1)·r)).
        val first = IntArray(dst); val weights = arrayOfNulls<DoubleArray>(dst)
        for (d in 0 until dst) {
            val a = d * ratio; val b = (d + 1) * ratio
            val x0 = floor(a).toInt(); val x1 = min(src - 1, ceil(b).toInt() - 1)
            first[d] = x0
            weights[d] = DoubleArray(x1 - x0 + 1) { k -> max(0.0, min(b, x0 + k + 1.0) - max(a, (x0 + k).toDouble())) }
        }
        val out = ShortArray(dst * dst)
        for (j in 0 until dst) {
            val wy = weights[j]!!; val y0 = first[j]
            for (i in 0 until dst) {
                val wx = weights[i]!!; val x0 = first[i]
                var total = 0.0; var weight = 0.0
                for (ky in wy.indices) {
                    val row = (y0 + ky) * src
                    for (kx in wx.indices) {
                        val v = t.data[row + x0 + kx]
                        if (v <= VOID_MAX) continue
                        val w = wy[ky] * wx[kx]
                        total += v * w; weight += w
                    }
                }
                // halves round away from zero
                out[j * dst + i] = if (weight == 0.0) VOID else (total / weight).let { v -> (if (v >= 0) floor(v + 0.5) else ceil(v - 0.5)).toInt().toShort() }
            }
        }
        return TerrainTile(t.latS, t.lonW, dst, out)
    }
}
