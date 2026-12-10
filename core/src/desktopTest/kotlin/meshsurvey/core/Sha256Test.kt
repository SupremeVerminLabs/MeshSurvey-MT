package meshsurvey.core

import meshsurvey.core.util.Sha256
import meshsurvey.core.util.toHex
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The one common-code SHA-256 / HMAC-SHA256 against the JDK's, over every length around the block boundaries. */
class Sha256Test {
    private fun bytes(n: Int, seed: Int) = ByteArray(n).also { Random(seed).nextBytes(it) }

    @Test fun digestMatchesTheJdkForEveryLengthFromZeroTo300AndSomeBigOnes() {
        val jdk = MessageDigest.getInstance("SHA-256")
        for (n in (0..300) + listOf(1000, 4096, 65_537)) {
            val b = bytes(n, n)
            assertContentEquals(jdk.digest(b), Sha256.digest(b), "length $n")
            assertEquals(jdk.digest(b).toHex(), Sha256.hex(b), "length $n")
        }
    }

    @Test fun hmacMatchesTheJdkForShortExactAndLongKeys() {
        for (keyLen in listOf(1, 32, 63, 64, 65, 100)) for (msgLen in listOf(0, 5, 64, 200)) {
            val key = bytes(keyLen, keyLen + 7); val msg = bytes(msgLen, msgLen + 13)
            val mac = Mac.getInstance("HmacSHA256").also { it.init(SecretKeySpec(key, "HmacSHA256")) }
            assertContentEquals(mac.doFinal(msg), Sha256.hmac(key, msg), "key $keyLen message $msgLen")
        }
    }
}
