package ditto.ide.app

import toolkit.ui.OpeningCard
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/** dittoCODE on its own: `ditto-ide [directory or file]` (runIde). A distribution with languages of its own calls runIde with its product. */
fun main(args: Array<String>) = runIde(args, DittoCode.product())

/** dittoCODE, the standalone IDE as its own product: settings in `~/.dittocode`, program `ditto-ide`. */
object DittoCode {
    /** The colour its name's "CODE" and its mark draw in. */
    val ACCENT = Color(DittoCodeBrand.ACCENT)

    /** Its tile, behind the mark. */
    private val TILE = Color(DittoCodeBrand.TILE)

    /** dittoCODE with [tagline] under its name on the start page, as a distribution words what it edits. */
    fun product(tagline: () -> String = DittoCodeBrand::tagline) = IdeProduct(
        id = DittoCodeBrand.ID,
        company = DittoCodeBrand.COMPANY,
        name = DittoCodeBrand.NAME,
        program = DittoCodeBrand.PROGRAM,
        logo = ::logo,
        accent = ACCENT,
        tagline = tagline,
        wordmark = OpeningCard.Wordmark("ditto", "CODE"),
    )

    /** Its mark at [size] pixels: a bold C in the accent on its round-cornered tile. */
    fun logo(size: Int): BufferedImage = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).also { image ->
        val g = image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            g.color = TILE
            g.fill(RoundRectangle2D.Float(0f, 0f, size.toFloat(), size.toFloat(), size * DittoCodeBrand.CORNER * 2, size * DittoCodeBrand.CORNER * 2))
            g.font = Font(Font.SANS_SERIF, Font.BOLD, (size * DittoCodeBrand.LETTER).toInt())
            val metrics = g.fontMetrics
            g.color = ACCENT
            // Its one glyph as a glyph vector, not drawString: a string that large is laid out by HarfBuzz, whose first use
            // makes its native calls (some 150 ms of a start, which the card and the first window both wait on). The
            // pixels are the same (DittoCodeLogoTest).
            g.drawGlyphVector(g.font.createGlyphVector(g.fontRenderContext, "C"), (size - metrics.stringWidth("C")) / 2f, (size + metrics.ascent - metrics.descent) / 2f)
        } finally {
            g.dispose()
        }
    }
}

/**
 * Writes dittoCODE's mark for packaging into the directory named by the first argument, as its launcher wears it:
 * `dittocode.ico` for Windows, `dittocode.icns` for macOS and `dittocode.png` for Linux.
 */
object DittoCodeIcons {
    @JvmStatic
    fun main(args: Array<String>) {
        val directory = java.nio.file.Path.of(args.firstOrNull() ?: error("name the directory to write the icons into"))
        java.nio.file.Files.createDirectories(directory)
        java.nio.file.Files.write(directory.resolve("$NAME.ico"), toolkit.shell.AppIcons.ico(listOf(16, 24, 32, 48, 64, 128, 256).map(DittoCode::logo)))
        java.nio.file.Files.write(directory.resolve("$NAME.icns"), checkNotNull(toolkit.shell.AppIcons.icns(DittoCode::logo)))
        javax.imageio.ImageIO.write(DittoCode.logo(512), "png", directory.resolve("$NAME.png").toFile())
    }

    /** What the icons' files are called. */
    const val NAME = "dittocode"
}
