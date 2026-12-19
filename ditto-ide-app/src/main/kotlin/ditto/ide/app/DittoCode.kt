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

    private val sourceIcon: BufferedImage by lazy {
        val stream = checkNotNull(DittoCode::class.java.getResourceAsStream(ICON_RESOURCE)) {
            "Missing dittoCODE app icon resource: $ICON_RESOURCE"
        }
        stream.use { checkNotNull(ImageIO.read(it)) { "Unable to decode $ICON_RESOURCE" } }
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
    )

    /** Its mark at [size] pixels, scaled down smoothly from the bundled `dittocode.png` app icon artwork. */
    fun logo(size: Int): BufferedImage {
        val halved = generateSequence(drawn(sourceIcon, sourceIcon.width, RenderingHints.VALUE_INTERPOLATION_BILINEAR)) { current ->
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
    }

    /** What the icons' files are called. */
    const val NAME = "dittocode"
}
