package ditto.ide.app

import androidx.compose.ui.graphics.Color
import toolkit.text.loc

/** dittoCODE as it names and colours itself, the same on the JVM ([DittoCode]) and natively. */
object DittoCodeBrand {
    /** The product the toolkit keeps the person's files for ([toolkit.files.Product]): `~/.dittocode`. */
    const val ID = "dittocode"

    /** Its maker. */
    const val COMPANY = "isycat"

    /** What the person reads it as. */
    const val NAME = "dittoCODE"

    /** Its program's file name, without an extension. */
    const val PROGRAM = "ditto-ide"

    /** The colour its name's "CODE" and its mark draw in, as 0xRRGGBB (canonical ditto lavender). */
    const val ACCENT = 0xBCB1F1

    /** Its mark's round-cornered tile, as 0xRRGGBB. */
    const val TILE = 0x22212B

    /** Its tile's corners' radius, as a share of its side. */
    const val CORNER = 0.22f

    /** Its mark's C, as a share of its side. */
    const val LETTER = 0.72f

    /**
     * Its interface's own colours, over the host's base ([toolkit.ui.EditorColors]) in every window, menu, popup and
     * dialog: its accent family in canonical ditto lavender ([ACCENT]), with a bright lavender strong accent for
     * primary buttons' dark labels (>9:1 contrast); the base's greys, text and signal colours kept.
     */
    val colors: toolkit.ui.EditorColors = toolkit.ui.EditorColors(
        accent = Color(0xFF000000 or ACCENT.toLong()),
        accentStrong = Color(0xFFD3CAF5),
        selection = Color(0xFF322E63),
        focus = Color(0xFF000000 or ACCENT.toLong()),
    )

    /** The line under its name on the start page: what it edits. */
    fun tagline(): String = "Kotlin, Rust, JSON, YAML and Markdown, coloured as your IDE colours them".loc
}
