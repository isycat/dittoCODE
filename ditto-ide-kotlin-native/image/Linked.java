import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.jar.JarFile;

/**
 * Writes ktlint's classes as ditto-ide links them to the Kotlin compiler as it runs (KtlintClasses in Ktlint.kt), which a
 * native image, whose classes are all made ahead, takes from its class path instead: {@code java -javaagent:<this>
 * -cp <class path> Linked <directory> <ktlint's jars>...}.
 */
public final class Linked {
    private static final String LOADER = "ditto.ide.code.kotlin.KtlintClasses", ENGINE = "ditto.ide.code.kotlin.Ktlint";
    private static volatile Path to;

    public static void premain(String argument, Instrumentation instrumentation) {
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
                if (loader != null && loader.getClass().getName().equals(LOADER)) try {
                    Path file = to.resolve(name + ".class");
                    Files.createDirectories(file.getParent());
                    Files.write(file, bytes);
                } catch (Exception failure) {
                    failure.printStackTrace();
                    System.exit(1);
                }
                return null;
            }
        });
    }

    public static void main(String[] arguments) throws Exception {
        to = Path.of(arguments[0]);
        var constructor = Class.forName(LOADER).getDeclaredConstructor(ClassLoader.class);
        constructor.setAccessible(true);
        var loader = (ClassLoader) constructor.newInstance(Linked.class.getClassLoader());
        loader.loadClass(ENGINE);
        int linked = 1;
        for (int at = 1; at < arguments.length; at++) try (var jar = new JarFile(arguments[at])) {
            for (var entry : jar.stream().filter(it -> it.getName().startsWith("com/pinterest/ktlint/") && it.getName().endsWith(".class")).toList()) {
                loader.loadClass(entry.getName().replace(".class", "").replace('/', '.'));
                linked++;
            }
        }
        System.out.println(linked + " of ktlint's classes linked");
    }
}
