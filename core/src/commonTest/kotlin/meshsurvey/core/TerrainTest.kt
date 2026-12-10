package meshsurvey.core

import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Terrain tiles: names, HGT and GeoTIFF reading, lookup, 1"→3" averaging. (The real USGS Bay Area files were also checked offline.) */
class TerrainTest {
    @Test fun tileNamesBothWays() {
        assertEquals("N37W122", Terrain.tileName(37, -122))
        assertEquals("S09E005", Terrain.tileName(-9, 5))
        assertEquals(37 to -122, Terrain.parseName("N37W122.hgt.gz"))
        assertEquals(37 to -122, Terrain.parseName("045c3fed-n37_w122_1arc_v3.tif"))
        assertEquals(-9 to 5, Terrain.parseName("C:\\data\\S09E005.hgt"))
        assertNull(Terrain.parseName("terrain.tif"))
        assertEquals(listOf("https://elevation-tiles-prod.s3.amazonaws.com/v2/skadi/N37/N37W122.hgt.gz",
            "https://elevation-tiles-prod.s3.amazonaws.com/skadi/N37/N37W122.hgt.gz"), Terrain.skadiUrls(37, -122))
    }

    @Test fun tilesForACircleCoverTheRadius() {
        // Mount Diablo, 50 km: reaches into the four Bay Area tiles only
        assertEquals(setOf(37 to -123, 37 to -122, 38 to -123, 38 to -122), Terrain.tilesFor(37.88, -121.91, 50_000.0).toSet())
        assertEquals(setOf(37 to -122), Terrain.tilesFor(37.5, -121.5, 10_000.0).toSet())
    }

    private fun ramp(size: Int) = ShortArray(size * size) { i -> ((i / size) * 10 + (i % size)).toShort() }  // row·10 + col

    @Test fun hgtRoundTripAndBigEndian() {
        val t = TerrainTile(37, -122, 1201, ramp(1201))
        val b = Terrain.toHgt(t)
        assertEquals(1201 * 1201 * 2, b.size)
        assertEquals(0, b[0].toInt()); assertEquals(1, b[3].toInt())   // sample 1 = 0x0001, high byte first
        val back = Terrain.fromHgt(b, 37, -122)
        assertTrue(back.data.contentEquals(t.data))
        assertFailsWith<IllegalArgumentException> { Terrain.fromHgt(ByteArray(1000), 37, -122) }
    }

    @Test fun bilinearLookupAndVoids() {
        val d = ShortArray(1201 * 1201) { 100 }
        d[0] = 200                      // north-west corner sample
        d[1] = Terrain.VOID             // void reads as sea level
        val t = TerrainTile(37, -122, 1201, d)
        assertEquals(200.0, t.elevation(38.0, -122.0), 1e-9)
        assertEquals(0.0, t.elevation(38.0, -122.0 + 1.0 / 1200), 1e-9)
        assertEquals(100.0, t.elevation(37.5, -121.5), 1e-9)
        assertEquals(150.0, t.elevation(38.0 - 0.5 / 1200, -122.0 + 0.0), 1e-9)   // halfway between 200 and 100
        // nearest sample (what the sweep uses): a point a little south of the corner still reads the corner sample
        assertEquals(200.0, t.nearest(38.0 - 0.4 / 1200, -122.0 + 0.4 / 1200), 1e-9)
        assertEquals(100.0, t.nearest(38.0 - 0.6 / 1200, -122.0 + 0.4 / 1200), 1e-9)
        val set = TerrainSet(listOf(t))
        assertEquals(100.0, set.elevation(37.2, -121.2)!!, 1e-9)
        assertNull(set.elevation(36.9, -121.2))
        assertTrue(set.has(37.0, -121.5))   // on the south edge
    }

    @Test fun downsampleAveragesByArea() {
        // 9 → 3: each output cell is the plain mean of a 3×3 block
        val src = TerrainTile(0, 0, 9, ShortArray(81) { i -> (i / 9 * 9 + i % 9).toShort() })
        val ds = Terrain.downsample(src, 3)
        assertEquals((0..2).flatMap { r -> (0..2).map { c -> r * 9 + c } }.average().toInt(), ds.data[0].toInt())
        // a void inside a block is left out of the mean
        val withVoid = src.data.copyOf().also { it[0] = Terrain.VOID }
        assertEquals((listOf(1, 2, 9, 10, 11, 18, 19, 20).average() + 0.5).toInt(), Terrain.downsample(TerrainTile(0, 0, 9, withVoid), 3).data[0].toInt())
        // 3601 → 1201 keeps the size SRTM uses
        assertEquals(1201, Terrain.downsample(TerrainTile(37, -122, 3601, ShortArray(3601 * 3601) { 5 })).size)
    }

    /** A GeoTIFF like USGS EarthExplorer's SRTM export: 16-bit signed, uncompressed, one row per strip, GDAL nodata −32767. */
    private fun tiff(size: Int, le: Boolean, tiled: Boolean = false, pixelIsArea: Boolean = false, compression: Int = 1, latN: Double = 38.0, lonW: Double = -122.0): ByteArray {
        val out = ArrayList<Byte>()
        fun u16(v: Int) { if (le) { out += v.toByte(); out += (v shr 8).toByte() } else { out += (v shr 8).toByte(); out += v.toByte() } }
        fun u32(v: Long) { if (le) { u16((v and 0xFFFF).toInt()); u16((v shr 16).toInt()) } else { u16((v shr 16).toInt()); u16((v and 0xFFFF).toInt()) } }
        fun f64(v: Double) { val bits = v.toRawBits(); val bs = (0..7).map { ((bits shr (8 * it)) and 0xFF).toByte() }; out.addAll(if (le) bs else bs.reversed()) }
        val sc = 1.0 / (size - 1)
        val half = if (pixelIsArea) sc / 2 else 0.0
        // layout: header(8) | image | scale(24) | tie(48) | geokeys | nodata | offsets | counts | IFD
        out += (if (le) 'I' else 'M').code.toByte(); out += (if (le) 'I' else 'M').code.toByte(); u16(42); u32(0)
        val imgOff = out.size
        val tileSz = 16
        if (!tiled) for (r in 0 until size) for (c in 0 until size) u16(((r * 10 + c) and 0x7FFF).let { if (r == 1 && c == 1) -32767 and 0xFFFF else it })
        val across = (size + tileSz - 1) / tileSz
        val tileOffs = ArrayList<Long>()
        if (tiled) for (tr in 0 until across) for (tc in 0 until across) {
            tileOffs += out.size.toLong()
            for (r in 0 until tileSz) for (c in 0 until tileSz) { val row = tr * tileSz + r; val col = tc * tileSz + c
                u16(if (row < size && col < size) (row * 10 + col) and 0x7FFF else 0) }
        }
        val scaleOff = out.size; f64(sc); f64(sc); f64(0.0)
        val tieOff = out.size; listOf(0.0, 0.0, 0.0, lonW - half, latN + half, 0.0).forEach { f64(it) }
        val keysOff = out.size; listOf(1, 1, 0, 1, 1025, 0, 1, if (pixelIsArea) 1 else 2).forEach { u16(it) }
        val ndOff = out.size; "-32767".forEach { out += it.code.toByte() }; out += 0
        val offsOff = out.size
        val offsets = if (tiled) tileOffs else (0 until size).map { (imgOff + it * size * 2).toLong() }
        offsets.forEach { u32(it) }
        val cntOff = out.size; offsets.forEach { u32(if (tiled) (tileSz * tileSz * 2).toLong() else (size * 2).toLong()) }
        if (out.size % 2 == 1) out += 0
        val ifd = out.size
        val entries = ArrayList<IntArray>()   // code, type, count, value/offset
        entries += intArrayOf(256, 3, 1, size); entries += intArrayOf(257, 3, 1, size); entries += intArrayOf(258, 3, 1, 16)
        entries += intArrayOf(259, 3, 1, compression); entries += intArrayOf(277, 3, 1, 1); entries += intArrayOf(339, 3, 1, 2)
        if (tiled) { entries += intArrayOf(322, 3, 1, tileSz); entries += intArrayOf(323, 3, 1, tileSz)
            entries += intArrayOf(324, 4, offsets.size, offsOff); entries += intArrayOf(325, 4, offsets.size, cntOff) }
        else { entries += intArrayOf(273, 4, offsets.size, offsOff); entries += intArrayOf(278, 3, 1, 1); entries += intArrayOf(279, 4, offsets.size, cntOff) }
        entries += intArrayOf(33550, 12, 3, scaleOff); entries += intArrayOf(33922, 12, 6, tieOff); entries += intArrayOf(34735, 3, 8, keysOff)
        entries += intArrayOf(42113, 2, 7, ndOff)
        entries.sortBy { it[0] }
        u16(entries.size)
        for (e in entries) {
            u16(e[0]); u16(e[1]); u32(e[2].toLong())
            val inline = e[2] == 1 && e[1] == 3
            if (inline) { u16(e[3]); u16(0) } else u32(e[3].toLong())
        }
        u32(0)
        val b = out.toByteArray()
        // patch the IFD offset in the header
        val p = ifd.toLong()
        if (le) { b[4] = p.toByte(); b[5] = (p shr 8).toByte(); b[6] = (p shr 16).toByte(); b[7] = (p shr 24).toByte() }
        else { b[4] = (p shr 24).toByte(); b[5] = (p shr 16).toByte(); b[6] = (p shr 8).toByte(); b[7] = p.toByte() }
        return b
    }

    @Test fun geoTiffStripsLittleEndianLikeUsgs() {
        val t = Terrain.fromGeoTiff(tiff(1201, le = true))
        assertEquals(37, t.latS); assertEquals(-122, t.lonW); assertEquals(1201, t.size)
        assertEquals(0, t.sample(0, 0).toInt()); assertEquals(25, t.sample(2, 5).toInt()); assertEquals(1200 * 10 + 7, t.sample(1200, 7).toInt())
        assertEquals(Terrain.VOID, t.sample(1, 1))   // GDAL nodata −32767 becomes the HGT void
    }

    @Test fun geoTiffBigEndianTiledAndPixelIsArea() {
        val t = Terrain.fromGeoTiff(tiff(1201, le = false, tiled = true, pixelIsArea = true, latN = -8.0, lonW = 5.0))
        assertEquals(-9, t.latS); assertEquals(5, t.lonW)
        assertEquals(33 * 10 + 17, t.sample(33, 17).toInt())
        assertEquals(1200 * 10 + 1200 and 0x7FFF, t.sample(1200, 1200).toInt())
    }

    @Test fun geoTiffRefusesWhatItCannotRead() {
        assertFailsWith<IllegalArgumentException> { Terrain.fromGeoTiff(tiff(1201, le = true, compression = 5)) }
        assertFailsWith<IllegalArgumentException> { Terrain.fromGeoTiff("not a tiff at all".encodeToByteArray()) }
        assertFailsWith<IllegalArgumentException> { Terrain.fromGeoTiff(tiff(1201, le = true, latN = 38.4)) }   // not on whole degrees
    }

    @Test fun unsupportedTileSizesAndDamagedTiffsAreRefusedInWords() {
        assertFailsWith<IllegalArgumentException> { TerrainTile(37, -122, 3602, ShortArray(3602 * 3602)) }   // spacing would be 0 arc-seconds
        assertFailsWith<IllegalArgumentException> { TerrainTile(37, -122, 2000, ShortArray(2000 * 2000)) }   // not a whole number of arc-seconds
        val e = assertFailsWith<IllegalArgumentException> { Terrain.fromGeoTiff(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0, 8, 0, 0, 0, 0x7f, 0x7f) + ByteArray(20)) }
        assertTrue(e.message!!.contains("TIFF"), e.message)
    }

    // ---- edge cases (southern and western tiles, odd files, other resampling sizes) ----

    private fun tile(latS: Int, lonW: Int, size: Int = 9, fill: (Int) -> Short = { 0 }) = TerrainTile(latS, lonW, size, ShortArray(size * size) { fill(it) })

    @Test fun twoTilesForTheSameDegreeAreRefusedNotSilentlyReplaced() {
        val e = assertFailsWith<IllegalArgumentException> { TerrainSet(listOf(tile(37, -122), tile(37, -122, fill = { 5 }))) }
        assertTrue(e.message!!.contains("N37W122"), e.message)
        // neighbours are fine
        assertEquals(2, TerrainSet(listOf(tile(37, -122), tile(37, -121))).tiles.size)
    }

    @Test fun southAndWestTilesRoundTowardTheSouthWestEdge() {
        // −0.5° is inside the tile whose south-west corner is −1, not 0
        val set = TerrainSet(listOf(tile(-1, -1) { 10 }, tile(0, 0) { 20 }))
        assertEquals(10.0, set.nearest(-0.5, -0.5)!!, 1e-9)
        assertEquals(20.0, set.nearest(0.5, 0.5)!!, 1e-9)
        assertNull(set.nearest(0.5, -0.5))
        // a point exactly on the shared edge (equator / prime meridian) reads whichever tile exists
        assertEquals(10.0, TerrainSet(listOf(tile(-1, -1) { 10 })).nearest(0.0, 0.0)!!, 1e-9)
        assertEquals(10.0, TerrainSet(listOf(tile(-1, -1) { 10 })).elevation(-0.5, -0.5)!!, 1e-9)
        // Cape Town: 33.9° S, 18.4° E sits in tile S34E018, and its corner samples sit on the tile edges
        val capeTown = tile(-34, 18) { (it / 9 * 10 + it % 9).toShort() }
        val s = TerrainSet(listOf(capeTown))
        assertEquals(0.0, s.elevation(-33.0, 18.0)!!, 1e-9)           // north-west corner: row 0, column 0
        assertEquals(8 * 10 + 8.0, s.elevation(-34.0, 19.0)!!, 1e-9)  // south-east corner: last row, last column
        assertEquals(setOf(-34 to 18), Terrain.tilesFor(-33.9, 18.4, 1_000.0).toSet())
        assertEquals("S34E018", capeTown.name)
    }

    @Test fun hgtFilesOfTheWrongLengthAreRefused() {
        val whole = Terrain.toHgt(TerrainTile(37, -122, 1201, ShortArray(1201 * 1201)))
        for (bad in listOf(whole.copyOf(whole.size - 2), whole + byteArrayOf(0, 0), ByteArray(0), ByteArray(8), ByteArray(1000 * 1000 * 2))) {
            val e = assertFailsWith<IllegalArgumentException> { Terrain.fromHgt(bad, 37, -122) }
            assertTrue(e.message!!.contains("hgt"), e.message)
        }
        assertEquals(1201, Terrain.fromHgt(whole, 37, -122).size)
    }

    @Test fun downsamplingKeepsFlatGroundFlatAtAnySize() {
        for (dst in listOf(2, 3, 5, 9, 13)) {
            val flat = Terrain.downsample(tile(37, -122, 25) { 7 }, dst)
            assertEquals(dst, flat.size)
            assertTrue(flat.data.all { it.toInt() == 7 }, "size $dst")
        }
        // all void stays void, and a tile of the wanted size comes back as it is
        assertTrue(Terrain.downsample(tile(37, -122, 9) { Terrain.VOID }, 5).data.all { it == Terrain.VOID })
        val same = tile(37, -122, 9)
        assertTrue(Terrain.downsample(same, 9) === same)
    }

    @Test fun downsamplingARampStaysInOrderAndInsideItsRange() {
        // west-to-east ramp 0..24: the output never leaves 0..24 and never decreases along a row
        val ramp = tile(37, -122, 25) { (it % 25).toShort() }
        val ds = Terrain.downsample(ramp, 9)
        for (r in 0 until 9) for (c in 0 until 9) {
            val v = ds.sample(r, c).toInt()
            assertTrue(v in 0..24, "$v")
            if (c > 0) assertTrue(v >= ds.sample(r, c - 1).toInt(), "row $r column $c")
        }
        assertTrue(ds.sample(0, 0) < ds.sample(0, 8))   // low in the west, high in the east
    }
}
