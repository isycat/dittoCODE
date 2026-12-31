package ditto.ide.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Text

/** A name as its program writes it, [large] bold in the accent straight after [small], on its start page and in its About: dittoCODE's by default. */
@Composable
fun Wordmark(small: String = "ditto", large: String = "CODE") = Text(
    buildAnnotatedString {
        append(small)
        withStyle(SpanStyle(color = Ditto.colors.primary, fontWeight = FontWeight.Bold)) { append(large) }
    },
    Modifier.semantics { heading() }, Ditto.type.headline.copy(fontWeight = FontWeight.Normal), Ditto.colors.onSurface,
)
