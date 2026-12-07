package ditto.ide.code

/**
 * The kinds of text every language's own fall back to, named and falling back as JetBrains IDEs' do
 * (`DefaultLanguageHighlighterColors`, read from IntelliJ IDEA 2025.3's own classes), so a JetBrains scheme colours
 * moonshine's code as it colours its own. [TEXT] is the editor's plain text, its colour and background.
 */
object DefaultKeys {
    val TEXT = HighlightKey.of("TEXT")

    val TEMPLATE_LANGUAGE_COLOR = HighlightKey.of("DEFAULT_TEMPLATE_LANGUAGE_COLOR", TEXT)
    val IDENTIFIER = HighlightKey.of("DEFAULT_IDENTIFIER", TEXT)
    val NUMBER = HighlightKey.of("DEFAULT_NUMBER")
    val KEYWORD = HighlightKey.of("DEFAULT_KEYWORD")
    val STRING = HighlightKey.of("DEFAULT_STRING")
    val BLOCK_COMMENT = HighlightKey.of("DEFAULT_BLOCK_COMMENT")
    val LINE_COMMENT = HighlightKey.of("DEFAULT_LINE_COMMENT")
    val DOC_COMMENT = HighlightKey.of("DEFAULT_DOC_COMMENT")
    val OPERATION_SIGN = HighlightKey.of("DEFAULT_OPERATION_SIGN")
    val BRACES = HighlightKey.of("DEFAULT_BRACES")
    val DOT = HighlightKey.of("DEFAULT_DOT")
    val SEMICOLON = HighlightKey.of("DEFAULT_SEMICOLON")
    val COMMA = HighlightKey.of("DEFAULT_COMMA")
    val PARENTHESES = HighlightKey.of("DEFAULT_PARENTHS")
    val BRACKETS = HighlightKey.of("DEFAULT_BRACKETS")
    val LABEL = HighlightKey.of("DEFAULT_LABEL", IDENTIFIER)
    val CONSTANT = HighlightKey.of("DEFAULT_CONSTANT", IDENTIFIER)
    val LOCAL_VARIABLE = HighlightKey.of("DEFAULT_LOCAL_VARIABLE", IDENTIFIER)
    val REASSIGNED_LOCAL_VARIABLE = HighlightKey.of("DEFAULT_REASSIGNED_LOCAL_VARIABLE", LOCAL_VARIABLE)
    val GLOBAL_VARIABLE = HighlightKey.of("DEFAULT_GLOBAL_VARIABLE", IDENTIFIER)
    val FUNCTION_DECLARATION = HighlightKey.of("DEFAULT_FUNCTION_DECLARATION", IDENTIFIER)
    val FUNCTION_CALL = HighlightKey.of("DEFAULT_FUNCTION_CALL", IDENTIFIER)
    val PARAMETER = HighlightKey.of("DEFAULT_PARAMETER", IDENTIFIER)
    val REASSIGNED_PARAMETER = HighlightKey.of("DEFAULT_REASSIGNED_PARAMETER", PARAMETER)
    val CLASS_NAME = HighlightKey.of("DEFAULT_CLASS_NAME", IDENTIFIER)
    val INTERFACE_NAME = HighlightKey.of("DEFAULT_INTERFACE_NAME", IDENTIFIER)
    val CLASS_REFERENCE = HighlightKey.of("DEFAULT_CLASS_REFERENCE", IDENTIFIER)
    val INSTANCE_METHOD = HighlightKey.of("DEFAULT_INSTANCE_METHOD", FUNCTION_DECLARATION)
    val INSTANCE_FIELD = HighlightKey.of("DEFAULT_INSTANCE_FIELD", IDENTIFIER)
    val STATIC_METHOD = HighlightKey.of("DEFAULT_STATIC_METHOD", FUNCTION_DECLARATION)
    val STATIC_FIELD = HighlightKey.of("DEFAULT_STATIC_FIELD", IDENTIFIER)
    val DOC_COMMENT_MARKUP = HighlightKey.of("DEFAULT_DOC_MARKUP")
    val DOC_COMMENT_TAG = HighlightKey.of("DEFAULT_DOC_COMMENT_TAG")
    val DOC_COMMENT_TAG_VALUE = HighlightKey.of("DEFAULT_DOC_COMMENT_TAG_VALUE")
    val VALID_STRING_ESCAPE = HighlightKey.of("DEFAULT_VALID_STRING_ESCAPE")
    val INVALID_STRING_ESCAPE = HighlightKey.of("DEFAULT_INVALID_STRING_ESCAPE")
    val PREDEFINED_SYMBOL = HighlightKey.of("DEFAULT_PREDEFINED_SYMBOL", IDENTIFIER)
    val HIGHLIGHTED_REFERENCE = HighlightKey.of("DEFAULT_HIGHLIGHTED_REFERENCE", STRING)
    val METADATA = HighlightKey.of("DEFAULT_METADATA", TEXT)
    val MARKUP_TAG = HighlightKey.of("DEFAULT_TAG", TEXT)
    val MARKUP_ATTRIBUTE = HighlightKey.of("DEFAULT_ATTRIBUTE", IDENTIFIER)
    val MARKUP_ENTITY = HighlightKey.of("DEFAULT_ENTITY", IDENTIFIER)

    /** Text that is not what it should be: a lexer's bad character, as JetBrains' `BAD_CHARACTER`. */
    val BAD_CHARACTER = HighlightKey.of("BAD_CHARACTER")
}
