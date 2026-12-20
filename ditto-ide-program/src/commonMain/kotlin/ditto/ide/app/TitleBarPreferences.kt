package ditto.ide.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import toolkit.files.Preferences

/**
 * Title bar branding preference for dittoCODE: shows `<project> | dittoCODE` (with canonical lavender `CODE`)
 * by default, or `<project>` alone when disabled in Preferences ▸ General ▸ Interface.
 */
object IdeTitleBar {
    const val DEFAULT_SHOW_PRODUCT_NAME = true
    private const val KEY = "title-bar-product-name"

    private var store: Preferences? = null

    /** Whether the title bar appends `| dittoCODE` beside the open project name. */
    var showProductName: Boolean by mutableStateOf(DEFAULT_SHOW_PRODUCT_NAME)
        private set

    /** Loads the persisted title bar choice from [preferences], or keeps defaults when null (e.g. off-screen tests). */
    fun load(preferences: Preferences?) {
        store = preferences
        showProductName = preferences?.read(KEY)?.trim()?.toBooleanStrictOrNull() ?: DEFAULT_SHOW_PRODUCT_NAME
    }

    /** Updates and persists whether the title bar shows `| dittoCODE` beside the project name. */
    fun chooseShowProductName(shown: Boolean) {
        showProductName = shown
        store?.write(KEY, shown.toString())
    }

    /** Formats the title bar text: `<project> | dittoCODE` (bold, canonical lavender `CODE`) when enabled, or `<project>` when off. */
    fun titleBarText(
        projectName: String?,
        showProduct: Boolean = showProductName,
        separatorColor: Color,
        accentColor: Color = Color(0xFF000000 or DittoCodeBrand.ACCENT.toLong()),
    ): AnnotatedString = buildAnnotatedString {
        val brand = SpanStyle(fontWeight = FontWeight.Bold)
        val accent = SpanStyle(color = accentColor, fontWeight = FontWeight.Bold)
        if (projectName != null) {
            append(projectName)
            if (showProduct) {
                withStyle(SpanStyle(color = separatorColor)) { append(" | ") }
                withStyle(brand) { append("ditto") }
                withStyle(accent) { append("CODE") }
            }
        } else {
            withStyle(brand) { append("ditto") }
            withStyle(accent) { append("CODE") }
        }
    }
}
