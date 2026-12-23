package ditto.ide.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp

/** dittoCODE's mark at [size]: its [icon] where the program carries one, else a bold C in the accent on its round-cornered tile. */
@Composable
internal fun Logo(size: Dp, icon: Painter?) {
    if (icon != null) {
        Image(icon, contentDescription = DittoCodeBrand.NAME, modifier = Modifier.size(size))
        return
    }
    val text = rememberTextMeasurer()
    Canvas(Modifier.size(size)) {
        drawRoundRect(Color(0xFF000000 or DittoCodeBrand.TILE.toLong()), cornerRadius = CornerRadius(this.size.width * DittoCodeBrand.CORNER))
        val letter = text.measure("C", TextStyle(color = Color(0xFF000000 or DittoCodeBrand.ACCENT.toLong()), fontSize = (this.size.width * DittoCodeBrand.LETTER).toSp(), fontWeight = FontWeight.Bold))
        drawText(letter, topLeft = Offset((this.size.width - letter.size.width) / 2f, (this.size.height - letter.size.height) / 2f))
    }
}
