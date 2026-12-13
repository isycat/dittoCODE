package ditto.ide.schema

import java.math.BigDecimal
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The common code that stands where Java's classes stood (decimal numbers, URIs, SHA-256, globs) answers as they do:
 * what the JSON Schema checks read was made on the JVM, and the same code runs natively.
 */
class JavaEquivalenceTest {
    private fun numbers(random: Random): String {
        val sign = listOf("", "-", "+").random(random)
        val whole = if (random.nextInt(8) == 0) "" else random.nextInt(0, 100000).toString()
        val fraction = if (random.nextBoolean()) "" else "." + (1..random.nextInt(0, 6)).joinToString("") { random.nextInt(10).toString() }
        val exponent = if (random.nextInt(4) == 0) listOf("e", "E").random(random) + listOf("", "+", "-").random(random) + random.nextInt(0, 12) else ""
        return sign + whole + fraction + exponent
    }

    @Test
    fun decimalsReadOrderAndDivideAsBigDecimalDoes() {
        val random = Random(7)
        val texts = (1..3000).map { numbers(random) } + listOf("0", "0.0", "-0", "1e400", "1e-400", "0.1", "0.3", "0.123456789", "1e308", "4.5", "3.0", "75", "0.0075", "1E+2", "100", ".5", "5.")
        for (text in texts) {
            val java = text.toBigDecimalOrNull()
            val own = Decimal.parseOrNull(text)
            if (java == null) {
                assertNull(own, "reads $text")
                continue
            }
            assertNotNull(own, "reads $text")
            assertEquals(java.signum(), own.signum(), text)
            assertEquals(java.signum() == 0 || java.stripTrailingZeros().scale() <= 0, own.isWhole(), "whole $text")
            assertEquals(java.toPlainString(), own.toPlainString(), "plain $text")
            if (java.abs() < BigDecimal("1e18")) assertEquals(runCatching { java.toBigIntegerExact().toLong() }.getOrNull() ?: java.toLong(), own.toLong(), "long $text")
        }
        for (i in 0 until 4000) {
            val a = texts.random(random)
            val b = texts.random(random)
            val x = a.toBigDecimalOrNull()
            val y = b.toBigDecimalOrNull()
            if (x == null || y == null) continue
            val p = Decimal.parseOrNull(a)!!
            val q = Decimal.parseOrNull(b)!!
            assertEquals(x.compareTo(y).coerceIn(-1, 1), p.compareTo(q).coerceIn(-1, 1), "$a <=> $b")
            if (y.signum() != 0 && x.scale() < 200 && y.scale() < 200 && x.precision() - x.scale() < 200 && y.precision() - y.scale() < 200) {
                assertEquals(x.remainder(y).signum() == 0, p.isMultipleOf(q), "$a % $b")
            }
        }
    }

    @Test
    fun doublesRoundAsTheStatusBarsAlwaysDid() {
        val random = Random(11)
        val values = (1..3000).map { listOf(random.nextDouble(), random.nextDouble() * 1e6, -random.nextDouble() * 1e-3, random.nextInt(100000) / 100.0, random.nextDouble() * 1e20, random.nextInt(1000) / 8.0).random(random) } +
            listOf(0.1, 0.3, 1.0000000000005, 2.5, 123456789012.5, 4.9E-324, Double.MAX_VALUE, 1e-7, 0.000123456789012345)
        for (value in values) {
            assertEquals(BigDecimal(value).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString(), Decimal.ofDouble(value).rounded(12).stripped().toPlainString(), "$value")
        }
    }

    @Test
    fun longDividendsDivideAsBigDecimalDoes() {
        val digits = "12345678901234567890123456789012345678901234567890"
        for (divisor in listOf("123456789012345678", "1234567890123456789012345678901234567890", "5", "25", "0.5")) {
            for (dividend in listOf(digits, digits + "0", "2469135780246913578024691357802469135780246913578", "0.0000000000000000000000000001")) {
                assertEquals(BigDecimal(dividend).remainder(BigDecimal(divisor)).signum() == 0, Decimal.parseOrNull(dividend)!!.isMultipleOf(Decimal.parseOrNull(divisor)!!), "$dividend % $divisor")
            }
        }
    }

    private val uris = listOf(
        "https://example.com/schema.json", "https://example.com/a/b/../c/./d.json#/definitions/x", "HTTP://Example.COM/Path", "urn:example:schema", "urn:example:schema#frag",
        "file:///C:/dir/file.json", "file:///home/user/a%20b.json", "mailto:a@b.c", "#/definitions/a", "#", "other.json", "../up.json", "./here.json", "/root.json", "//host/path",
        "a/b/c", "a:b", "http://[::1]:8080/x", "http://[", "http://a b/", "http://a/b c", "http://a/{x}", "http://a/b|c", "%zz", "http://a/%2", "http://a/%41%e2%82%ac", "", "http://", "x?q=1#f", "?q=1",
        "http://a/b?x=1&y=2#top", "http://a/b#c#d", "1http://x", "ht tp://x", ":x", "http:", "http://a/[x]", "https://json-schema.org/draft/2020-12/schema", "tag:example.com,2020:a",
    )

    private fun parse(text: String): Pair<URI?, SchemaUri?> = runCatching { URI(text) }.getOrNull() to runCatching { SchemaUri(text) }.getOrNull()

    @Test
    fun urisAreReadOrRefusedAsJavaDoes() {
        for (text in uris) {
            val (java, own) = parse(text)
            assertEquals(java == null, own == null, "reads $text")
            if (java == null || own == null) continue
            assertEquals(java.toString(), own.toString(), text)
            assertEquals(java.scheme, own.scheme, "scheme $text")
            assertEquals(java.isAbsolute, own.isAbsolute, "absolute $text")
            assertEquals(java.isOpaque, own.isOpaque, "opaque $text")
            assertEquals(java.rawFragment, own.rawFragment, "raw fragment $text")
            assertEquals(java.fragment, own.fragment, "fragment $text")
            assertEquals(java.rawSchemeSpecificPart, own.rawSchemeSpecificPart, "raw ssp $text")
            assertEquals(java.schemeSpecificPart, own.schemeSpecificPart, "ssp $text")
        }
    }

    @Test
    fun urisResolveAsJavaDoes() {
        for (base in uris) for (ref in uris) {
            val (jb, ob) = parse(base)
            val (jr, or) = parse(ref)
            if (jb == null || jr == null || ob == null || or == null) continue
            val java = jb.resolve(jr)
            val own = ob.resolve(or)
            assertEquals(java.toString(), own.toString(), "$base + $ref")
        }
    }

    @Test
    fun urisAreEqualAsJavaSaysAndOtherwiseNot() {
        val equal = listOf("HTTP://EXAMPLE.com/a%2fb" to "http://example.com/a%2Fb", "urn:X:y#a%3a" to "URN:X:y#a%3A")
        for ((a, b) in equal) {
            assertEquals(URI(a), URI(b), "Java: $a")
            assertEquals(SchemaUri(a), SchemaUri(b), a)
            assertEquals(SchemaUri(a).hashCode(), SchemaUri(b).hashCode(), a)
        }
        assertFalse(SchemaUri("http://example.com/a") == SchemaUri("http://example.com/A"))
        assertEquals("http://example.com/a", SchemaUri("http://example.com/a#x").withoutFragment().toString())
        assertEquals("urn:x:y#a", SchemaUri("urn:x:y").withFragment("a").toString())
    }

    @Test
    fun fileUrisNameTheFilesJavaDoes() {
        for (path in listOf("/home/user/a b/c.json", "/tmp/x", "/a/é/ü.toml")) {
            val java = Path.of(path).toUri()
            assertEquals(Path.of(java).toString().replace('\\', '/'), SchemaUri(java.toString()).filePath()?.text, path)
        }
        assertEquals("C:/dir/file.json", SchemaUri("file:///C:/dir/file.json").filePath()?.text)
        assertNull(SchemaUri("https://x/y").filePath())
        assertEquals("file:///home/user/a%20b.json", fileUri(toolkit.files.FilePath.of("/home/user/a b.json")).toString())
    }

    @Test
    fun sha256IsJavas() {
        val digest = MessageDigest.getInstance("SHA-256")
        val random = Random(3)
        for (size in (0..130) + listOf(1000, 4095, 4096, 65537)) {
            val bytes = random.nextBytes(size)
            assertEquals(digest.digest(bytes).joinToString("") { "%02x".format(it) }, sha256Hex(bytes), "$size bytes")
        }
    }

    @Test
    fun globsMatchAsJavasPathMatcher() {
        val globs = listOf("**/*.toml", "**/Cargo.toml", "**/{a,b}.toml", "**/[ab]?.toml", "**/[!a]*.toml", "**/x/**/y", "**/*", "**/a*b", "**/.cargo/config", "**/a\\*b", "**/file.{json,y{a}ml}x".replace("{a}", "a"))
        val paths = listOf("/home/u/Cargo.toml", "/a.toml", "/x/y", "/x/a/b/y", "/r/ab", "/r/a.b", "/r/bz.toml", "/r/az.toml", "/home/u/.cargo/config", "/r/a*b", "/r/file.jsonx", "/r/file.yamlx", "/r/a/b.toml", "/r/b.toml", "/r/aa.toml")
        for (glob in globs) {
            val java = runCatching { FileSystems.getDefault().getPathMatcher("glob:$glob") }.getOrNull()
            val own = runCatching { globRegex(glob) }.getOrNull()
            if (java == null) continue
            assertNotNull(own, glob)
            // A path the system cannot name (Windows: '*') has no Java answer to compare with.
            for (path in paths) {
                val named = runCatching { Path.of(path) }.getOrNull() ?: continue
                assertEquals(java.matches(named), own.matches(path), "$glob on $path")
            }
        }
        assertTrue(runCatching { globRegex("[a") }.isFailure)
    }
}
