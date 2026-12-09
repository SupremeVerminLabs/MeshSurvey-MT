package meshsurvey.core.radio

/**
 * AES-128 decryption (FIPS-197), used only to check that a MeshCore #wardriving echo is our own ping. MeshCore encrypts group
 * messages with AES-128 in ECB mode (mandated by its protocol). Common code, so it also runs on iOS without platform crypto.
 */
class Aes128(key: ByteArray) {
    init { require(key.size == 16) { "AES-128 key must be 16 bytes" } }
    private val rk = expand(key)

    fun decryptEcb(data: ByteArray): ByteArray {
        require(data.size % 16 == 0) { "ECB data must be whole 16-byte blocks" }
        val out = ByteArray(data.size)
        for (o in data.indices step 16) decryptBlock(data.copyOfRange(o, o + 16)).copyInto(out, o)
        return out
    }

    fun decryptBlock(block: ByteArray): ByteArray {
        val s = IntArray(16) { block[it].toInt() and 0xff }
        addRoundKey(s, 10)
        for (round in 9 downTo 1) { invShiftRows(s); invSubBytes(s); addRoundKey(s, round); invMixColumns(s) }
        invShiftRows(s); invSubBytes(s); addRoundKey(s, 0)
        return ByteArray(16) { s[it].toByte() }
    }

    private fun addRoundKey(s: IntArray, round: Int) { for (i in 0 until 16) s[i] = s[i] xor rk[round * 16 + i] }
    private fun invSubBytes(s: IntArray) { for (i in 0 until 16) s[i] = INV_SBOX[s[i]] }

    /** State is column-major: index = row + 4 * column. Row r was rotated left by r, so rotate right by r. */
    private fun invShiftRows(s: IntArray) {
        for (r in 1..3) {
            val row = IntArray(4) { s[r + 4 * it] }
            for (c in 0 until 4) s[r + 4 * ((c + r) % 4)] = row[c]
        }
    }

    private fun invMixColumns(s: IntArray) {
        for (c in 0 until 4) {
            val a0 = s[4 * c]; val a1 = s[4 * c + 1]; val a2 = s[4 * c + 2]; val a3 = s[4 * c + 3]
            s[4 * c] = mul(a0, 14) xor mul(a1, 11) xor mul(a2, 13) xor mul(a3, 9)
            s[4 * c + 1] = mul(a0, 9) xor mul(a1, 14) xor mul(a2, 11) xor mul(a3, 13)
            s[4 * c + 2] = mul(a0, 13) xor mul(a1, 9) xor mul(a2, 14) xor mul(a3, 11)
            s[4 * c + 3] = mul(a0, 11) xor mul(a1, 13) xor mul(a2, 9) xor mul(a3, 14)
        }
    }

    companion object {
        private val SBOX = IntArray(256)
        private val INV_SBOX = IntArray(256)

        init {
            // Build the S-box from its definition (multiplicative inverse in GF(2^8) followed by the affine transform).
            var p = 1; var q = 1
            do {
                p = (p xor (p shl 1) xor (if (p and 0x80 != 0) 0x1b else 0)) and 0xff
                q = (q xor (q shl 1)) and 0xff; q = (q xor (q shl 2)) and 0xff; q = (q xor (q shl 4)) and 0xff
                if (q and 0x80 != 0) q = q xor 0x09
                val x = q xor rotl(q, 1) xor rotl(q, 2) xor rotl(q, 3) xor rotl(q, 4) xor 0x63
                SBOX[p] = x and 0xff
            } while (p != 1)
            SBOX[0] = 0x63
            for (i in 0 until 256) INV_SBOX[SBOX[i]] = i
        }

        private fun rotl(x: Int, n: Int) = ((x shl n) or (x ushr (8 - n))) and 0xff

        private fun mul(a: Int, b: Int): Int {
            var x = a; var y = b; var r = 0
            while (y != 0) {
                if (y and 1 != 0) r = r xor x
                x = x shl 1; if (x and 0x100 != 0) x = x xor 0x11b
                y = y ushr 1
            }
            return r
        }

        private fun expand(key: ByteArray): IntArray {
            val w = IntArray(176)
            for (i in 0 until 16) w[i] = key[i].toInt() and 0xff
            var rcon = 1
            for (i in 4 until 44) {
                var t0 = w[4 * (i - 1)]; var t1 = w[4 * (i - 1) + 1]; var t2 = w[4 * (i - 1) + 2]; var t3 = w[4 * (i - 1) + 3]
                if (i % 4 == 0) {
                    val tmp = t0
                    t0 = SBOX[t1] xor rcon; t1 = SBOX[t2]; t2 = SBOX[t3]; t3 = SBOX[tmp]
                    rcon = mul(rcon, 2)
                }
                w[4 * i] = w[4 * (i - 4)] xor t0; w[4 * i + 1] = w[4 * (i - 4) + 1] xor t1
                w[4 * i + 2] = w[4 * (i - 4) + 2] xor t2; w[4 * i + 3] = w[4 * (i - 4) + 3] xor t3
            }
            return w
        }
    }
}
