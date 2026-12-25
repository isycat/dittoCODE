package ditto.ide

import androidx.compose.runtime.Composable
import com.isycat.compose.ditto.DittoTheme
import toolkit.ui.interfaceFonts

/**
 * What the ditto design standard's parts (`com.isycat.compose.ditto`: a floating panel, a search field, a view switch) are
 * drawn in, wherever a view of a document or an editor module shows some: [content] goes inside, the parts in the
 * standard's dark look and its fonts, at the size the interface round them has. What else [content] draws keeps the
 * host's theme.
 */
@Composable
fun DittoParts(content: @Composable () -> Unit) = DittoTheme(fonts = interfaceFonts, content = content)
