import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.code.CodeEditor
import ditto.ide.module.IdeCode
import ditto.ide.module.ProjectRoot

/** The classes of the modules a program names in its own code. */
val used = listOf(CodeEditor::class, CodeDocuments::class, CodeDocument::class, IdeCode::class, ProjectRoot::class)
