package ditto.ide.yaml;

/** A kind of YAML token or tree node, as IntelliJ IDEA's YAML plugin names them (its YAMLElementType). */
public final class YamlType {
  public final String name;

  public YamlType(String name) {
    this.name = name;
  }

  @Override
  public String toString() {
    return name;
  }
}
