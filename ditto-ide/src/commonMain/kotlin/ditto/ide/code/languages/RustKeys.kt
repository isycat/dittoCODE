package ditto.ide.code.languages

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import ditto.ide.code.SemanticTokenClass
import ditto.ide.code.SemanticTokenClasses

/**
 * Rust's kinds of text as JetBrains' Rust plugin names them (`org.rust.*`, RsColor in intellij-rust, MIT), each falling
 * back as it does, so a JetBrains scheme colours Rust as it colours it there: rust-analyzer's semantic tokens are laid
 * on as these keys where a scheme's keys colour the text. Kinds the grammar already colours (keywords, strings,
 * comments, punctuation) are left to it.
 */
object RustKeys {
    private fun key(name: String, fallback: HighlightKey) = HighlightKey.of("org.rust.$name", fallback)

    val VARIABLE = key("VARIABLE", DefaultKeys.IDENTIFIER)
    val MUT_BINDING = key("MUT_BINDING", DefaultKeys.IDENTIFIER)
    val FIELD = key("FIELD", DefaultKeys.INSTANCE_FIELD)
    val CONSTANT = key("CONSTANT", DefaultKeys.CONSTANT)
    val STATIC = key("STATIC", VARIABLE)
    val MUT_STATIC = key("MUT_STATIC", MUT_BINDING)

    val FUNCTION = key("FUNCTION", DefaultKeys.FUNCTION_DECLARATION)
    val METHOD = key("METHOD", DefaultKeys.INSTANCE_METHOD)
    val ASSOC_FUNCTION = key("ASSOC_FUNCTION", DefaultKeys.STATIC_METHOD)
    val FUNCTION_CALL = key("FUNCTION_CALL", DefaultKeys.FUNCTION_CALL)
    val METHOD_CALL = key("METHOD_CALL", DefaultKeys.FUNCTION_CALL)
    val ASSOC_FUNCTION_CALL = key("ASSOC_FUNCTION_CALL", DefaultKeys.STATIC_METHOD)
    val MACRO = key("MACRO", DefaultKeys.IDENTIFIER)

    val PARAMETER = key("PARAMETER", DefaultKeys.PARAMETER)
    val MUT_PARAMETER = key("MUT_PARAMETER", DefaultKeys.PARAMETER)
    val SELF_PARAMETER = key("SELF_PARAMETER", DefaultKeys.KEYWORD)
    val LIFETIME = key("LIFETIME", DefaultKeys.IDENTIFIER)
    val TYPE_PARAMETER = key("TYPE_PARAMETER", DefaultKeys.IDENTIFIER)
    val CONST_PARAMETER = key("CONST_PARAMETER", DefaultKeys.CONSTANT)

    val PRIMITIVE_TYPE = key("PRIMITIVE_TYPE", DefaultKeys.KEYWORD)
    val STRUCT = key("STRUCT", DefaultKeys.CLASS_NAME)
    val UNION = key("UNION", DefaultKeys.CLASS_NAME)
    val TRAIT = key("TRAIT", DefaultKeys.INTERFACE_NAME)
    val ENUM = key("ENUM", DefaultKeys.CLASS_NAME)
    val ENUM_VARIANT = key("ENUM_VARIANT", DefaultKeys.STATIC_FIELD)
    val TYPE_ALIAS = key("TYPE_ALIAS", DefaultKeys.CLASS_NAME)
    val CRATE = key("CRATE", DefaultKeys.IDENTIFIER)
    val MODULE = key("MODULE", DefaultKeys.IDENTIFIER)

    val KEYWORD_UNSAFE = key("KEYWORD_UNSAFE", DefaultKeys.KEYWORD)
    val VALID_STRING_ESCAPE = key("VALID_STRING_ESCAPE", DefaultKeys.VALID_STRING_ESCAPE)
    val INVALID_STRING_ESCAPE = key("INVALID_STRING_ESCAPE", DefaultKeys.INVALID_STRING_ESCAPE)
    val FORMAT_SPECIFIER = key("FORMAT_SPECIFIER", DefaultKeys.TEXT)
    val Q_OPERATOR = key("Q_OPERATOR", DefaultKeys.KEYWORD)
    val ATTRIBUTE = key("ATTRIBUTE", DefaultKeys.METADATA)

    /** The key a semantic token of [token]'s class is coloured by; null where the grammar's colour stands. */
    fun of(token: SemanticTokenClass): HighlightKey? {
        val m = token.modifiers
        return when (token.type) {
            "variable" -> if ("mutable" in m) MUT_BINDING else VARIABLE
            "parameter" -> if ("mutable" in m) MUT_PARAMETER else PARAMETER
            "selfKeyword" -> SELF_PARAMETER
            "property" -> FIELD
            "const" -> CONSTANT
            "static" -> if ("mutable" in m) MUT_STATIC else STATIC
            "function" -> when {
                "declaration" in m -> if ("associated" in m) ASSOC_FUNCTION else FUNCTION
                else -> if ("associated" in m) ASSOC_FUNCTION_CALL else FUNCTION_CALL
            }
            "method" -> if ("declaration" in m) METHOD else METHOD_CALL
            "macro", "macroBang" -> MACRO
            "lifetime" -> LIFETIME
            "typeParameter" -> TYPE_PARAMETER
            "constParameter" -> CONST_PARAMETER
            "builtinType" -> PRIMITIVE_TYPE
            "struct" -> STRUCT
            "union" -> UNION
            "interface" -> TRAIT
            "enum" -> ENUM
            "enumMember" -> ENUM_VARIANT
            "typeAlias" -> TYPE_ALIAS
            "namespace" -> if ("crateRoot" in m) CRATE else MODULE
            "keyword" -> if ("unsafe" in m) KEYWORD_UNSAFE else null
            "escapeSequence" -> VALID_STRING_ESCAPE
            "invalidEscapeSequence" -> INVALID_STRING_ESCAPE
            "formatSpecifier" -> FORMAT_SPECIFIER
            "operator" -> if ("controlFlow" in m) Q_OPERATOR else null
            "attribute", "builtinAttribute", "attributeBracket", "derive", "deriveHelper", "decorator" -> ATTRIBUTE
            else -> null
        }
    }

    /** Semantic marks (`[start, end, class id]` triples by line) as marks of these keys, the grammar's kinds left out. */
    fun marks(lines: List<IntArray?>): List<IntArray?> = lines.map { line ->
        if (line == null) return@map null
        val out = ArrayList<Int>(line.size)
        for (i in 0 until line.size / 3) {
            val key = of(SemanticTokenClasses.byId(line[i * 3 + 2])) ?: continue
            out += line[i * 3]; out += line[i * 3 + 1]; out += key.id
        }
        out.toIntArray()
    }
}
