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
     * Its interface's own colours, in every window, menu, popup and dialog: the ditto design standard's, dark, each named
     * by the standard's token it is. The code's colours are the code theme's (ditto.ide.code.CodeThemes), never these.
     */
    val colors: toolkit.ui.EditorColors = toolkit.ui.EditorColors(
        // surface, surface-low, surface-container (what is raised, and the title bar), surface-lowest.
        window = Color(0xFF111118),
        panel = Color(0xFF15151D),
        panelRaised = Color(0xFF1D1C28),
        header = Color(0xFF1D1C28),
        field = Color(0xFF0D0C13),
        // surface-high under the pointer, surface-highest while pressed.
        fieldHover = Color(0xFF242330),
        hover = Color(0xFF242330),
        pressed = Color(0xFF2B2A3A),
        // outline-variant, and line round what floats.
        border = Color(0xFF363545),
        borderStrong = Color(0xB849475E),
        // on-surface, on-surface-variant, and on-surface as faint as the standard draws what is off (38%).
        text = Color(0xFFECEBF5),
        textSecondary = Color(0xFFA9A7C1),
        textMuted = Color(0xFFA9A7C1),
        textDisabled = Color(0x61ECEBF5),
        // primary, accent-text and secondary-container.
        accent = Color(0xFF000000 or ACCENT.toLong()),
        accentStrong = Color(0xFFD3CAF5),
        selection = Color(0xFF37364B),
        // surface-highest: what stays chosen while the keyboard is elsewhere.
        selectionInactive = Color(0xFF2B2A3A),
        focus = Color(0xFF000000 or ACCENT.toLong()),
        axisX = Color(0xFFE5534B),
        axisY = Color(0xFF57AB5A),
        axisZ = Color(0xFF6B9CF6),
        warning = Color(0xFFF2C14E),
        error = Color(0xFFF2B8B5),
        success = Color(0xFF9FD9A8),
        scrim = Color(0x8F08080C),
    )

    /** The line under its name on the start page: what it edits. */
    fun tagline(): String = "Kotlin, Rust, JSON, YAML and Markdown, coloured as your IDE colours them".loc
}
