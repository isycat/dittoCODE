package ditto.ide

import toolkit.files.FilePath
import toolkit.files.Preferences

internal actual fun preferencesIn(directory: FilePath): Preferences = Preferences(directory)

// As the host's Product.home reads a product's: `<ID>_PREFERENCES_HOME`, else `.<id>` in the person's home.
internal actual fun dittoHomeDirectory(): FilePath =
    Disk.environment(IdeSettings.DITTO_ID.uppercase() + "_PREFERENCES_HOME")?.let { FilePath.of(it) } ?: Disk.home.resolve(".${IdeSettings.DITTO_ID}")

internal actual fun runningProduct(): String? = runCatching { toolkit.files.Product.id }.getOrNull()

internal actual fun programHome(): FilePath? = runCatching { Preferences.home() }.getOrNull()

internal actual fun installDirectories(): List<FilePath> =
    toolkit.files.programDirectory()?.let { installDirectories(it, Disk.environment("TOOLKIT_SINGLE_FILE")) }.orEmpty()

/**
 * As [installDirectories], for a program whose files are in [own], given what `TOOLKIT_SINGLE_FILE` says ([single]). A
 * single-file program unpacks into `apps/<name>-<key>` beside itself. A program another one started inherits that one's
 * variable, whose name is not its own.
 */
internal fun installDirectories(own: FilePath, single: String?): List<FilePath> {
    val file = single?.let(FilePath::of)?.takeIf { it.isAbsolute } ?: return listOf(own)
    val name = if (file.extension.equals("exe", ignoreCase = true)) file.nameWithoutExtension else file.name
    val unpacked = own.parent?.name == "apps" && own.name.startsWith("$name-", ignoreCase = Disk.windows)
    return listOfNotNull(own, file.parent.takeIf { unpacked })
}
