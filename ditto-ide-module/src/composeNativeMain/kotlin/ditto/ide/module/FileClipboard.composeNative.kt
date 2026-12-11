package ditto.ide.module

import androidx.compose.ui.platform.systemClipboard as hostClipboard
import toolkit.files.FilePath

// The files as a file list on the clipboard the native window's host gives (Windows' CF_HDROP, X11's text/uri-list), so
// Explorer, Nautilus, Dolphin and the rest paste what is copied here and what they copied pastes here. Where the host
// has no clipboard (a run with no window) the files stay in the process.
actual object FileClipboard {
    private var held: List<FilePath> = emptyList()

    actual fun copy(paths: List<FilePath>) {
        held = paths
        hostClipboard?.setFiles(paths.map { it.text })
    }

    actual fun paths(): List<FilePath> = hostClipboard?.files()?.map { FilePath.of(it) } ?: held
}
