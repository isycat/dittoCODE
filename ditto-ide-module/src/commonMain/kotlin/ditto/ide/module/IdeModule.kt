package ditto.ide.module

import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.FileDocumentType
import toolkit.text.SourceText
import ditto.ide.FileMark
import ditto.ide.codePage
import ditto.ide.IdeKeys
import ditto.ide.code.CodeThemes
import toolkit.ui.FileIcon
import toolkit.ui.FileIcons
import toolkit.ui.Icons

/**
 * The IDE as an editor module (editor-module-api): any host that runs editor modules, the standalone IDE, dittoCAD or
 * a game engine's editor, embeds the IDE by having this module on its class path. Every text file no other module takes
 * opens as a code document ([IdeTab]), in its language, with the IDE's keys, analysis and themes; the code theme is a
 * page of the host's Preferences. Found by the host as it starts (`META-INF/services/com.isycat.editormodule.extension.EditorExtension`).
 */
class IdeModule : EditorExtension {
    // dittoCODE's languages given to the editor as the host makes its modules, before any reads a language.
    init {
        DittoLanguages.install()
    }

    override val id: String = "ditto.ide"

    override val name: SourceText = "Code"

    override val apiVersion: String = com.isycat.editormodule.extension.EditorModuleApi.VERSION

    override fun install(host: EditorExtensionHost) {
        // The code theme and its colouring of every language made ready as the host starts, off the interface's thread,
        // so the first code document shows in it already coloured.
        CodeThemes.ensureLoaded()
        host.keys(IdeKeys.all + FileCommand.entries.mapNotNull { it.declaration })
        // Kept in dittoCODE's keymap where the person chose its keys (Preferences ▸ Code).
        host.keysKeptIn { ditto.ide.IdeSettings.keymap }
        // IntelliJ IDEA's and VS Code's keys for the code editors and the shared commands, offered on the host's first start.
        host.keyPresets(ditto.ide.keys.KeyPresets.forThisSystem)
        host.preferences(codePage())
        host.files(CodeFiles)
        // The directory's files at the left, in a host that works in a directory.
        host.panel(FilesPanel)
        // Quick search shows a file as the tree does.
        FileIcons.of = { file -> FileMark.of(file).let { FileIcon(it.icon, it.color) } }
        host.layer { place -> IdeLayer(place) }
    }

    /** Text files: any a host's other modules do not take, as a text editor opens them. */
    private object CodeFiles : FileDocumentType {
        override val id: String = "ditto.ide.code"
        override val name: SourceText = "Text files"
        override val icon = Icons.Code
        override val extensions: List<String> = emptyList()

        override suspend fun open(context: DocumentContext, file: toolkit.files.FilePath): EditorDocument? {
            if (!ditto.ide.Disk.exists(file)) throw IllegalArgumentException("file not found")
            return IdeCode.of(context).open(file)
        }

        /** An empty text file, never saved, as a text editor's New makes. */
        override fun new(context: DocumentContext): EditorDocument = IdeCode.of(context).untitled()

        /** Unsaved text a crash left, never saved until the person says where. */
        override suspend fun recover(context: DocumentContext, copy: toolkit.files.FilePath, file: toolkit.files.FilePath?): EditorDocument =
            IdeCode.of(context).recovered(context.files.read(copy), file)
    }
}
