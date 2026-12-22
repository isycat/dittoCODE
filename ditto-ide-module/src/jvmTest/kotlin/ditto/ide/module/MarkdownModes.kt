package ditto.ide.module

import com.isycat.editormodule.ui.DocumentMode
import ditto.ide.CodeDocument
import ditto.ide.markdown.MarkdownBarState
import ditto.ide.markdown.MarkdownModule

/** A Markdown document's ways, as its bar names them: its Live and Preview views, or its source. */
internal enum class MarkdownMode(val view: String?) { LIVE("Live"), PREVIEW("Preview"), SOURCE(null) }

/** The way [CodeDocument] shows now, chosen as its bar chooses it. */
internal var CodeDocument.markdownMode: MarkdownMode
    get() = when (val now = checkNotNull(modes) { "$name has no views" }.mode) {
        DocumentMode.Source -> MarkdownMode.SOURCE
        DocumentMode.Split -> error("$name shows Split")
        is DocumentMode.View -> MarkdownMode.entries.first { it.view == now.view.name }
    }
    set(value) {
        val modes = checkNotNull(modes) { "$name has no views" }
        modes.choose(value.view?.let { name -> DocumentMode.View(modes.views.first { it.name == name }) } ?: DocumentMode.Source)
    }

/** The selection bar over the document's text ([MarkdownModule.bar]). */
internal val CodeDocument.bar: MarkdownBarState get() = MarkdownModule.bar(this)
