@file:Suppress("PackageDirectoryMismatch")
package kotlin.test
// Minimal kotlin.test facade over JUnit 4, for local verification only.
// Real Gradle builds use the official kotlin-test artifact.
typealias Test = org.junit.Test
typealias BeforeTest = org.junit.Before
typealias AfterTest = org.junit.After
fun <T> assertEquals(expected: T, actual: T, message: String? = null) = org.junit.Assert.assertEquals(message, expected, actual)
fun assertNotEquals(illegal: Any?, actual: Any?, message: String? = null) = org.junit.Assert.assertNotEquals(message, illegal, actual)
fun assertTrue(actual: Boolean, message: String? = null) = org.junit.Assert.assertTrue(message, actual)
fun assertFalse(actual: Boolean, message: String? = null) = org.junit.Assert.assertFalse(message, actual)
@OptIn(kotlin.contracts.ExperimentalContracts::class)
fun <T : Any> assertNotNull(actual: T?, message: String? = null): T {
    kotlin.contracts.contract { returns() implies (actual != null) }
    org.junit.Assert.assertNotNull(message, actual); return actual!!
}
fun assertNull(actual: Any?, message: String? = null) = org.junit.Assert.assertNull(message, actual)
fun fail(message: String? = null): Nothing { org.junit.Assert.fail(message); throw AssertionError(message) }
inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit): T {
    try { block() } catch (e: Throwable) { if (e is T) return e; throw AssertionError("expected ${T::class.simpleName}, got $e") }
    throw AssertionError("expected ${T::class.simpleName} to be thrown")
}
fun assertEquals(expected: Double, actual: Double, absoluteTolerance: Double, message: String? = null) =
    org.junit.Assert.assertEquals(message, expected, actual, absoluteTolerance)
@OptIn(kotlin.contracts.ExperimentalContracts::class)
inline fun <reified T> assertIs(value: Any?, message: String? = null): T {
    kotlin.contracts.contract { returns() implies (value is T) }
    if (value !is T) throw AssertionError(message ?: "expected ${T::class.simpleName}, got $value")
    return value
}
fun assertContentEquals(expected: ByteArray?, actual: ByteArray?, message: String? = null) =
    org.junit.Assert.assertArrayEquals(message, expected, actual)
fun assertContentEquals(expected: IntArray?, actual: IntArray?, message: String? = null) =
    org.junit.Assert.assertArrayEquals(message, expected, actual)
fun assertContentEquals(expected: FloatArray?, actual: FloatArray?, message: String? = null) =
    org.junit.Assert.assertArrayEquals(message, expected, actual, 0f)
fun <T> assertContentEquals(expected: Iterable<T>?, actual: Iterable<T>?, message: String? = null) =
    org.junit.Assert.assertEquals(message, expected?.toList(), actual?.toList())
fun <T> assertContentEquals(expected: Array<T>?, actual: Array<T>?, message: String? = null) =
    org.junit.Assert.assertArrayEquals(message, expected, actual)
fun assertContentEquals(expected: DoubleArray?, actual: DoubleArray?, message: String? = null) =
    org.junit.Assert.assertArrayEquals(message, expected, actual, 0.0)
fun assertContentEquals(expected: LongArray?, actual: LongArray?, message: String? = null) =
    org.junit.Assert.assertArrayEquals(message, expected, actual)
