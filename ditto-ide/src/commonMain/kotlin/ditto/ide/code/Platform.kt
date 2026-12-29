package ditto.ide.code

import androidx.compose.ui.input.key.KeyEvent
import kotlin.time.TimeSource

/** The time on a clock that only goes forward, in nanoseconds, for measuring how long work takes (Java's `System.nanoTime`). */
fun nanoTime(): Long = started.elapsedNow().inWholeNanoseconds

private val started = TimeSource.Monotonic.markNow()

/**
 * Whether [c] may be part of a word the caret and Find's whole-word matches step over: Java's identifier part on the
 * JVM, where the code view was made: letters, currency symbols, connecting punctuation, digits, letter numbers, combining
 * and non-spacing marks, and the characters Java ignores in identifiers.
 */
fun isIdentifierPart(c: Char): Boolean = if (c < '\u0080') c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '$' || ignorable(c) else when (c.category) {
    CharCategory.UPPERCASE_LETTER, CharCategory.LOWERCASE_LETTER, CharCategory.TITLECASE_LETTER, CharCategory.MODIFIER_LETTER,
    CharCategory.OTHER_LETTER, CharCategory.CURRENCY_SYMBOL, CharCategory.CONNECTOR_PUNCTUATION, CharCategory.DECIMAL_DIGIT_NUMBER,
    CharCategory.LETTER_NUMBER, CharCategory.COMBINING_SPACING_MARK, CharCategory.NON_SPACING_MARK, CharCategory.FORMAT -> true
    else -> ignorable(c)
}

private fun ignorable(c: Char): Boolean = c in '\u0000'..'\u0008' || c in '\u000E'..'\u001B' || c in '\u007F'..'\u009F'

/** The system's clipboard as plain text, or nothing where there is none, as on a machine without a display. */
internal expect val systemClipboard: CodeClipboard

/** When this key event happened, in milliseconds, for timing a gesture's keys against each other. */
internal expect val KeyEvent.millis: Long

/** Whether AltGr was held, which types characters on some keyboards and is no Ctrl+Alt there. */
internal expect val KeyEvent.altGraph: Boolean

/**
 * The character this key types, as Unicode counts it; 0 or a control character where it types none. Not the event's own
 * `utf16CodePoint`, which in a browser is a key's number where the key types nothing: F12's is that of `{`.
 */
expect val KeyEvent.typedCodePoint: Int

/**
 * Whether typed characters arrive on [androidx.compose.ui.input.key.KeyEventType.KeyDown] (the native desktop windows:
 * Win32, X11, AppKit), rather than as a separate [androidx.compose.ui.input.key.KeyEventType.Unknown] event after it
 * (the JVM's AWT `KEY_TYPED`).
 */
internal expect val typesOnKeyDown: Boolean

/**
 * Where an [IntArray] sorted ascending holds [key]: its index, or `-(insertion point) - 1` where it holds none, as
 * Java's `Arrays.binarySearch` answers.
 */
fun IntArray.search(key: Int): Int {
    var low = 0
    var high = size - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        val value = this[middle]
        when {
            value < key -> low = middle + 1
            value > key -> high = middle - 1
            else -> return middle
        }
    }
    return -(low + 1)
}

/** The code point at [index] of [text]: a surrogate pair's whole, else the character (Java's String.codePointAt). */
fun codePointAt(text: CharSequence, index: Int): Int {
    val high = text[index]
    if (high.isHighSurrogate() && index + 1 < text.length) {
        val low = text[index + 1]
        if (low.isLowSurrogate()) return ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
    }
    return high.code
}

/** Appends code point [cp]: a surrogate pair past U+FFFF (Java's StringBuilder.appendCodePoint). */
fun StringBuilder.appendCodePointOf(cp: Int): StringBuilder {
    if (cp < 0x10000) return append(cp.toChar())
    val offset = cp - 0x10000
    return append((0xD800 + (offset shr 10)).toChar()).append((0xDC00 + (offset and 0x3FF)).toChar())
}

/** The text of code point [cp] (Java's `String(Character.toChars(cp))`). */
fun codePointText(cp: Int): String = StringBuilder(2).appendCodePointOf(cp).toString()

/** [value] in upper-case hexadecimal, at least [digits] digits long (Java's `%0nX`). */
internal fun hex(value: Int, digits: Int): String = value.toUInt().toString(16).uppercase().padStart(digits, '0')

/** Writes [message] where the program's warnings go: Java's log on the JVM, the error stream natively. */
internal expect fun warn(message: String)

/**
 * Puts the system's spell checker in [toolkit.ui.spell.SpellChecking] where there is one: on the JVM the host's system
 * checkers (Windows', Hunspell, macOS'); natively the host has none yet, so nothing is marked (IDE-NATIVE-START).
 */
internal expect fun installSystemSpelling()

/** Where this group of a match lies in the text searched (`MatchGroup.range`, which every target here has but common code). */
expect val MatchGroup.span: IntRange
