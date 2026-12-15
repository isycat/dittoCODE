package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import toolkit.files.Preferences

/**
 * What the middle mouse button does in the code editor (Preferences ▸ Code): a drag selects a rectangle of columns, as
 * IntelliJ binds it, unless [autoscroll] is chosen, where a press scrolls as in every other view (the host's
 * autoscroll: press and hold, or click to toggle, and move away from the mark). With Alt or Shift held it keeps its
 * column and documentation actions either way. A language module may choose for its own editors ([autoscrollIn]).
 */
object MiddleButton {
    /** Where the choice is kept: the program's preferences or dittoCODE's ([ditto.ide.EditorSettings]). */
    private val preferences: Preferences? get() = ditto.ide.EditorSettings.store
    private const val KEY = "ide-middle-button"
    private const val AUTOSCROLL = "autoscroll"

    /** Whether a plain middle press autoscrolls in the code editor; off (columns) unless chosen. */
    var autoscroll: Boolean by mutableStateOf(kept())

    private fun kept(): Boolean = preferences?.read(KEY)?.trim() == AUTOSCROLL

    /** Reads the choice again from where it is kept now ([ditto.ide.IdeSettings.store]). */
    fun reload() {
        autoscroll = kept()
    }

    /** Whether a plain middle press autoscrolls in [language]'s code editors: its module's own choice, else [autoscroll]. */
    fun autoscrollIn(language: Language): Boolean = autoscrollFor(ditto.ide.LanguageModule.of(language))

    /** Whether a plain middle press autoscrolls in the code editors of [module]'s languages (null: plain text). */
    internal fun autoscrollFor(module: ditto.ide.LanguageModule?): Boolean = module?.middleButtonAutoscroll ?: autoscroll

    fun choose(value: Boolean) {
        autoscroll = value
        preferences?.write(KEY, if (value) AUTOSCROLL else "columns")
    }
}
