package ditto.ide.code

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.utf16CodePoint
import toolkit.ui.isAltGraph
import kotlin.time.TimeSource
import toolkit.ui.spell.installSystem

private val started = TimeSource.Monotonic.markNow()

// The time the key is handled: a native window's key events carry no time Compose passes on, and a gesture's keys are
// handled as they come.
internal actual val KeyEvent.millis: Long
    get() = started.elapsedNow().inWholeMilliseconds

// Whether AltGr was held, as the host's native key events say it (X11's level-3 modifier, Windows' right Alt with its added
// left Ctrl; false on macOS): AltGr+L types a character on keyboards that have one, it never reformats.
internal actual val KeyEvent.altGraph: Boolean get() = this.isAltGraph

actual val KeyEvent.typedCodePoint: Int get() = utf16CodePoint

// Compose's native windows (Win32, X11, AppKit) attach the typed character's code point to KeyDown, with no separate Unknown event.
internal actual val typesOnKeyDown: Boolean = true

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun warn(message: String) {
    platform.posix.fprintf(platform.posix.stderr, "%s\n", "ditto.ide: $message")
    platform.posix.fflush(platform.posix.stderr)
}

internal actual fun installSystemSpelling() = toolkit.ui.spell.SpellChecking.installSystem()
internal actual val shaperUsesUtf8: Boolean = true
actual val MatchGroup.span: IntRange get() = range
