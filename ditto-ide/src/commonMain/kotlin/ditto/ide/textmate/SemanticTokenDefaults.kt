package ditto.ide.textmate

/**
 * What VS Code knows of semantic token types before a theme says anything: each type's super type, and the default
 * rules that style a type by the TextMate scopes it probes. VS Code's own (its tokenClassificationRegistry), then those
 * a language's extension contributes (`semanticTokenTypes` and `semanticTokenScopes`), as rust-analyzer's does.
 */
class SemanticTokenDefaults(private val superTypes: Map<String, String>, val rules: List<Rule>) {
    /** A default rule: tokens its [selector] matches are styled as the first of [scopesToProbe] the theme styles. */
    class Rule(val selector: Selector, val scopesToProbe: List<List<String>>)

    /** The type and its super types, the type first. */
    fun hierarchy(type: String): List<String> {
        val out = arrayListOf(type)
        var at = superTypes[type]
        while (at != null && at !in out) {
            out += at
            at = superTypes[at]
        }
        return out
    }

    /** A selector as themes and extensions write one: `type.modifier.modifier:language`, `*` for any type. */
    class Selector(val type: String, val modifiers: List<String>, val language: String?) {
        /** How well it matches a token (VS Code's TokenSelector.match); -1 where it does not. */
        fun match(type: String, modifiers: List<String>, language: String, defaults: SemanticTokenDefaults): Int {
            var score = 0
            if (this.language != null) {
                if (this.language != language) return -1
                score += 10
            }
            if (this.type != "*") {
                val level = defaults.hierarchy(type).indexOf(this.type)
                if (level == -1) return -1
                score += 100 - level
            }
            for (modifier in this.modifiers) if (modifier !in modifiers) return -1
            return score + this.modifiers.size * 100
        }

        companion object {
            /** [text] read as VS Code's parseClassifierString reads it; null where it names no type. */
            fun parse(text: String, defaultLanguage: String? = null): Selector? {
                var k = text.length
                var language = defaultLanguage
                val modifiers = ArrayList<String>()
                for (i in text.indices.reversed()) {
                    val c = text[i]
                    if (c == ':' || c == '.') {
                        val segment = text.substring(i + 1, k)
                        k = i
                        if (c == ':') language = segment else modifiers += segment
                    }
                }
                val type = text.substring(0, k)
                return if (type.isEmpty()) null else Selector(type, modifiers, language)
            }
        }
    }

    companion object {
        private fun rules(language: String?, vararg entries: Pair<String, List<String>>): List<Rule> =
            entries.mapNotNull { (selector, scopes) -> Selector.parse(selector, language)?.let { Rule(it, scopes.map(::listOf)) } }

        /** VS Code's own: its types' scopes and its style defaults (tokenClassificationRegistry.ts). */
        private val VS_CODE: List<Rule> = rules(
            null,
            "comment" to listOf("comment"),
            "string" to listOf("string"),
            "keyword" to listOf("keyword.control"),
            "number" to listOf("constant.numeric"),
            "regexp" to listOf("constant.regexp"),
            "operator" to listOf("keyword.operator"),
            "namespace" to listOf("entity.name.namespace"),
            "type" to listOf("entity.name.type", "support.type"),
            "struct" to listOf("entity.name.type.struct"),
            "class" to listOf("entity.name.type.class", "support.class"),
            "interface" to listOf("entity.name.type.interface"),
            "enum" to listOf("entity.name.type.enum"),
            "typeParameter" to listOf("entity.name.type.parameter"),
            "function" to listOf("entity.name.function", "support.function"),
            "method" to listOf("entity.name.function.member", "support.function"),
            "macro" to listOf("entity.name.function.preprocessor"),
            "variable" to listOf("variable.other.readwrite", "entity.name.variable"),
            "parameter" to listOf("variable.parameter"),
            "property" to listOf("variable.other.property"),
            "enumMember" to listOf("variable.other.enummember"),
            "event" to listOf("variable.other.event"),
            "decorator" to listOf("entity.name.decorator", "entity.name.function"),
            "variable.readonly" to listOf("variable.other.constant"),
            "property.readonly" to listOf("variable.other.constant.property"),
            "type.defaultLibrary" to listOf("support.type"),
            "class.defaultLibrary" to listOf("support.class"),
            "interface.defaultLibrary" to listOf("support.class"),
            "variable.defaultLibrary" to listOf("support.variable", "support.other.variable"),
            "variable.defaultLibrary.readonly" to listOf("support.constant"),
            "property.defaultLibrary" to listOf("support.variable.property"),
            "property.defaultLibrary.readonly" to listOf("support.constant.property"),
            "function.defaultLibrary" to listOf("support.function"),
            "member.defaultLibrary" to listOf("support.function"),
        )

        /** rust-analyzer's VS Code extension's `semanticTokenTypes` super types (editors/code/package.json, release 2026-12-07). */
        private val RUST_SUPER_TYPES: Map<String, String> = mapOf(
            "angle" to "punctuation", "arithmetic" to "operator", "attributeBracket" to "punctuation", "bitwise" to "operator",
            "boolean" to "keyword", "brace" to "punctuation", "bracket" to "punctuation", "builtinAttribute" to "attribute",
            "builtinType" to "type", "character" to "string", "colon" to "punctuation", "comma" to "punctuation",
            "comparison" to "operator", "const" to "variable", "derive" to "attribute", "deriveHelper" to "attribute",
            "dot" to "punctuation", "logical" to "operator", "macroBang" to "punctuation", "parenthesis" to "punctuation",
            "procMacro" to "macro", "operator" to "punctuation", "selfKeyword" to "keyword", "selfTypeKeyword" to "keyword",
            "semicolon" to "punctuation", "static" to "variable", "toolModule" to "decorator", "typeAlias" to "type",
            "union" to "type",
        )

        /** rust-analyzer's VS Code extension's `semanticTokenScopes` for Rust (the same package.json). */
        private val RUST: List<Rule> = rules(
            "rust",
            "attribute" to listOf("meta.attribute.rust"),
            "boolean" to listOf("constant.language.boolean.rust"),
            "builtinType" to listOf("support.type.primitive.rust"),
            "constParameter" to listOf("constant.other.caps.rust"),
            "enum" to listOf("entity.name.type.enum.rust"),
            "formatSpecifier" to listOf("punctuation.section.embedded.rust"),
            "function" to listOf("entity.name.function.rust"),
            "interface" to listOf("entity.name.type.trait.rust"),
            "keyword" to listOf("keyword.other.rust"),
            "keyword.controlFlow" to listOf("keyword.control.rust"),
            "lifetime" to listOf("storage.modifier.lifetime.rust"),
            "macroBang" to listOf("entity.name.function.macro.rust"),
            "method" to listOf("entity.name.function.rust"),
            "struct" to listOf("entity.name.type.struct.rust"),
            "typeAlias" to listOf("entity.name.type.declaration.rust"),
            "union" to listOf("entity.name.type.union.rust"),
            "variable" to listOf("variable.other.rust"),
            "variable.constant" to listOf("variable.other.constant.rust"),
            "*.mutable" to listOf("markup.underline"),
        )

        /** VS Code's, with the extensions dittoCODE stands in for (rust-analyzer's). */
        val standard: SemanticTokenDefaults = SemanticTokenDefaults(mapOf("member" to "method") + RUST_SUPER_TYPES, VS_CODE + RUST)
    }
}
