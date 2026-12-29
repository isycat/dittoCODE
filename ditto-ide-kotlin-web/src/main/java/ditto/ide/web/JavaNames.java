package ditto.ide.web;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * The names Kotlin code compiled for Java uses without an import, or on Kotlin's own types, that a page's standard library has not:
 * {@code java.lang}'s classes, what Kotlin's standard library for Java declares, and Java's members of the types both know. Written
 * to a file before the image is built: {@code JavaNames <kotlin-stdlib's jar> <file>}.
 */
public final class JavaNames {
    private static final Set<String> ALL = new TreeSet<>();
    private static final Pattern IMPORTED = Pattern.compile("kotlin/(?:(?:annotation|collections|comparisons|io|ranges|sequences|text|jvm)/)?(\\w+)\\.class");

    public static void main(String[] args) throws IOException, ClassNotFoundException {
        try (var classes = Files.list(Path.of(URI.create("jrt:/java.base/java/lang"))); var library = new ZipFile(args[0])) {
            for (var file : classes.toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".class") && name.indexOf('$') < 0 && name.indexOf('-') < 0) ALL.add(name.substring(0, name.length() - 6));
            }
            for (var entry : library.stream().toList()) {
                var found = IMPORTED.matcher(entry.getName());
                if (!found.matches()) continue;
                ALL.add(found.group(1));
                // The class of a file's functions and properties.
                if (found.group(1).contains("Kt")) {
                    String name = entry.getName().substring(0, entry.getName().length() - 6).replace('/', '.');
                    members(Class.forName(name, false, JavaNames.class.getClassLoader()).getDeclaredMethods());
                }
            }
        }
        for (var type : List.of(
            Object.class, String.class, StringBuilder.class, Throwable.class, HashMap.class, LinkedHashMap.class, java.util.ArrayList.class, HashSet.class,
            Map.Entry.class, Integer.class, Enum.class, Comparator.class, Iterator.class
        )) members(type.getMethods());
        ALL.addAll(List.of("java", "javaClass", "javaObjectType", "javaPrimitiveType", "jvmName"));
        Files.write(Path.of(args[1]), ALL);
    }

    private static void members(Method[] methods) {
        for (var method : methods) {
            String name = method.getName();
            ALL.add(name);
            // As Kotlin calls a getter.
            if (name.startsWith("get") && name.length() > 3) ALL.add(Character.toLowerCase(name.charAt(3)) + name.substring(4));
        }
    }

    private JavaNames() {}
}
