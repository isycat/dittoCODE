package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import toolkit.appshell.keys.KeyCommand
import toolkit.appshell.keys.KeyScope
import toolkit.appshell.keys.Keymap
import toolkit.appshell.keys.PersonKeymap
import toolkit.files.FilePath
import toolkit.files.Preferences

/**
 * Where the code editors keep the person's settings and keys ([CodeEditorSettings]): for the program running, as it
 * starts. In dittoCODE, its own (`~/.dittocode`); in another program that embeds them, the program's own (as
 * `~/.<its id>`) unless the person chose dittoCODE's (Preferences ▸ Code).
 */
object IdeSettings {
    /** dittoCODE's product id, whose home holds its settings: `~/.dittocode`. */
    const val DITTO_ID = "dittocode"

    /** dittoCODE's home: `~/.dittocode`, or where its preferences' home is named for a test, as dittoCODE's product home reads it. */
    fun dittoHome(): FilePath = dittoHomeDirectory()

    /** The program running's; a test makes one for another program. */
    var current: CodeEditorSettings by mutableStateOf(
        CodeEditorSettings(runningProduct() == DITTO_ID, runCatching { Preferences.shared() }.getOrNull(), programHome(), dittoHome()),
    )

    val inDitto: Boolean get() = current.inDitto
    val dittoSettings: Boolean get() = current.dittoSettings
    val dittoKeys: Boolean get() = current.dittoKeys
    val store: Preferences? get() = current.store
    val home: FilePath get() = current.home
    val keymap: Keymap<*>? get() = current.keymap
    fun chooseDittoSettings(value: Boolean) = current.chooseDittoSettings(value)
    fun chooseDittoKeys(value: Boolean) = current.chooseDittoKeys(value)
}

/**
 * Where a program's code editors keep the person's settings and keys: the program's [own] preferences (in
 * [ownHome]), or dittoCODE's (in [dittoHome]), chosen apart for settings and keys; dittoCODE's are then read and written
 * both ways, a theme chosen in either holding in the other. In dittoCODE ([inDitto]) there is no choice to make.
 */
class CodeEditorSettings(val inDitto: Boolean, private val own: Preferences?, private val ownHome: FilePath?, private val dittoHome: FilePath) {
    /** Whether the settings are dittoCODE's ([chooseDittoSettings]). */
    var dittoSettings: Boolean by mutableStateOf(!inDitto && own?.read(SETTINGS_KEY)?.trim() == IdeSettings.DITTO_ID)
        private set

    /** Whether the keys are dittoCODE's ([chooseDittoKeys]). */
    var dittoKeys: Boolean by mutableStateOf(!inDitto && own?.read(KEYS_KEY)?.trim() == IdeSettings.DITTO_ID)
        private set

    private val dittoStore: Preferences by lazy { preferencesIn(dittoHome.resolve("editor")) }

    /** Where the settings are kept now: dittoCODE's preferences or the program's own. */
    val store: Preferences? get() = if (dittoSettings) dittoStore else own

    /** The home the settings' files are kept in now (imported themes): dittoCODE's or the program's own. */
    val home: FilePath get() = if (dittoSettings || ownHome == null) dittoHome else ownHome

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
        LanguageModule.reloadSettings()
        ditto.ide.code.MiddleButton.reload()
        ditto.ide.code.FileLanguages.shared.refresh()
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

/** Preferences kept in [directory]. */
internal expect fun preferencesIn(directory: FilePath): Preferences

/** dittoCODE's home, `~/.dittocode`, or the one its tests name. */
internal expect fun dittoHomeDirectory(): FilePath

/** The product id of the program running; null where it names none. */
internal expect fun runningProduct(): String?

/** Where the program running keeps the person's own small files; null where it names none. */
internal expect fun programHome(): FilePath?

/**
 * The directories the program is installed in, for what ships beside it (its plugins): the one that holds its own files,
 * and the one that holds the file the person starts, where a single-file program unpacks those elsewhere. None in a browser.
 */
internal expect fun installDirectories(): List<FilePath>
