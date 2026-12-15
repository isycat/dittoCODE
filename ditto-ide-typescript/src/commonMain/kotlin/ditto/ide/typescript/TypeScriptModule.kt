package ditto.ide.typescript

import ditto.ide.LanguageModule
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.languages.KeyGrammars

// As VS Code folds a language with no folding of its own: by indentation, and by `// region` markers.
private fun scriptFolding() = IndentFolding(markers = Regex("^\\s*//\\s*#?region\\b") to Regex("^\\s*//\\s*#?endregion\\b"))

/**
 * A language of VS Code's TypeScript and JavaScript support, coloured through its grammar, commented with `//` and
 * `/* */`, quoting with `"`, `'` and the backtick, folded by indentation and by `// region` markers.
 */
sealed class ScriptLanguage(id: String, name: String, vararg extensions: String) : Language(id, name, *extensions) {
    override val quotes: String get() = "\"'`"
    override val folding: IndentFolding = scriptFolding()

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** TypeScript: `.ts`, `.cts` and `.mts`. */
object TypeScriptLanguage : ScriptLanguage("typescript", "TypeScript", "ts", "cts", "mts")

/** TypeScript with JSX: `.tsx`. */
object TypeScriptReactLanguage : ScriptLanguage("typescriptreact", "TypeScript JSX", "tsx")

/** JavaScript: `.js`, `.mjs`, `.cjs`, `.es6` and `.pac`, and `jakefile`. */
object JavaScriptLanguage : ScriptLanguage("javascript", "JavaScript", "js", "es6", "mjs", "cjs", "pac") {
    override val fileNames: List<String> get() = listOf("jakefile")
}

/** JavaScript with JSX: `.jsx`. */
object JavaScriptReactLanguage : ScriptLanguage("javascriptreact", "JavaScript JSX", "jsx")

/** TypeScript's and JavaScript's module: their languages and grammars. */
object TypeScriptModule : LanguageModule(TypeScriptLanguage, TypeScriptReactLanguage, JavaScriptLanguage, JavaScriptReactLanguage) {
    override val grammars: List<String> get() = listOf("typescript", "javascript")
}
