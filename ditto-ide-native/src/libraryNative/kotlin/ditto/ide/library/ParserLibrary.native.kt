@file:OptIn(ExperimentalForeignApi::class)

package ditto.ide.library

import ditto.ide.library.c.ditto_ide_draw_svg
import ditto.ide.library.c.ditto_ide_format_toml
import ditto.ide.library.c.ditto_ide_free_lines
import ditto.ide.library.c.ditto_ide_free_text
import ditto.ide.library.c.ditto_ide_line_folds
import ditto.ide.library.c.ditto_ide_toml_schema
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.posix.size_tVar

/** The crate built for this target (ditto_ide.h), linked in through its interop. */
actual object ParserLibrary {
    actual val available: Boolean get() = true

    actual fun rustLineFolds(text: ByteArray): IntArray? = memScoped {
        val count = alloc<size_tVar>()
        val lines = ditto_ide_line_folds(bytes(text), text.size.convert(), count.ptr) ?: return null
        try {
            IntArray(count.value.toInt()) { lines[it] }
        } finally {
            ditto_ide_free_lines(lines, count.value)
        }
    }

    actual fun formatToml(text: ByteArray, path: ByteArray?, indent: ByteArray, config: ByteArray?, configDir: ByteArray?): ByteArray? = memScoped {
        val size = alloc<size_tVar>()
        val answer = ditto_ide_format_toml(
            bytes(text), text.size.convert(), bytes(path), size(path), bytes(indent), indent.size.convert(),
            bytes(config), size(config), bytes(configDir), size(configDir), size.ptr,
        )
        taken(answer, size)
    }

    actual fun tomlSchema(path: ByteArray, config: ByteArray, configDir: ByteArray): ByteArray? = memScoped {
        val size = alloc<size_tVar>()
        taken(ditto_ide_toml_schema(bytes(path), path.size.convert(), bytes(config), config.size.convert(), bytes(configDir), configDir.size.convert(), size.ptr), size)
    }

    actual fun drawSvg(data: ByteArray, directory: ByteArray?, width: Float, height: Float, density: Float): ByteArray? = memScoped {
        val size = alloc<size_tVar>()
        taken(ditto_ide_draw_svg(bytes(data), data.size.convert(), bytes(directory), size(directory), width, height, density, size.ptr), size)
    }

    /** [array] where C reads it, an empty one with an address too; null for none. */
    private fun MemScope.bytes(array: ByteArray?): CPointer<UByteVar>? = array?.let { allocArrayOf(if (it.isEmpty()) ByteArray(1) else it).reinterpret() }

    private fun size(array: ByteArray?): platform.posix.size_t = (array?.size ?: 0).convert()

    /** The library's [answer] as Kotlin's, the library's own given back. */
    private fun taken(answer: CPointer<UByteVar>?, size: size_tVar): ByteArray? {
        if (answer == null) return null
        return try {
            answer.readBytes(size.value.toInt())
        } finally {
            ditto_ide_free_text(answer, size.value)
        }
    }
}
