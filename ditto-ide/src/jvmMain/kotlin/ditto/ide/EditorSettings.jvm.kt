package ditto.ide

import toolkit.files.FilePath
import toolkit.files.Preferences

internal actual object EditorSettings {
    actual val store: Preferences? get() = IdeSettings.store

    actual val home: FilePath get() = IdeSettings.home
    actual val productId: String get() = runCatching { toolkit.files.Product.id }.getOrNull() ?: IdeSettings.DITTO_ID
}
