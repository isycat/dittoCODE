package ditto.ide.yaml

/**
 * The tokens IntelliJ IDEA's YAML lexer makes (its YAMLTokenTypes, idea/253.30387.90, Apache 2.0), which [YamlLexer]
 * returns.
 */
object YamlTokenTypes {
    val COMMENT = YamlType("comment")
    val WHITESPACE = YamlType("whitespace")
    val INDENT = YamlType("indent")
    val EOL = YamlType("Eol")
    val SCALAR_EOL = YamlType("block scalar EOL")
    val LBRACE = YamlType("{")
    val RBRACE = YamlType("}")
    val LBRACKET = YamlType("[")
    val RBRACKET = YamlType("]")
    val COMMA = YamlType(",")
    val COLON = YamlType(":")
    val QUESTION = YamlType("?")
    val AMPERSAND = YamlType("&")
    val STAR = YamlType("*")
    val DOCUMENT_MARKER = YamlType("---")
    val DOCUMENT_END = YamlType("...")
    val SEQUENCE_MARKER = YamlType("-")
    val TAG = YamlType("tag")
    val SCALAR_KEY = YamlType("scalar key")
    val TEXT = YamlType("text")
    val SCALAR_STRING = YamlType("scalar string")
    val SCALAR_DSTRING = YamlType("scalar dstring")
    val SCALAR_LIST = YamlType("scalar list")
    val SCALAR_TEXT = YamlType("scalar text")
    val ANCHOR = YamlType("anchor")
    val ALIAS = YamlType("alias")
}
