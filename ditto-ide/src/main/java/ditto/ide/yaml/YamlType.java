package ditto.ide.yaml;

/** A kind of YAML token or tree node, as IntelliJ IDEA's YAML plugin names them (its YAMLElementType). */
public final class YamlType {
  private static int made;

  public final String name;

  /** Its own bit, so a set of kinds is a mask (YamlTypes): there are fewer than 64. */
  public final long bit;

  public YamlType(String name) {
    this.name = name;
    synchronized (YamlType.class) {
      if (made == 64) throw new IllegalStateException("more than 64 YAML kinds");
      bit = 1L << made++;
    }
  }

  @Override
  public String toString() {
    return name;
  }
}
