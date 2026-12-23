package ditto.ide.app

import org.jetbrains.skia.Font
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface

/**
 * Draws a letter in Windows' own fonts and ends. The first program that draws with them on a machine just started gets a
 * few hinted letters ("$" in Consolas, "A" in Segoe UI) an antialiasing step different, for as long as it runs, from every
 * program after it (GitHub's Windows runner, 12-23: one JVM program run twelve times over). The pictures are drawn
 * by two programs, so neither may be that first one.
 */
fun main() {
    for (family in listOf("Consolas", "Segoe UI")) {
        val font = Font(FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL) ?: continue, 13f).apply { hinting = FontHinting.SLIGHT }
        Surface.makeRasterN32Premul(40, 40).canvas.drawString("A$", 10f, 25f, font, Paint())
    }
}
