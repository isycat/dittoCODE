package ditto.ide.code

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.dom.domEventOrNull
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.utf16CodePoint
import kotlinx.atomicfu.locks.ReentrantLock
import org.jetbrains.skia.shaper.IcuBidiRunIterator
import kotlin.time.TimeSource

private val started = TimeSource.Monotonic.markNow()

actual fun nanoTime(): Long = started.elapsedNow().inWholeNanoseconds

actual fun isIdentifierPart(c: Char): Boolean = when (c.category) {
    CharCategory.UPPERCASE_LETTER, CharCategory.LOWERCASE_LETTER, CharCategory.TITLECASE_LETTER, CharCategory.MODIFIER_LETTER,
    CharCategory.OTHER_LETTER, CharCategory.CURRENCY_SYMBOL, CharCategory.CONNECTOR_PUNCTUATION, CharCategory.DECIMAL_DIGIT_NUMBER,
    CharCategory.LETTER_NUMBER, CharCategory.COMBINING_SPACING_MARK, CharCategory.NON_SPACING_MARK, CharCategory.FORMAT -> true
    else -> c in '\u0000'..'\u0008' || c in '\u000E'..'\u001B' || c in '\u007F'..'\u009F'
}

internal actual val systemClipboard: CodeClipboard = object : CodeClipboard {
    override var text: String? = null
        set(value) {
            field = value
            if (value != null) writeBrowserClipboard(value)
        }
}

internal actual val KeyEvent.millis: Long get() = started.elapsedNow().inWholeMilliseconds
internal actual val KeyEvent.altGraph: Boolean get() = false
internal actual val typesOnKeyDown: Boolean = true

/** The browser names a key by the character it types, and by a word (`F12`, `Dead`) where it types none. */
@OptIn(ExperimentalComposeUiApi::class)
actual val KeyEvent.typedCodePoint: Int
    get() {
        val name = (domEventOrNull ?: return utf16CodePoint).key
        return when {
            name.length == 1 -> name[0].code
            // One character past the 16-bit ones, as an emoji.
            name.length == 2 && name[0].isHighSurrogate() && name[1].isLowSurrogate() ->
                0x10000 + ((name[0].code - 0xD800) shl 10) + (name[1].code - 0xDC00)
            else -> 0
        }
    }

internal actual fun warn(message: String) = println("ditto.ide: $message")
internal actual fun installSystemSpelling() = Unit
internal actual val shaperUsesUtf8: Boolean = true
actual val MatchGroup.span: IntRange get() = range

internal actual fun maxHeapBytes(): Long = Long.MAX_VALUE
actual val startsPrograms: Boolean get() = false
actual fun jvmFormatter(language: Language, name: String): CodeFormat.Formatter? = null

internal actual class WorkThread actual constructor(name: String) {
    actual fun execute(work: () -> Unit) {
        work()
    }

    actual fun submit(work: () -> Unit): Work {
        val failure = try {
            work()
            null
        } catch (t: Throwable) {
            t
        }
        return Work(failure)
    }
}

internal actual class Work(private val failure: Throwable?) {
    actual fun cancel() = Unit
    actual fun await() {
        failure?.let { throw it }
    }
}

actual class SharedMap<K : Any, V : Any> actual constructor() {
    private val map = HashMap<K, V>()
    actual operator fun get(key: K): V? = map[key]
    actual operator fun set(key: K, value: V) {
        map[key] = value
    }
    actual fun getOrPut(key: K, make: (K) -> V): V = map.getOrPut(key) { make(key) }
    actual fun remove(key: K): V? = map.remove(key)
    actual fun clear() = map.clear()
}

internal actual class SharedSet<T : Any> actual constructor() {
    private val set = HashSet<T>()
    actual fun add(value: T): Boolean = set.add(value)
    actual operator fun contains(value: T): Boolean = value in set
    actual fun remove(value: T): Boolean = set.remove(value)
}

internal actual class SharedQueue<T : Any> actual constructor() {
    private val queue = ArrayDeque<T>()
    actual fun add(value: T) {
        queue.addLast(value)
    }
    actual fun poll(): T? = queue.removeFirstOrNull()
}

internal actual fun fairLock(): ReentrantLock = ReentrantLock()
internal actual fun restNanos(nanos: Long) = Unit
actual fun <T> parallelMap(count: Int, make: (Int) -> T): List<T> = List(count, make)
actual fun ownProcessId(): Long = 1L
actual fun onProgramEnd(action: () -> Unit) = Unit

actual object Unicode {
    actual fun isMark(cp: Int): Boolean = inRanges(UnicodeTables.MARKS, cp)

    actual fun isSpaceOrControl(cp: Int): Boolean {
        if (cp in 0..0x1F || cp in 0x7F..0x9F) return true
        if (cp > 0xFFFF || cp == 0xA0 || cp == 0x2007 || cp == 0x202F) return false
        return when (cp.toChar().category) {
            CharCategory.SPACE_SEPARATOR, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR -> true
            else -> false
        }
    }

    actual fun isFormat(cp: Int): Boolean = if (cp <= 0xFFFF) cp.toChar().category == CharCategory.FORMAT else
        cp == 0x110BD || cp == 0x110CD || cp in 0x13430..0x1343F || cp in 0x1BCA0..0x1BCA3 || cp in 0x1D173..0x1D17A || cp == 0xE0001 || cp in 0xE0020..0xE007F

    actual fun script(cp: Int): String? = scriptName(cp).takeIf { it != "COMMON" && it != "INHERITED" }

    actual fun bidiLevels(text: String): ByteArray? {
        if (text.isEmpty()) return null
        val levels = ByteArray(text.length)
        var start = 0
        var mixed = false
        val runs = IcuBidiRunIterator(text, 0)
        try {
            while (runs.hasNext()) {
                val run = runs.next()
                if (run.level != 0) mixed = true
                levels.fill(run.level.toByte(), start, run.end)
                start = run.end
            }
        } finally {
            runs.close()
        }
        return if (mixed) levels else null
    }

    actual fun nfc(text: String): String = Nfc.normalize(text)
}
