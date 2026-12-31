package ditto.ide.app

import toolkit.shell.AppIcons
import toolkit.shell.FileOpener
import toolkit.shell.RegistryValue
import toolkit.shell.WindowsAssociations
import toolkit.shell.WindowsRegistry
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/**
 * Installs dittoCODE's light folded-page document icon (hicolor MIME PNGs) on Linux for [IdeFiles]'s own MIME entries,
 * without ever taking file ownership or registering thumbnail overrides.
 */
object IdeDocumentIcons {
    /** Installs the per-user document icon on Linux; on Windows, takes the old one out of AppData. */
    fun install(app: FileOpener, os: String = System.getProperty("os.name").orEmpty()) {
        when {
            os.startsWith("Windows") -> leaveWindowsAppData(app)
            !os.startsWith("Mac") -> installLinux(app)
        }
    }

    /** Windows' document icon is the host's to register; only what an earlier dittoCODE left in AppData is taken out. */
    private fun leaveWindowsAppData(app: FileOpener) {
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: return
        val registry = WindowsRegistry()
        leaveAppData(local, documentClasses(listOf(app)), object : OldIconSystem {
            override fun isFile(path: String) = Files.isRegularFile(Path.of(path))
            override fun read(key: String) = registry.read(key)
            override fun write(key: String, value: String) = registry.write(listOf(RegistryValue(key, null, value)))
            override fun delete(path: String) {
                // A directory with something in it stays.
                runCatching { Files.deleteIfExists(Path.of(path)) }
            }
            override fun changed() {
                runCatching { WindowsAssociations.shellAssociationsChanged() }
            }
        })
    }

    private fun installLinux(app: FileOpener) {
        val data = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?: Path.of(System.getProperty("user.home"), ".local", "share")
        val iconName = "${toolkit.files.Product.id}-${app.id}-document"
        val mark = DittoCode.markOnly(512)
        var changed = false
        for (size in DocumentIconArt.LINUX_SIZES) {
            val img = DocumentIconArt.render(mark, size)
            val bytes = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
            val target = data.resolve("icons/hicolor/${size}x$size/mimetypes/$iconName.png")
            if (!Files.isRegularFile(target) || !runCatching { Files.readAllBytes(target).contentEquals(bytes) }.getOrDefault(false)) {
                Files.createDirectories(target.parent)
                Files.write(target, bytes)
                changed = true
            }
        }
        if (changed) {
            runCatching {
                ProcessBuilder("gtk-update-icon-cache", "-f", "-t", data.resolve("icons/hicolor").toString())
                    .redirectErrorStream(true).start().waitFor()
            }
        }
    }
}
