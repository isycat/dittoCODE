package ditto.ide.app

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

    /** The colour its name's "CODE" and its mark draw in, as 0xRRGGBB. */
    const val ACCENT = 0x9085E9

    /** Its mark's round-cornered tile, as 0xRRGGBB. */
    const val TILE = 0x22212B

    /** Its tile's corners' radius, as a share of its side. */
    const val CORNER = 0.22f

    /** Its mark's C, as a share of its side. */
    const val LETTER = 0.72f

    /** The line under its name on the start page: what it edits. */
    fun tagline(): String = "Kotlin, Rust, JSON, YAML and Markdown, coloured as your IDE colours them".loc
}
