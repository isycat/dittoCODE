package ditto.ide.java

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.ServerDocumentAnalysis
import ditto.ide.code.CodeFormat
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.ProgramFormatter
import ditto.ide.code.findClangFormat
import ditto.ide.code.languages.KeyGrammars
import kotlinx.coroutines.CoroutineScope
import toolkit.text.SourceText

/**
 * Java, as VS Code's Java support knows it: `.java` files, coloured through its grammar, commented with `//` and
 * `/* */`, folded by indentation and by `// region` and `// <editor-fold>` markers.
 */
object JavaLanguage : Language("java", "Java", "java", "jav") {
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*//\\s*(?:(?:#?region\\b)|(?:<editor-fold\\b))") to Regex("^\\s*//\\s*(?:(?:#?endregion\\b)|(?:</editor-fold>))"))

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

// The style of a file under no `.clang-format`: IntelliJ's indents, four and eight, and the line breaks left as written.
private const val JAVA_STYLE = "{BasedOnStyle: Google, IndentWidth: 4, ContinuationIndentWidth: 8, ColumnLimit: 0}"

private val clangFormat = ProgramFormatter("clang-format", command = { path, _ ->
    val styled = generateSequence(path?.parent) { it.parent }.any { ditto.ide.Disk.exists(it.resolve(".clang-format")) || ditto.ide.Disk.exists(it.resolve("_clang_format")) }
    listOf(
        findClangFormat() ?: "clang-format",
        "--assume-filename=" + (path?.text ?: "File.java"),
        "--style=" + if (styled) "file" else JAVA_STYLE,
    )
})

/** Java's module: its language and grammar, its analysis from javac and its formatter clang-format. */
object JavaModule : LanguageModule(JavaLanguage) {
    override val grammars: List<String> get() = listOf("java")

    override val formatting: SourceText get() = "Formatted with clang-format: the file's .clang-format, else four-space indents with its lines left as written"

    override fun formatter(language: Language): CodeFormat.Formatter = clangFormat

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, JavaServers)
}
