package ditto.ide.yaml;

/**
 * The tokens IntelliJ IDEA's YAML lexer makes (its YAMLTokenTypes, idea/253.30387.90, Apache 2.0), which {@link YamlLexer}
 * returns.
 */
public interface YamlTokenTypes {
  YamlType COMMENT = new YamlType("comment");
  YamlType WHITESPACE = new YamlType("whitespace");
  YamlType INDENT = new YamlType("indent");
  YamlType EOL = new YamlType("Eol");
  YamlType SCALAR_EOL = new YamlType("block scalar EOL");
  YamlType LBRACE = new YamlType("{");
  YamlType RBRACE = new YamlType("}");
  YamlType LBRACKET = new YamlType("[");
  YamlType RBRACKET = new YamlType("]");
  YamlType COMMA = new YamlType(",");
  YamlType COLON = new YamlType(":");
  YamlType QUESTION = new YamlType("?");
  YamlType AMPERSAND = new YamlType("&");
  YamlType STAR = new YamlType("*");
  YamlType DOCUMENT_MARKER = new YamlType("---");
  YamlType DOCUMENT_END = new YamlType("...");
  YamlType SEQUENCE_MARKER = new YamlType("-");
  YamlType TAG = new YamlType("tag");
  YamlType SCALAR_KEY = new YamlType("scalar key");
  YamlType TEXT = new YamlType("text");
  YamlType SCALAR_STRING = new YamlType("scalar string");
  YamlType SCALAR_DSTRING = new YamlType("scalar dstring");
  YamlType SCALAR_LIST = new YamlType("scalar list");
  YamlType SCALAR_TEXT = new YamlType("scalar text");
  YamlType ANCHOR = new YamlType("anchor");
  YamlType ALIAS = new YamlType("alias");
}
