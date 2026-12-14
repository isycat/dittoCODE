package ditto.ide.modules

import ditto.ide.LanguageModule
import ditto.ide.StructureNode
import ditto.ide.code.CodeFormat
import ditto.ide.code.Language
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.markdown.MarkdownFormat
import ditto.ide.markdown.MarkdownOutline

/** Markdown: formatted as Markdown All in One formats it, outlined by its headings. */
object MarkdownModule : LanguageModule(MarkdownLanguage) {
    override fun formatter(language: Language): CodeFormat.Formatter = MarkdownFormat
    override val outline: (String) -> List<StructureNode> get() = MarkdownOutline::of
}
