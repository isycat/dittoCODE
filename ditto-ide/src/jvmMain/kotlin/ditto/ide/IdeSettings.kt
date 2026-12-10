package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import toolkit.appshell.keys.KeyCommand
import toolkit.appshell.keys.KeyScope
import toolkit.appshell.keys.Keymap
import toolkit.appshell.keys.PersonKeymap
import toolkit.files.Preferences
import toolkit.files.Product
import java.nio.file.Path

/**
 * Where the code editors keep the person's settings and keys ([CodeEditorSettings]): for the program running, as it
 * starts. In dittoCODE, its own (`~/.dittocode`); in another program that embeds them, the program's own (as
 * `~/.<its id>`) unless the person chose dittoCODE's (Preferences ▸ Code).
 */
object IdeSettings {
    /** dittoCODE's product id, whose home holds its settings: `~/.dittocode`. */
    const val DITTO_ID = "dittocode"

    /** dittoCODE's home: `~/.dittocode`, or where its `dittocode.preferences.home` property names, as [Product.home] reads it in dittoCODE. */
    fun dittoHome(): Path = System.getProperty("$DITTO_ID.preferences.home")?.let(Path::of) ?: Path.of(System.getProperty("user.home"), ".$DITTO_ID")

    /** The program running's; a test makes one for another program. */
    var current: CodeEditorSettings by mutableStateOf(
        CodeEditorSettings(runCatching { Product.id }.getOrNull() == DITTO_ID, runCatching { Preferences.shared() }.getOrNull(), runCatching { Preferences.home() }.getOrNull(), dittoHome()),
    )

    val inDitto: Boolean get() = current.inDitto
    val dittoSettings: Boolean get() = current.dittoSettings
    val dittoKeys: Boolean get() = current.dittoKeys
    val store: Preferences? get() = current.store
    val home: Path get() = current.home
    val keymap: Keymap<*>? get() = current.keymap
    fun chooseDittoSettings(value: Boolean) = current.chooseDittoSettings(value)
    fun chooseDittoKeys(value: Boolean) = current.chooseDittoKeys(value)
}

/**
 * Where a program's code editors keep the person's settings and keys: the program's [own] preferences (in
 * [ownHome]), or dittoCODE's (in [dittoHome]), chosen apart for settings and keys; dittoCODE's are then read and written
 * both ways, a theme chosen in either holding in the other. In dittoCODE ([inDitto]) there is no choice to make.
 */
class CodeEditorSettings(val inDitto: Boolean, private val own: Preferences?, private val ownHome: Path?, private val dittoHome: Path) {
    /** Whether the settings are dittoCODE's ([chooseDittoSettings]). */
    var dittoSettings: Boolean by mutableStateOf(!inDitto && own?.read(SETTINGS_KEY)?.trim() == IdeSettings.DITTO_ID)
        private set

    /** Whether the keys are dittoCODE's ([chooseDittoKeys]). */
    var dittoKeys: Boolean by mutableStateOf(!inDitto && own?.read(KEYS_KEY)?.trim() == IdeSettings.DITTO_ID)
        private set

    private val dittoStore: Preferences by lazy { Preferences(dittoHome.resolve("editor")) }

    /** Where the settings are kept now: dittoCODE's preferences or the program's own. */
    val store: Preferences? get() = if (dittoSettings) dittoStore else own

    /** The home the settings' files are kept in now (imported themes): dittoCODE's or the program's own. */
    val home: Path get() = if (dittoSettings || ownHome == null) dittoHome else ownHome

    /** Keeps the settings in dittoCODE's preferences, or the program's own, and reads them again from there. */
    fun chooseDittoSettings(value: Boolean) {
        if (inDitto || value == dittoSettings) return
        dittoSettings = value
        own?.write(SETTINGS_KEY, if (value) IdeSettings.DITTO_ID else OWN)
        reload()
    }

    /** Has the code editors read their settings again from where they are kept now. */
    fun reload() {
        ditto.ide.code.CodeThemes.reload()
        ditto.ide.code.CodeFormat.reload()
        ditto.ide.code.FileLanguages.shared.refresh()
        IntroduceVariableChoices.reload()
    }

    private var dittoKeymap: Keymap<KeyCommand>? by mutableStateOf(null)

    /** The keymap the keys are kept in, read as state: dittoCODE's, read from its keymap file as it stands when chosen, or null for the program's own. */
    val keymap: Keymap<*>?
        get() = if (!dittoKeys) null else dittoKeymap ?: PersonKeymap.of(emptyList<KeyCommand>(), listOf(KeyScope.EVERYWHERE), dittoStore, ditto.ide.keys.KeyPresets.forThisSystem).also { dittoKeymap = it }

    /** Keeps the keys in dittoCODE's keymap, or the program's own. */
    fun chooseDittoKeys(value: Boolean) {
        if (inDitto || value == dittoKeys) return
        // dittoCODE's file read again as it is chosen, with what dittoCODE changed meanwhile.
        dittoKeymap = null
        dittoKeys = value
        own?.write(KEYS_KEY, if (value) IdeSettings.DITTO_ID else OWN)
    }

    private companion object {
        const val SETTINGS_KEY = "ide-settings-from"
        const val KEYS_KEY = "ide-keys-from"
        const val OWN = "own"
    }
}
