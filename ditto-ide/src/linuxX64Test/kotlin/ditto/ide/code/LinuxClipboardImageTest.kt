@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ditto.ide.code

import ditto.ide.Disk
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Surface
import platform.posix.chmod
import platform.posix.getenv
import platform.posix.setenv
import platform.posix.unsetenv
import toolkit.files.systemFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LinuxClipboardImageTest {
    @Test
    fun readsPngFromX11AndWaylandClipboardCommands() {
        val root = runBlocking { systemFiles.temporaryDirectory("linux-clipboard-image") }
        val oldPath = getenv("PATH")?.toKString()
        val oldWayland = getenv("WAYLAND_DISPLAY")?.toKString()
        try {
            val surface = Surface.makeRasterN32Premul(2, 2)
            val png = try {
                val snap = surface.makeImageSnapshot()
                try {
                    val encoded = assertNotNull(snap.encodeToData(EncodedImageFormat.PNG))
                    try {
                        encoded.bytes
                    } finally {
                        encoded.close()
                    }
                } finally {
                    snap.close()
                }
            } finally {
                surface.close()
            }
            val sample = root.resolve("sample.png")
            Disk.writeWhole(sample) { it(png) }

            val xclip = root.resolve("xclip")
            Disk.write(
                xclip,
                """
                #!/bin/sh
                case " $* " in
                  *" TARGETS "*) printf 'UTF8_STRING\nimage/png\n' ;;
                  *" image/png "*) cat '${sample.text}' ;;
                  *) exit 1 ;;
                esac
                """.trimIndent() + "\n",
            )
            assertEquals(0, chmod(xclip.text, 493u))

            val wlPaste = root.resolve("wl-paste")
            Disk.write(
                wlPaste,
                """
                #!/bin/sh
                case " $* " in
                  *" --list-types "*) printf 'text/plain\nimage/png\n' ;;
                  *" image/png "*) cat '${sample.text}' ;;
                  *) exit 1 ;;
                esac
                """.trimIndent() + "\n",
            )
            assertEquals(0, chmod(wlPaste.text, 493u))

            val nextPath = if (oldPath.isNullOrEmpty()) root.text else "${root.text}:$oldPath"
            setenv("PATH", nextPath, 1)

            // X11 (xclip) path
            unsetenv("WAYLAND_DISPLAY")
            assertTrue(nativeClipboardHasImage())
            val x11 = assertNotNull(nativeClipboardImage())
            assertEquals("image/png", x11.mimeType)
            val decodedX11 = SkiaImage.makeFromEncoded(x11.bytes)
            try {
                assertEquals(2, decodedX11.width)
                assertEquals(2, decodedX11.height)
            } finally {
                decodedX11.close()
            }

            // Wayland (wl-paste) path
            setenv("WAYLAND_DISPLAY", "wayland-0", 1)
            assertTrue(nativeClipboardHasImage())
            val wayland = assertNotNull(nativeClipboardImage())
            assertEquals("image/png", wayland.mimeType)
            val decodedWayland = SkiaImage.makeFromEncoded(wayland.bytes)
            try {
                assertEquals(2, decodedWayland.width)
                assertEquals(2, decodedWayland.height)
            } finally {
                decodedWayland.close()
            }
        } finally {
            if (oldPath == null) unsetenv("PATH") else setenv("PATH", oldPath, 1)
            if (oldWayland == null) unsetenv("WAYLAND_DISPLAY") else setenv("WAYLAND_DISPLAY", oldWayland, 1)
            Disk.deleteTree(root)
        }
    }
}
