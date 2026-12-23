package meshsurvey.core.hardware

/**
 * Decoders for glTF's EXT_meshopt_compression buffer views (meshoptimizer's vertex codec version 0 and index codec
 * versions 0 and 1), as the extension's specification describes them. Only the parts a model needs are here: ATTRIBUTES
 * and TRIANGLES modes with no filter. Anything else is refused with a plain message rather than read wrongly.
 */
internal object Meshopt {
    /** Decodes one compressed buffer view into [count] elements of [stride] bytes. */
    fun decode(src: ByteArray, offset: Int, length: Int, count: Int, stride: Int, mode: String, filter: String?): ByteArray {
        if (offset < 0 || length < 0 || offset.toLong() + length > src.size) throw GlbException("A compressed buffer view runs past the end of the data.")
        if (filter != null && filter != "NONE") throw GlbException("Compressed data with the $filter filter isn't read yet.")
        val data = src.copyOfRange(offset, offset + length)
        return when (mode) {
            "ATTRIBUTES" -> vertices(data, count, stride)
            "TRIANGLES" -> triangles(data, count, stride)
            else -> throw GlbException("Compressed $mode data isn't read yet.")
        }
    }

    // ---- vertex codec, version 0 ----

    fun vertices(data: ByteArray, count: Int, size: Int): ByteArray {
        if (size <= 0 || size > 256 || size % 4 != 0) throw GlbException("Compressed vertices have an unusable size of $size bytes.")
        if (data.isEmpty() || (data[0].toInt() and 0xF0) != 0xA0) throw GlbException("Compressed vertex data has an unknown header.")
        val version = data[0].toInt() and 0x0F
        if (version != 0) throw GlbException("Compressed vertex data version $version isn't read yet.")
        val tail = maxOf(size, 32)
        if (data.size < 1 + tail) throw GlbException("Compressed vertex data is too short.")
        val out = ByteArray(count * size)
        val last = ByteArray(size)
        data.copyInto(last, 0, data.size - size, data.size)
        val blockMax = minOf((8192 / size) and 15.inv(), 256)
        val buf = ByteArray(256)
        var p = 1
        val end = data.size - tail
        var start = 0
        while (start < count) {
            val block = minOf(blockMax, count - start)
            val aligned = (block + 15) and 15.inv()
            for (k in 0 until size) {
                p = bytes(data, p, end, buf, aligned)
                var prev = last[k].toInt()
                var o = start * size + k
                for (i in 0 until block) {
                    val z = buf[i].toInt() and 0xFF
                    val v = ((-(z and 1)) xor (z ushr 1)) + prev
                    out[o] = v.toByte(); prev = v; o += size
                }
                last[k] = prev.toByte()
            }
            start += block
        }
        return out
    }

    /** One run of [n] (a multiple of 16) bytes: a header of 2 bits per group of 16, then each group at 0, 2, 4 or 8 bits. */
    private fun bytes(data: ByteArray, at: Int, end: Int, out: ByteArray, n: Int): Int {
        val groups = n / 16
        val headerSize = (groups + 3) / 4
        if (at + headerSize > end) throw GlbException("Compressed vertex data is cut short.")
        var p = at + headerSize
        for (g in 0 until groups) {
            val bits = ((data[at + g / 4].toInt() and 0xFF) ushr ((g % 4) * 2)) and 3
            val o = g * 16
            when (bits) {
                0 -> out.fill(0, o, o + 16)
                1, 2 -> {
                    val w = if (bits == 1) 2 else 4
                    val packed = 16 * w / 8
                    if (p + packed > end) throw GlbException("Compressed vertex data is cut short.")
                    var extra = p + packed
                    val sentinel = (1 shl w) - 1
                    for (i in 0 until 16) {
                        val byte = data[p + i * w / 8].toInt() and 0xFF
                        val shift = 8 - w - (i * w) % 8
                        val v = (byte ushr shift) and sentinel
                        out[o + i] = if (v == sentinel) {
                            if (extra >= end) throw GlbException("Compressed vertex data is cut short.")
                            data[extra++]
                        } else v.toByte()
                    }
                    p = extra
                }
                else -> {
                    if (p + 16 > end) throw GlbException("Compressed vertex data is cut short.")
                    data.copyInto(out, o, p, p + 16); p += 16
                }
            }
        }
        return p
    }

    // ---- index codec (triangle lists), versions 0 and 1 ----

    fun triangles(data: ByteArray, count: Int, size: Int): ByteArray {
        if (size != 2 && size != 4) throw GlbException("Compressed indices must be 2 or 4 bytes, not $size.")
        if (count % 3 != 0) throw GlbException("Compressed triangle indices don't divide by three.")
        if (data.isEmpty() || (data[0].toInt() and 0xF0) != 0xE0) throw GlbException("Compressed index data has an unknown header.")
        val version = data[0].toInt() and 0x0F
        if (version > 1) throw GlbException("Compressed index data version $version isn't read yet.")
        val tris = count / 3
        if (data.size < 1 + tris + 16) throw GlbException("Compressed index data is too short.")
        val out = ByteArray(count * size)
        val table = data.size - 16
        val edges = IntArray(32) { -1 } // 16 entries of two vertices
        val verts = IntArray(16) { -1 }
        var eo = 0; var vo = 0
        var next = 0; var last = 0
        val fecmax = if (version >= 1) 13 else 15
        var p = 1 + tris
        val dataEnd = table

        fun write(i: Int, a: Int, b: Int, c: Int) {
            for ((j, v) in intArrayOf(a, b, c).withIndex()) {
                val o = (i + j) * size
                out[o] = v.toByte(); out[o + 1] = (v ushr 8).toByte()
                if (size == 4) { out[o + 2] = (v ushr 16).toByte(); out[o + 3] = (v ushr 24).toByte() }
            }
        }
        fun pushV(v: Int, cond: Boolean = true) { verts[vo] = v; if (cond) vo = (vo + 1) and 15 }
        fun pushE(a: Int, b: Int) { edges[eo * 2] = a; edges[eo * 2 + 1] = b; eo = (eo + 1) and 15 }
        fun index(): Int {
            if (p >= dataEnd) throw GlbException("Compressed index data is cut short.")
            var lead = data[p++].toInt() and 0xFF
            var v = lead and 127
            if (lead >= 128) {
                var shift = 7
                for (k in 0 until 4) {
                    if (p >= dataEnd) throw GlbException("Compressed index data is cut short.")
                    lead = data[p++].toInt() and 0xFF
                    v = v or ((lead and 127) shl shift); shift += 7
                    if (lead < 128) break
                }
            }
            last += (v ushr 1) xor -(v and 1)
            return last
        }

        for (t in 0 until tris) {
            val i = t * 3
            val code = data[1 + t].toInt() and 0xFF
            if (code < 0xF0) {
                val fe = code ushr 4
                val e = ((eo - 1 - fe) and 15) * 2
                val a = edges[e]; val b = edges[e + 1]
                val fec = code and 15
                val c: Int
                if (fec < fecmax) {
                    val cf = verts[(vo - 1 - fec) and 15]
                    c = if (fec == 0) next else cf
                    if (fec == 0) next++
                    pushV(c, fec == 0)
                } else {
                    c = if (fec != 15) { last += fec - (fec xor 3); last } else index()
                    pushV(c)
                }
                pushE(c, b); pushE(a, c)
                write(i, a, b, c)
            } else if (code < 0xFE) {
                val aux = data[table + (code and 15)].toInt() and 0xFF
                val feb = aux ushr 4; val fec = aux and 15
                val a = next++
                val bf = verts[(vo - feb) and 15]
                val b = if (feb == 0) next else bf
                if (feb == 0) next++
                val cf = verts[(vo - fec) and 15]
                val c = if (fec == 0) next else cf
                if (fec == 0) next++
                write(i, a, b, c)
                pushV(a); pushV(b, feb == 0); pushV(c, fec == 0)
                pushE(b, a); pushE(c, b); pushE(a, c)
            } else {
                if (p >= dataEnd) throw GlbException("Compressed index data is cut short.")
                val aux = data[p++].toInt() and 0xFF
                val fea = if (code == 0xFE) 0 else 15
                val feb = aux ushr 4; val fec = aux and 15
                if (aux == 0) next = 0
                var a = if (fea == 0) next++ else 0
                var b = if (feb == 0) next++ else verts[(vo - feb) and 15]
                var c = if (fec == 0) next++ else verts[(vo - fec) and 15]
                if (fea == 15) a = index()
                if (feb == 15) b = index()
                if (fec == 15) c = index()
                write(i, a, b, c)
                pushV(a); pushV(b, feb == 0 || feb == 15); pushV(c, fec == 0 || fec == 15)
                pushE(b, a); pushE(c, b); pushE(a, c)
            }
        }
        return out
    }
}
