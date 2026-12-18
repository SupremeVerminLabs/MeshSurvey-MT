package meshsurvey.ui.network

import kotlin.math.roundToInt

/**
 * A small animated GIF writer in plain Kotlin, so clips save the same way on Android and Windows with no extra library.
 * One shared 256-colour palette (median cut over sample frames) keeps colours steady from frame to frame; the clip loops forever.
 * Pixels are 0xAARRGGBB, row by row; alpha is ignored (the pictures are opaque).
 */
object Gif {
    /** Per-frame delays in hundredths of a second that add up to the real length, e.g. 15 fps gives 7, 7, 6, 7, 7, 6... */
    fun delays(frames: Int, fps: Int): IntArray =
        IntArray(frames) { i -> (100.0 * (i + 1) / fps).roundToInt() - (100.0 * i / fps).roundToInt() }

    /** A 256-entry 0xRRGGBB palette for [samples] (whole frames), by median cut on a 5-bit-per-channel histogram. */
    fun palette(samples: List<IntArray>): IntArray {
        val count = IntArray(BINS)
        val sum = LongArray(BINS * 3)
        for (px in samples) for (c in px) {
            val bin = bin(c)
            count[bin]++
            sum[bin * 3] += ((c shr 16) and 0xff).toLong(); sum[bin * 3 + 1] += ((c shr 8) and 0xff).toLong(); sum[bin * 3 + 2] += (c and 0xff).toLong()
        }
        val bins = (0 until BINS).filter { count[it] > 0 }.toIntArray()
        if (bins.isEmpty()) return IntArray(256)
        // Boxes are ranges of [bins]; split the one with the most pixels times its widest side until there are 256.
        data class Box(val from: Int, val to: Int) // to is exclusive
        fun channel(b: Int, ch: Int) = when (ch) { 0 -> b shr 10; 1 -> (b shr 5) and 31; else -> b and 31 }
        fun spread(box: Box): Pair<Int, Int> {
            var best = 0; var widest = -1
            for (ch in 0..2) {
                var lo = 31; var hi = 0
                for (i in box.from until box.to) { val v = channel(bins[i], ch); if (v < lo) lo = v; if (v > hi) hi = v }
                if (hi - lo > widest) { widest = hi - lo; best = ch }
            }
            return best to widest
        }
        fun weight(box: Box): Long { var n = 0L; for (i in box.from until box.to) n += count[bins[i]]; return n }
        val boxes = ArrayList<Box>().apply { add(Box(0, bins.size)) }
        while (boxes.size < 256) {
            var pick = -1; var score = 0L
            for ((k, b) in boxes.withIndex()) {
                if (b.to - b.from < 2) continue
                val s = weight(b) * (spread(b).second + 1)
                if (s > score) { score = s; pick = k }
            }
            if (pick < 0) break
            val b = boxes[pick]
            val ch = spread(b).first
            val sorted = (b.from until b.to).map { bins[it] }.sortedBy { channel(it, ch) }
            for ((j, v) in sorted.withIndex()) bins[b.from + j] = v
            val half = weight(b) / 2
            var acc = 0L; var cut = b.from + 1
            for (i in b.from until b.to - 1) { acc += count[bins[i]]; cut = i + 1; if (acc >= half) break }
            boxes[pick] = Box(b.from, cut); boxes += Box(cut, b.to)
        }
        val out = IntArray(256)
        for ((k, b) in boxes.withIndex()) {
            var n = 0L; var r = 0L; var g = 0L; var bl = 0L
            for (i in b.from until b.to) { val x = bins[i]; n += count[x]; r += sum[x * 3]; g += sum[x * 3 + 1]; bl += sum[x * 3 + 2] }
            out[k] = (((r + n / 2) / n).toInt() shl 16) or (((g + n / 2) / n).toInt() shl 8) or ((bl + n / 2) / n).toInt()
        }
        return out
    }

    internal const val BINS = 32768
    internal fun bin(c: Int) = (((c shr 19) and 31) shl 10) or (((c shr 11) and 31) shl 5) or ((c shr 3) and 31)
}

/** Writes one GIF: give it frames of [width] × [height] pixels in order, then [finish]. */
class GifWriter(val width: Int, val height: Int, private val palette: IntArray) {
    init { require(palette.size == 256) { "palette needs 256 colours" }; require(width in 1..65535 && height in 1..65535) }
    private val out = Bytes()
    private val lookup = IntArray(Gif.BINS) { -1 }
    private val indices = ByteArray(width * height)
    private val lzw = Lzw(out)
    var frames = 0
        private set

    init {
        out.ascii("GIF89a"); out.short(width); out.short(height)
        out.byte(0xF7); out.byte(0); out.byte(0) // global table of 256, 8-bit colour, background 0, square pixels
        for (c in palette) { out.byte((c shr 16) and 0xff); out.byte((c shr 8) and 0xff); out.byte(c and 0xff) }
        // Loop forever.
        out.byte(0x21); out.byte(0xFF); out.byte(11); out.ascii("NETSCAPE2.0"); out.byte(3); out.byte(1); out.short(0); out.byte(0)
    }

    /** The palette index a pixel is written as (nearest palette colour to its 5-bit bin). */
    fun indexOf(argb: Int): Int {
        val bin = Gif.bin(argb)
        val hit = lookup[bin]
        if (hit >= 0) return hit
        val r = ((bin shr 10) shl 3) or 4; val g = (((bin shr 5) and 31) shl 3) or 4; val b = ((bin and 31) shl 3) or 4
        var best = 0; var dist = Int.MAX_VALUE
        for (i in 0 until 256) {
            val c = palette[i]
            val dr = ((c shr 16) and 0xff) - r; val dg = ((c shr 8) and 0xff) - g; val db = (c and 0xff) - b
            val d = 3 * dr * dr + 4 * dg * dg + 2 * db * db
            if (d < dist) { dist = d; best = i }
        }
        lookup[bin] = best
        return best
    }

    fun frame(argb: IntArray, delayCs: Int) {
        require(argb.size == width * height) { "frame is ${argb.size} pixels, expected ${width * height}" }
        for (i in argb.indices) indices[i] = indexOf(argb[i]).toByte()
        // Graphic control: leave the frame in place, no transparency, this delay.
        out.byte(0x21); out.byte(0xF9); out.byte(4); out.byte(0x04); out.short(delayCs.coerceIn(2, 65535)); out.byte(0); out.byte(0)
        out.byte(0x2C); out.short(0); out.short(0); out.short(width); out.short(height); out.byte(0)
        lzw.encode(indices)
        frames++
    }

    fun finish(): ByteArray { out.byte(0x3B); return out.toByteArray() }
}

/** Growable byte buffer (commonMain has no java.io). */
internal class Bytes {
    private var buf = ByteArray(1 shl 16)
    var size = 0
        private set
    private fun room(n: Int) { if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n)) }
    fun byte(b: Int) { room(1); buf[size++] = b.toByte() }
    fun bytes(src: ByteArray, from: Int, len: Int) { room(len); src.copyInto(buf, size, from, from + len); size += len }
    fun short(v: Int) { byte(v and 0xff); byte((v shr 8) and 0xff) }
    fun ascii(s: String) { for (ch in s) byte(ch.code) }
    fun toByteArray() = buf.copyOf(size)
}

/** GIF's variable-length LZW for 8-bit indices (after Poskanzer's compress, as used by most GIF encoders), in 255-byte blocks. */
private class Lzw(private val out: Bytes) {
    private val hashKeys = IntArray(HSIZE)
    private val hashCodes = IntArray(HSIZE)
    private val block = ByteArray(255)
    private var blockLen = 0
    private var acc = 0
    private var accBits = 0
    private var bits = 9
    private var maxCode = (1 shl 9) - 1
    private var free = EOI + 1

    fun encode(px: ByteArray) {
        out.byte(8)
        acc = 0; accBits = 0; blockLen = 0
        reset()
        emit(CLEAR)
        var ent = px[0].toInt() and 0xff
        var i = 1
        outer@ while (i < px.size) {
            val c = px[i++].toInt() and 0xff
            val key = (c shl 12) + ent
            var h = (c shl 4) xor ent
            if (hashKeys[h] == key) { ent = hashCodes[h]; continue }
            if (hashKeys[h] >= 0) {
                val step = if (h == 0) 1 else HSIZE - h
                while (true) {
                    h -= step; if (h < 0) h += HSIZE
                    if (hashKeys[h] == key) { ent = hashCodes[h]; continue@outer }
                    if (hashKeys[h] < 0) break
                }
            }
            emit(ent)
            ent = c
            if (free < 4096) { hashCodes[h] = free++; hashKeys[h] = key }
            else { emit(CLEAR); reset() }
        }
        emit(ent)
        emit(EOI)
        while (accBits > 0) { push(acc and 0xff); acc = acc ushr 8; accBits = (accBits - 8).coerceAtLeast(0) }
        flush()
        out.byte(0)
    }

    private fun reset() { hashKeys.fill(-1); free = EOI + 1; bits = 9; maxCode = (1 shl 9) - 1 }

    /**
     * Writes [code] at the current width, then widens the codes once the table has outgrown them (the decoder's view). A clear
     * code goes out at the old width; [reset] then drops back to 9 bits.
     */
    private fun emit(code: Int) {
        acc = acc or (code shl accBits)
        accBits += bits
        while (accBits >= 8) { push(acc and 0xff); acc = acc ushr 8; accBits -= 8 }
        if (free > maxCode) {
            bits++
            maxCode = if (bits == 12) 4096 else (1 shl bits) - 1
        }
    }

    private fun push(b: Int) { block[blockLen++] = b.toByte(); if (blockLen == 255) flush() }
    private fun flush() { if (blockLen > 0) { out.byte(blockLen); out.bytes(block, 0, blockLen); blockLen = 0 } }

    companion object {
        const val HSIZE = 5003
        const val CLEAR = 256
        const val EOI = 257
    }
}
