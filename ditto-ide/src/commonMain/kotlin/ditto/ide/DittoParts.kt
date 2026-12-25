package ditto.ide

import androidx.compose.runtime.Composable
import com.isycat.compose.ditto.DittoFonts
import com.isycat.compose.ditto.DittoTheme
import com.isycat.compose.ditto.carriedFonts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the ditto design standard's parts (`com.isycat.compose.ditto`: a floating panel, a search field, a view switch) are
 * drawn in, wherever a view of a document or an editor module shows some: [content] goes inside, the parts in the
 * standard's dark look and its fonts, at the size the interface round them has. What else [content] draws keeps the
 * host's theme.
 */
@Composable
fun DittoParts(content: @Composable () -> Unit) = DittoTheme(fonts = PartFonts.fonts, content = content)

/** Reads the parts' fonts off the interface's thread, for a host that shows some in its first picture (the file tree). From any thread. */
fun readPartFontsAhead() {
    CoroutineScope(ioDispatcher).launch { PartFonts.fonts }
}

/**
 * The parts' own fonts, read once, ahead of the first part where the host asks ([readPartFontsAhead]): on the JVM from their
 * library's jar, natively and in a page from the IDE's files ([Bundled], `ditto-fonts/`). The system's where a program carries none.
 */
internal object PartFonts {
    /** The library's fonts; null where a program carries none. */
    val carried: DittoFonts? by lazy {
        carriedFonts() ?: if (DittoFonts.files.all { Bundled.has("ditto-fonts/$it") }) DittoFonts.of { checkNotNull(Bundled.bytes("ditto-fonts/$it")) } else null
    }

    val fonts: DittoFonts get() = carried ?: DittoFonts.System
}
