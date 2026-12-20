package ditto.ide.app

import toolkit.ui.OpeningCard
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** dittoCODE on its own: `ditto-ide [directory or file]` (runIde). A distribution with languages of its own calls runIde with its product. */
fun main(args: Array<String>) = runIde(args, DittoCode.product())

/** dittoCODE, the standalone IDE as its own product: settings in `~/.dittocode`, program `ditto-ide`. */
object DittoCode {
    /** The colour its name's "CODE" and its mark draw in. */
    val ACCENT = Color(DittoCodeBrand.ACCENT)

    private const val ICON_RESOURCE = "/ditto/ide/app/dittocode.png"
    private const val MARK_RESOURCE = "/ditto/ide/app/dittocode-mark.png"

    private val sourceIcon: BufferedImage by lazy { loadResource(ICON_RESOURCE) }
    private val sourceMark: BufferedImage by lazy { loadResource(MARK_RESOURCE) }

    private fun loadResource(path: String): BufferedImage {
        val stream = checkNotNull(DittoCode::class.java.getResourceAsStream(path)) {
            "Missing dittoCODE app icon resource: $path"
        }
        return stream.use { checkNotNull(ImageIO.read(it)) { "Unable to decode $path" } }
    }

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
        splashLogo = ::markOnly,
    )

    /** Its rounded-tile mark at [size] pixels, scaled down smoothly from `dittocode.png`. */
    fun logo(size: Int): BufferedImage = scaled(sourceIcon, size)

    /** Its borderless transparent mark at [size] pixels, for opening-card splashes. */
    fun markOnly(size: Int): BufferedImage = scaled(sourceMark, size)

    private fun scaled(source: BufferedImage, size: Int): BufferedImage {
        val halved = generateSequence(drawn(source, source.width, RenderingHints.VALUE_INTERPOLATION_BILINEAR)) { current ->
            current.takeIf { it.width / 2 >= size }?.let { drawn(it, it.width / 2, RenderingHints.VALUE_INTERPOLATION_BILINEAR) }
        }.last()
        return drawn(halved, size, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    }

    private fun drawn(image: BufferedImage, size: Int, interpolation: Any): BufferedImage =
        BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB_PRE).also { scaled ->
            val g = scaled.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation)
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                g.drawImage(image, 0, 0, size, size, null)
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
        javax.imageio.ImageIO.write(DittoCode.markOnly(256), "png", directory.resolve("$NAME-mark.png").toFile())
        DocumentIconArt.writeAll(DittoCode.markOnly(1024), directory, NAME)
    }

    /** What the icons' files are called. */
    const val NAME = "dittocode"
}
