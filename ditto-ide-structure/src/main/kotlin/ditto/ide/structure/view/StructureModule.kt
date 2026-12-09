package ditto.ide.structure.view

import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import toolkit.text.SourceText

/**
 * The structure view as an editor module: its panel ([StructurePanel]) in any host on the editor-module API that has
 * this module on its class path, found as the host starts
 * (`META-INF/services/com.isycat.editormodule.extension.EditorExtension`).
 */
class StructureModule : EditorExtension {
    override val id: String = "ditto.ide.structure"

    override val name: SourceText = "Structure"

    override val apiVersion: String = com.isycat.editormodule.extension.EditorModuleApi.VERSION

    override fun install(host: EditorExtensionHost) {
        host.panel(StructurePanel)
    }
}
