package ditto.ide

import toolkit.files.FilePath
import toolkit.files.Preferences
import toolkit.files.filePath
import toolkit.files.path

internal actual fun preferencesIn(directory: FilePath): Preferences = Preferences(directory.path)

internal actual fun dittoHomeDirectory(): FilePath =
    (System.getProperty("${IdeSettings.DITTO_ID}.preferences.home")?.let { java.nio.file.Path.of(it) } ?: java.nio.file.Path.of(System.getProperty("user.home"), ".${IdeSettings.DITTO_ID}")).filePath

internal actual fun runningProduct(): String? = runCatching { toolkit.files.Product.id }.getOrNull()

internal actual fun programHome(): FilePath? = runCatching { Preferences.home().filePath }.getOrNull()
