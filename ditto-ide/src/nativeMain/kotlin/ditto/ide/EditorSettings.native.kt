package ditto.ide

import toolkit.files.FilePath
import toolkit.files.Preferences

internal actual object EditorSettings {
    actual val store: Preferences? by lazy { runCatching { Preferences.shared() }.getOrNull() }

    actual val home: FilePath get() = Preferences.home()
    actual val productId: String get() = "dittocode"
}
