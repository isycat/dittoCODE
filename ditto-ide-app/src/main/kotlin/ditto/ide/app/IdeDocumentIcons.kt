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
 * Installs dittoCODE's light folded-page document icon (`dittocode-doc.ico` on Windows, hicolor MIME PNGs on Linux)
 * for [IdeFiles]'s own ProgIds / MIME entries without ever taking file ownership or registering thumbnail overrides.
 */
object IdeDocumentIcons {
    /** Installs the per-user document icon and updates dittoCODE's own ProgId `DefaultIcon` values on Windows/Linux. */
    fun install(app: FileOpener, os: String = System.getProperty("os.name").orEmpty()) {
        when {
            os.startsWith("Windows") -> installWindows(app)
            !os.startsWith("Mac") -> installLinux(app)
        }
    }

    private fun installWindows(app: FileOpener) {
        val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?: Path.of(System.getProperty("user.home"), "AppData", "Local")
        val target = base.resolve("ditto").resolve("icons").resolve("${DittoCodeIcons.NAME}-doc.ico")
        val mark = DittoCode.markOnly(512)
        val icoBytes = AppIcons.ico(DocumentIconArt.ICO_SIZES.map { DocumentIconArt.render(mark, it) })
        if (!Files.isRegularFile(target) || !runCatching { Files.readAllBytes(target).contentEquals(icoBytes) }.getOrDefault(false)) {
            Files.createDirectories(target.parent)
            runCatching { Files.write(target, icoBytes) }
        }
        if (!Files.isRegularFile(target)) return
        val iconValue = "\"$target\",0"
        val reg = WindowsRegistry()
        val stale = app.fileTypes.mapNotNull { type ->
            val progId = WindowsAssociations.progId(app, type)
            if (reg.read(progId) == null || reg.read("$progId\\DefaultIcon") == iconValue) null
            else RegistryValue("$progId\\DefaultIcon", null, iconValue)
        }
        if (stale.isNotEmpty()) {
            reg.write(stale)
            runCatching { WindowsAssociations.shellAssociationsChanged() }
        }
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
