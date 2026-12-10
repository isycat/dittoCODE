package ditto.ide

import toolkit.files.FilePath
import toolkit.files.Preferences

internal actual fun preferencesIn(directory: FilePath): Preferences = Preferences(directory)

// As the host's Product.home reads a product's: `<ID>_PREFERENCES_HOME`, else `.<id>` in the person's home.
internal actual fun dittoHomeDirectory(): FilePath =
    Disk.environment(IdeSettings.DITTO_ID.uppercase() + "_PREFERENCES_HOME")?.let { FilePath.of(it) } ?: Disk.home.resolve(".${IdeSettings.DITTO_ID}")

internal actual fun runningProduct(): String? = runCatching { toolkit.files.Product.id }.getOrNull()

internal actual fun programHome(): FilePath? = runCatching { Preferences.home() }.getOrNull()
