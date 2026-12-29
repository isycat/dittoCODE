package ditto.ide.java.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The names the Kotlin beside the Java declares, which javac does not read: an error naming one of them as missing is
 * not the Java's.
 */
final class KotlinNames {
    private static final Pattern DECLARED = Pattern.compile(
        "\\b(?:class|interface|object|typealias|fun|val|var)\\s+(?:<[^>]*>\\s*)?(?:[\\w.?<>]+\\.)?`?(\\w+)`?");
    private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)");

    private record Read(long stamp, Set<String> names) {}

    private final Map<Path, Read> files = new HashMap<>();

    Set<String> under(List<Path> roots) {
        Set<String> names = new HashSet<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) continue;
            try {
                Files.walkFileTree(root, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                        if (file.getFileName().toString().endsWith(".kt")) names.addAll(of(file, attributes));
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException ignored) {
                // A directory that cannot be walked declares nothing that can be told.
            }
        }
        return names;
    }

    private Set<String> of(Path file, BasicFileAttributes attributes) throws IOException {
        long stamp = attributes.lastModifiedTime().toMillis() * 31 + attributes.size();
        Read kept = files.get(file);
        if (kept != null && kept.stamp == stamp) return kept.names;
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        Set<String> names = new HashSet<>();
        Matcher declared = DECLARED.matcher(text);
        while (declared.find()) names.add(declared.group(1));
        Matcher packaged = PACKAGE.matcher(text);
        if (packaged.find()) names.addAll(List.of(packaged.group(1).split("\\.")));
        // The class a file's top-level declarations are compiled into.
        String name = file.getFileName().toString();
        names.add(name.substring(0, name.length() - 3) + "Kt");
        files.put(file, new Read(stamp, names));
        return names;
    }
}
