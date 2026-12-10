package ditto.ide

import toolkit.files.FilePath
import toolkit.files.Preferences
import toolkit.files.filePath

internal actual object EditorSettings {
    actual val store: Preferences? get() = IdeSettings.store

    actual val home: FilePath get() = IdeSettings.home.filePath
    actual val productId: String get() = runCatching { toolkit.files.Product.id }.getOrNull() ?: IdeSettings.DITTO_ID
}
