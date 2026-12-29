package ditto.ide.java.server;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What a file is compiled with, as the editor tells it from the build (`ditto/context`). Where [full] is false its
 * class path is not known (the build is not read, or names the file nowhere): only its syntax is checked, so a name from
 * a library is never called wrong.
 *
 * @param classpath what it compiles against
 * @param sources   the directories of the Java compiled with it
 * @param search    the directories Find Usages looks through
 * @param kotlin    the directories whose Kotlin declares names javac cannot read
 * @param release   the Java version the build compiles for; 0 where it names none
 * @param args      the build's own javac arguments that change what compiles
 */
record Context(boolean full, List<Path> classpath, List<Path> sources, List<Path> search, List<Path> kotlin, int release, List<String> args) {
    static final Context UNKNOWN = new Context(false, List.of(), List.of(), List.of(), List.of(), 0, List.of());

    static Context of(Map<?, ?> json) {
        Object release = json.get("release");
        List<String> args = new ArrayList<>();
        if (json.get("args") instanceof List<?> list) list.forEach(item -> args.add((String) item));
        return new Context(
            Boolean.TRUE.equals(json.get("full")), paths(json.get("classpath")), paths(json.get("sources")), paths(json.get("search")),
            paths(json.get("kotlin")), release instanceof Long number ? number.intValue() : 0, args);
    }

    private static List<Path> paths(Object value) {
        List<Path> paths = new ArrayList<>();
        if (value instanceof List<?> list) list.forEach(item -> paths.add(Path.of((String) item)));
        return paths;
    }
}
