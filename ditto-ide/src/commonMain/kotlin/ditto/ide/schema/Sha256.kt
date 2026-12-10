package ditto.ide.schema

import kotlin.math.cbrt
import kotlin.math.floor
import kotlin.math.sqrt

/** The SHA-256 digest of [bytes], as 64 lower-case hexadecimal digits (FIPS 180-4). */
internal fun sha256Hex(bytes: ByteArray): String {
    val hash = START
    val length = bytes.size
    // The message, a one bit, zeros, and its length in bits as 64 bits, to a whole number of 64-byte blocks.
    val padded = ByteArray(((length + 8) / 64 + 1) * 64)
    bytes.copyInto(padded)
    padded[length] = 0x80.toByte()
    val bits = length.toLong() * 8
    for (i in 0 until 8) padded[padded.size - 1 - i] = (bits ushr (8 * i)).toByte()
    val w = IntArray(64)
    for (block in 0 until padded.size / 64) {
        for (t in 0 until 16) {
            val at = block * 64 + t * 4
            w[t] = (padded[at].toInt() and 0xff shl 24) or (padded[at + 1].toInt() and 0xff shl 16) or (padded[at + 2].toInt() and 0xff shl 8) or (padded[at + 3].toInt() and 0xff)
        }
        for (t in 16 until 64) {
            val s0 = w[t - 15].rotateRight(7) xor w[t - 15].rotateRight(18) xor (w[t - 15] ushr 3)
            val s1 = w[t - 2].rotateRight(17) xor w[t - 2].rotateRight(19) xor (w[t - 2] ushr 10)
            w[t] = w[t - 16] + s0 + w[t - 7] + s1
        }
        var a = hash[0]; var b = hash[1]; var c = hash[2]; var d = hash[3]
        var e = hash[4]; var f = hash[5]; var g = hash[6]; var h = hash[7]
        for (t in 0 until 64) {
            val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
            val choice = (e and f) xor (e.inv() and g)
            val t1 = h + s1 + choice + K[t] + w[t]
            val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
            val majority = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + majority
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        hash[0] += a; hash[1] += b; hash[2] += c; hash[3] += d; hash[4] += e; hash[5] += f; hash[6] += g; hash[7] += h
    }
    return hash.joinToString("") { it.toUInt().toString(16).padStart(8, '0') }
}

// The first 32 bits of the fractional parts of the cube roots (round constants) and square roots (start) of the first primes.
private val PRIMES: IntArray = IntArray(64).also { primes ->
    var count = 0
    var n = 2
    while (count < primes.size) {
        if ((2 until n).none { n % it == 0 }) primes[count++] = n
        n++
    }
}

private fun fraction(x: Double): Int = ((x - floor(x)) * 4294967296.0).toLong().toInt()

private val K: IntArray = IntArray(64) { fraction(cbrt(PRIMES[it].toDouble())) }

private val START: IntArray get() = IntArray(8) { fraction(sqrt(PRIMES[it].toDouble())) }
