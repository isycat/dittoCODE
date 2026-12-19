package ditto.ide.app

import androidx.compose.runtime.staticCompositionLocalOf
import java.awt.Color
import java.awt.image.BufferedImage

/**
 * The program the IDE is, as it names and draws it: dittoCODE ([DittoCode]), or a test's
 * own; [runIde] takes it, and the window reads it through [LocalIdeProduct].
 */
class IdeProduct(
    /** The product the toolkit keeps the person's files for ([toolkit.files.Product.id]): `dittocode`. */
    val id: String,
    /** Its maker ([toolkit.files.Product.company]). */
    val company: String,
    /** What the person reads it as, in its window's title, its opening card and the taskbar: `dittoCODE`. */
    val name: String,
    /** Its program's file name, without an extension: `ditto-ide`. Its start's timed lines lead with it. */
    val program: String,
    /** Its logo drawn at a size in pixels, for its window's icon, its opening card and its start page. */
    val logo: (Int) -> BufferedImage,
    /** The colour of its opening card's mark. */
    val accent: Color,
    /** The line under its name on the start page, what it edits, in the person's language. */
    val tagline: () -> String,
    /** Its name as its opening card draws it, on two lines; null: on one, as [name]. */
    val wordmark: toolkit.ui.OpeningCard.Wordmark? = null,
    /** Borderless mark for the opening card splash; defaults to [logo]. */
    val splashLogo: (Int) -> BufferedImage = logo,
)

/** The product the IDE's window is drawn as ([runIde] provides it). */
val LocalIdeProduct = staticCompositionLocalOf<IdeProduct> { error("the IDE's window is drawn inside runIde, which names its product") }
