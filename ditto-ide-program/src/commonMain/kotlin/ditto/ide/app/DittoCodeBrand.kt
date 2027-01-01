package ditto.ide.app

import toolkit.text.loc
import toolkit.updates.UpdaterConfig

/** dittoCODE as it names and marks itself, in the ditto design's colours, the same on the JVM ([DittoCode]) and natively. */
object DittoCodeBrand {
    /** The product the toolkit keeps the person's files for ([toolkit.files.Product]): `~/.dittocode`. */
    const val ID = "dittocode"

    /** Its maker. */
    const val COMPANY = "isycat"

    /** What the person reads it as. */
    const val NAME = "dittoCODE"

    /** Its program's file name, without an extension. */
    const val PROGRAM = "ditto-ide"

    /** The colour its name's "CODE" draws in, as 0xRRGGBB (canonical ditto lavender). */
    const val ACCENT = 0xBCB1F1

    /** The line under its name on the start page: what it edits. */
    fun tagline(): String = "Kotlin, Rust, JSON, YAML and Markdown, coloured as your IDE colours them".loc

    /**
     * Its new versions: the signed releases of its public repository (.github/workflows/release.yml), which the updater knows by
     * isycat's keys (toolkit.updates.ReleaseKeys). A build that is no release has no number for a version (0.21.0-SNAPSHOT), and
     * is never updated. A page never updates itself: on its first visit it offers the desktop program, from the newest release.
     */
    val updates: UpdaterConfig
        get() = UpdaterConfig("isycat/dittoCODE")
}
