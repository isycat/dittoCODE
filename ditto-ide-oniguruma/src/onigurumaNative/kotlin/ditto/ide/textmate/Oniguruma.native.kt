package ditto.ide.textmate

import ditto.ide.textmate.onig.ONIG_ENCODING_UTF8
import ditto.ide.textmate.onig.ONIG_NORMAL
import ditto.ide.textmate.onig.ONIG_OPTION_CAPTURE_GROUP
import ditto.ide.textmate.onig.ONIG_OPTION_NONE
import ditto.ide.textmate.onig.ONIG_SYNTAX_DEFAULT
import ditto.ide.textmate.onig.OnigErrorInfo
import ditto.ide.textmate.onig.OnigRegex
import ditto.ide.textmate.onig.OnigRegexVar
import ditto.ide.textmate.onig.onig_free
import ditto.ide.textmate.onig.onig_initialize
import ditto.ide.textmate.onig.onig_new
import ditto.ide.textmate.onig.onig_region_free
import ditto.ide.textmate.onig.onig_region_new
import ditto.ide.textmate.onig.onig_search
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.Cleaner
import kotlin.native.ref.createCleaner

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
actual class OnigurumaExpression internal constructor(internal val regex: OnigRegex) {
    // Freed in Oniguruma's memory once nothing holds this.
    @Suppress("unused")
    private val cleaner: Cleaner = createCleaner(regex) { onig_free(it) }
}

/** Oniguruma built for this target (src/nativeInterop/oniguruma), linked in through its interop. */
@OptIn(ExperimentalForeignApi::class)
actual object Oniguruma {
    init {
        memScoped { onig_initialize(allocArrayOf(ONIG_ENCODING_UTF8), 1) }
    }

    actual fun warm() = Unit

    actual fun compile(source: String): OnigurumaExpression? {
        val bytes = source.encodeToByteArray()
        if (bytes.isEmpty()) return compile("(?:)")
        return memScoped {
            val regex = alloc<OnigRegexVar>()
            val error = alloc<OnigErrorInfo>()
            val result = bytes.usePinned { pinned ->
                val start = pinned.addressOf(0).reinterpret<UByteVar>()
                onig_new(regex.ptr, start, start + bytes.size, ONIG_OPTION_CAPTURE_GROUP, ONIG_ENCODING_UTF8, ONIG_SYNTAX_DEFAULT, error.ptr)
            }
            regex.value?.takeIf { result == ONIG_NORMAL }?.let(::OnigurumaExpression)
        }
    }

    actual fun search(expression: OnigurumaExpression, bytes: ByteArray, start: Int): IntArray? =
        if (bytes.isEmpty()) search(expression.regex, byteArrayOf(0), 0, 0) else search(expression.regex, bytes, start, bytes.size)

    private fun search(regex: OnigRegex, bytes: ByteArray, start: Int, length: Int): IntArray? {
        val region = onig_region_new() ?: return null
        try {
            val found = bytes.usePinned { pinned ->
                val text = pinned.addressOf(0).reinterpret<UByteVar>()
                onig_search(regex, text, text + length, text + start, text + length, region, ONIG_OPTION_NONE)
            }
            if (found < 0) return null
            val captures = region.pointed
            return IntArray(captures.num_regs * 2) { if (it % 2 == 0) captures.beg!![it / 2] else captures.end!![it / 2] }
        } finally {
            onig_region_free(region, 1)
        }
    }
}
