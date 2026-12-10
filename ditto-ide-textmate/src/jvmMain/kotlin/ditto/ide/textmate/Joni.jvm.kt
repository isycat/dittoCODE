package ditto.ide.textmate

import org.jcodings.specific.UTF8Encoding
import org.joni.Option
import org.joni.Regex
import org.joni.Syntax
import org.joni.WarnCallback
import org.joni.exception.JOniException

actual class JoniExpression internal constructor(internal val regex: Regex)

actual object Joni {
    actual fun compile(source: String): JoniExpression? = try {
        val bytes = source.toByteArray(Charsets.UTF_8)
        JoniExpression(Regex(bytes, 0, bytes.size, Option.CAPTURE_GROUP, UTF8Encoding.INSTANCE, Syntax.DEFAULT, WarnCallback.NONE))
    } catch (_: JOniException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    actual fun search(expression: JoniExpression, bytes: ByteArray, start: Int, range: Int): IntArray? {
        val matcher = expression.regex.matcher(bytes, 0, bytes.size)
        val at = try {
            matcher.search(start, range, Option.NONE)
        } catch (_: JOniException) {
            -1
        }
        if (at < 0) return null
        val region = matcher.eagerRegion ?: return intArrayOf(at, matcher.end)
        return IntArray(region.numRegs * 2) { if (it % 2 == 0) region.getBeg(it / 2) else region.getEnd(it / 2) }
    }
}

internal actual fun identityHash(value: Any): Int = System.identityHashCode(value)
