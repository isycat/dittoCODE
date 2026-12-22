package ditto.ide.java.server;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The open Java files and what each is compiled with, asked of javac: its problems, declarations and uses. */
final class Project {
    private final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    final Map<String, String> open = new LinkedHashMap<>();
    final Map<String, Context> contexts = new java.util.HashMap<>();
    private final KotlinNames kotlin = new KotlinNames();

    // One file manager for the class path last asked about, as indexing its jars is the costly part.
    private StandardJavaFileManager files;
    private Context managed;

    private Context context(String uri) {
        return contexts.getOrDefault(uri, Context.UNKNOWN);
    }

    private static final class Source extends SimpleJavaFileObject {
        final String uri;
        final String text;

        Source(String uri, String text) {
            super(URI.create(uri), Kind.SOURCE);
            this.uri = uri;
            this.text = text;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return text;
        }

        // An editor's file need not be named as its class is (a new file, a dependency in a test).
        @Override
        public boolean isNameCompatible(String simpleName, Kind kind) {
            return true;
        }
    }

    private static final class Compilation {
        final JavacTask task;
        final List<Source> sources;
        final DiagnosticCollector<JavaFileObject> found;
        final List<CompilationUnitTree> units = new ArrayList<>();

        Compilation(JavacTask task, List<Source> sources, DiagnosticCollector<JavaFileObject> found) {
            this.task = task;
            this.sources = sources;
            this.found = found;
        }

        CompilationUnitTree unitOf(String uri) {
            return units.stream().filter(unit -> unit.getSourceFile().toUri().equals(URI.create(uri))).findFirst().orElse(null);
        }
    }

    private Compilation compile(Context context, List<Source> sources) throws IOException {
        if (files == null || !context.equals(managed)) {
            if (files != null) files.close();
            files = compiler.getStandardFileManager(null, Locale.ROOT, StandardCharsets.UTF_8);
            files.setLocationFromPaths(StandardLocation.CLASS_PATH, context.classpath().stream().filter(Files::exists).toList());
            files.setLocationFromPaths(StandardLocation.SOURCE_PATH, context.sources().stream().filter(Files::isDirectory).toList());
            if (context.sources().stream().anyMatch(root -> Files.exists(root.resolve("module-info.java")))) {
                files.setLocationFromPaths(StandardLocation.MODULE_PATH, context.classpath().stream().filter(Files::exists).toList());
            }
            managed = context;
        }
        List<String> options = new ArrayList<>(List.of("-proc:none", "-Xprefer:source"));
        options.addAll(context.args());
        boolean exports = context.args().stream().anyMatch(arg -> arg.startsWith("--add-exports"));
        boolean preview = context.args().contains("--enable-preview");
        int release = context.release() > 0 ? context.release() : preview ? Runtime.version().feature() : 0;
        if (release > 0 && !exports) options.addAll(List.of("--release", Integer.toString(release)));
        DiagnosticCollector<JavaFileObject> found = new DiagnosticCollector<>();
        JavacTask task = (JavacTask) compiler.getTask(null, files, found, options, null, sources);
        return new Compilation(task, sources, found);
    }

    /** Whether this Java can check code compiled for the context's version: an older one would call newer code wrong. */
    private static boolean checks(Context context) {
        return context.full() && context.release() <= Runtime.version().feature();
    }

    private Compilation parsed(Context context, List<Source> sources) throws IOException {
        Compilation compilation = compile(context, sources);
        compilation.task.parse().forEach(compilation.units::add);
        return compilation;
    }

    private Compilation attributed(Context context, List<Source> sources) throws IOException {
        Compilation compilation = parsed(context, sources);
        compilation.task.analyze();
        return compilation;
    }

    /** [uri] first, then the other open files that parse: their text stands for the one on disk. */
    private List<Source> with(String uri) throws IOException {
        List<Source> sources = new ArrayList<>();
        sources.add(new Source(uri, open.get(uri)));
        for (Map.Entry<String, String> other : open.entrySet()) {
            if (other.getKey().equals(uri) || !context(other.getKey()).full()) continue;
            Source source = new Source(other.getKey(), other.getValue());
            Compilation alone = parsed(context(uri), List.of(source));
            if (alone.found.getDiagnostics().stream().noneMatch(d -> d.getKind() == Diagnostic.Kind.ERROR)) sources.add(source);
        }
        return sources;
    }

    List<Object> problems(String uri) throws IOException {
        String text = open.get(uri);
        if (text == null) return List.of();
        Context context = context(uri);
        Compilation compilation = checks(context) ? attributed(context, with(uri)) : parsed(context, List.of(new Source(uri, text)));
        Set<String> declared = null;
        List<Object> items = new ArrayList<>();
        Lines lines = new Lines(text);
        for (Diagnostic<? extends JavaFileObject> diagnostic : compilation.found.getDiagnostics()) {
            if (diagnostic.getSource() == null || !diagnostic.getSource().toUri().equals(URI.create(uri))) continue;
            Diagnostic.Kind kind = diagnostic.getKind();
            if (kind == Diagnostic.Kind.NOTE || kind == Diagnostic.Kind.OTHER) continue;
            long position = diagnostic.getPosition();
            if (position == Diagnostic.NOPOS) continue;
            int from = (int) Math.max(0, diagnostic.getStartPosition());
            int to = (int) Math.min(text.length(), diagnostic.getEndPosition());
            // A problem spanning lines (a whole declaration) is marked where javac points.
            if (to <= from || text.substring(from, to).indexOf('\n') >= 0) {
                from = (int) position;
                to = Math.min(text.length(), from + 1);
            }
            String code = diagnostic.getCode();
            if (!context.kotlin().isEmpty() && (code.startsWith("compiler.err.cant.resolve") || code.equals("compiler.err.doesnt.exist"))) {
                if (declared == null) declared = kotlin.under(context.kotlin());
                String name = lastName(text.substring(from, to));
                if (name != null && declared.contains(name)) continue;
            }
            items.add(Json.object(
                "range", lines.range(from, to), "severity", kind == Diagnostic.Kind.ERROR ? 1 : 2,
                "message", diagnostic.getMessage(Locale.ROOT), "source", "javac"));
        }
        return items;
    }

    private static final Pattern NAME = Pattern.compile("\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*");

    private static String lastName(String code) {
        // A call's arguments are not its name.
        int call = code.indexOf('(');
        Matcher names = NAME.matcher(call > 0 ? code.substring(0, call) : code);
        String last = null;
        while (names.find()) last = names.group();
        return last;
    }

    /** The name at [offset] of [unit]: what it stands for. */
    private static Element elementAt(Compilation compilation, CompilationUnitTree unit, String text, int offset) {
        Trees trees = Trees.instance(compilation.task);
        SourcePositions positions = trees.getSourcePositions();
        Element[] found = new Element[1];
        new TreePathScanner<Void, Void>() {
            @Override
            public Void scan(Tree tree, Void unused) {
                super.scan(tree, unused);
                if (tree == null || found[0] != null) return null;
                TreePath path = new TreePath(getCurrentPath(), tree);
                int[] name = nameOf(unit, tree, positions, text);
                if (name != null && offset >= name[0] && offset <= name[1]) found[0] = trees.getElement(path);
                return null;
            }
        }.scan(unit, null);
        return found[0];
    }

    /** Where [tree]'s own name stands, for those that name something. */
    private static int[] nameOf(CompilationUnitTree unit, Tree tree, SourcePositions positions, String text) {
        long start = positions.getStartPosition(unit, tree);
        long end = positions.getEndPosition(unit, tree);
        if (start < 0 || end < start) return null;
        CharSequence name;
        long from = start;
        if (tree instanceof IdentifierTree identifier) {
            name = identifier.getName();
        } else if (tree instanceof MemberSelectTree select) {
            name = select.getIdentifier();
            from = positions.getEndPosition(unit, select.getExpression());
        } else if (tree instanceof MemberReferenceTree reference) {
            name = reference.getName();
            from = positions.getEndPosition(unit, reference.getQualifierExpression());
        } else if (tree instanceof MethodTree method) {
            name = method.getName();
            if (method.getReturnType() != null) from = positions.getEndPosition(unit, method.getReturnType());
        } else if (tree instanceof VariableTree variable) {
            name = variable.getName();
            if (variable.getType() != null) from = Math.max(start, positions.getEndPosition(unit, variable.getType()));
        } else if (tree instanceof ClassTree type) {
            name = type.getSimpleName();
            long modifiers = positions.getEndPosition(unit, type.getModifiers());
            if (modifiers > from) from = modifiers;
        } else {
            return null;
        }
        String word = name.toString();
        if (tree instanceof MethodTree method && word.equals("<init>")) {
            // A constructor is written by its class's name, which ends before its parameters.
            int paren = text.indexOf('(', (int) from);
            if (paren < 0) return null;
            int to = paren;
            while (to > 0 && Character.isWhitespace(text.charAt(to - 1))) to--;
            int at = to;
            while (at > 0 && Character.isJavaIdentifierPart(text.charAt(at - 1))) at--;
            return at < to ? new int[] {at, to} : null;
        }
        if (word.isEmpty() || from < 0) return null;
        Matcher matcher = Pattern.compile("(?<!\\p{javaJavaIdentifierPart})" + Pattern.quote(word) + "(?!\\p{javaJavaIdentifierPart})").matcher(text);
        return matcher.find((int) from) && matcher.start() < end ? new int[] {matcher.start(), matcher.end()} : null;
    }

    private record At(Compilation compilation, Element element) {}

    private At at(String uri, int line, int column, List<Source> more) throws IOException {
        String text = open.get(uri);
        Context context = context(uri);
        if (text == null || !context.full()) return null;
        List<Source> sources = with(uri);
        for (Source source : more) if (sources.stream().noneMatch(s -> s.uri.equals(source.uri))) sources.add(source);
        Compilation compilation = attributed(context, sources);
        CompilationUnitTree unit = compilation.unitOf(uri);
        if (unit == null) return null;
        Element element = elementAt(compilation, unit, text, new Lines(text).offset(line, column));
        return element == null ? null : new At(compilation, element);
    }

    private static Map<String, Object> location(CompilationUnitTree unit, int[] name) throws IOException {
        String text = unit.getSourceFile().getCharContent(true).toString();
        return Json.object("uri", unit.getSourceFile().toUri().toString(),
            "range", new Lines(text).range(name[0], name[1]));
    }

    Object definition(String uri, int line, int column) throws IOException {
        At at = at(uri, line, column, List.of());
        if (at == null) return null;
        if (pathOf(at) == null) {
            // Declared in a file javac read for itself, whose tree it does not keep: compiled with that file.
            Source declaring = declaring(context(uri), at.element);
            if (declaring == null) return null;
            at = at(uri, line, column, List.of(declaring));
            if (at == null) return null;
        }
        TreePath path = pathOf(at);
        if (path == null) return null;
        CompilationUnitTree unit = path.getCompilationUnit();
        String text = unit.getSourceFile().getCharContent(true).toString();
        int[] name = nameOf(unit, path.getLeaf(), Trees.instance(at.compilation.task).getSourcePositions(), text);
        return name == null ? null : location(unit, name);
    }

    private static TreePath pathOf(At at) {
        Trees trees = Trees.instance(at.compilation.task);
        TreePath path = trees.getPath(at.element);
        // A declaration javac made (a default constructor) stands at its class.
        if (path == null && at.element.getEnclosingElement() != null && at.element.getKind() == ElementKind.CONSTRUCTOR) {
            path = trees.getPath(at.element.getEnclosingElement());
        }
        return path;
    }

    /** The source file of the top-level class [element] is in, found by its name as javac finds it. */
    private Source declaring(Context context, Element element) throws IOException {
        Element top = element;
        while (top.getEnclosingElement() != null && top.getEnclosingElement().getKind() != ElementKind.PACKAGE) top = top.getEnclosingElement();
        if (!(top instanceof TypeElement type)) return null;
        String relative = type.getQualifiedName().toString().replace('.', '/') + ".java";
        for (Path root : context.sources()) {
            Path file = root.resolve(relative);
            if (Files.isRegularFile(file)) return new Source(file.toUri().toString(), Files.readString(file));
        }
        return null;
    }

    Object hover(String uri, int line, int column) throws IOException {
        At at = at(uri, line, column, List.of());
        if (at == null) return null;
        if (Trees.instance(at.compilation.task).getPath(at.element) == null) {
            Source declaring = declaring(context(uri), at.element);
            if (declaring != null) at = at(uri, line, column, List.of(declaring));
            if (at == null) return null;
        }
        Element element = at.element;
        String said = switch (element.getKind()) {
            case METHOD -> ((ExecutableElement) element).getReturnType() + " " + element.getEnclosingElement() + "." + element;
            case CONSTRUCTOR -> element.toString();
            case FIELD, LOCAL_VARIABLE, PARAMETER, EXCEPTION_PARAMETER, RESOURCE_VARIABLE, BINDING_VARIABLE -> element.asType() + " " + element;
            case PACKAGE -> "package " + element;
            default -> element.getKind().toString().toLowerCase(Locale.ROOT) + " " + element;
        };
        String doc = Trees.instance(at.compilation.task).getPath(element) == null ? null : at.compilation.task.getElements().getDocComment(element);
        if (doc != null && !doc.isBlank()) said += "\n\n" + doc.strip();
        return Json.object("contents", Json.object("kind", "plaintext", "value", said));
    }

    List<Object> references(String uri, int line, int column, boolean declaration) throws IOException {
        Context context = context(uri);
        List<Source> all = new ArrayList<>();
        for (Path root : context.search().isEmpty() ? context.sources() : context.search()) {
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> walked = Files.walk(root)) {
                for (Path file : walked.filter(f -> f.getFileName().toString().endsWith(".java")).toList()) {
                    String name = file.getFileName().toString();
                    if (name.equals("module-info.java")) continue;
                    if (open.keySet().stream().anyMatch(o -> samePath(o, file))) continue;
                    all.add(new Source(file.toUri().toString(), Files.readString(file)));
                }
            }
        }
        At at = at(uri, line, column, all);
        if (at == null) return List.of();
        Trees trees = Trees.instance(at.compilation.task);
        SourcePositions positions = trees.getSourcePositions();
        List<Object> uses = new ArrayList<>();
        for (CompilationUnitTree unit : at.compilation.units) {
            String text = unit.getSourceFile().getCharContent(true).toString();
            new TreePathScanner<Void, Void>() {
                @Override
                public Void scan(Tree tree, Void unused) {
                    if (tree == null) return null;
                    TreePath path = new TreePath(getCurrentPath(), tree);
                    boolean declares = tree instanceof ClassTree || tree instanceof MethodTree || tree instanceof VariableTree;
                    int[] name = declaration || !declares ? nameOf(unit, tree, positions, text) : null;
                    Element element = name == null ? null : trees.getElement(path);
                    if (name != null && at.element.equals(element)) {
                        try {
                            uses.add(location(unit, name));
                        } catch (IOException ignored) {
                            // Its text was read already.
                        }
                    }
                    return super.scan(tree, unused);
                }
            }.scan(unit, null);
        }
        return uses;
    }

    private static boolean samePath(String uri, Path file) {
        try {
            return Path.of(URI.create(uri)).equals(file);
        } catch (RuntimeException notAPath) {
            return false;
        }
    }

    /** [uri]'s declarations, as File Structure lists them. */
    List<Object> symbols(String uri) throws IOException {
        String text = open.get(uri);
        if (text == null) return List.of();
        Compilation compilation = parsed(Context.UNKNOWN, List.of(new Source(uri, text)));
        CompilationUnitTree unit = compilation.unitOf(uri);
        if (unit == null) return List.of();
        SourcePositions positions = Trees.instance(compilation.task).getSourcePositions();
        Lines lines = new Lines(text);
        List<Object> symbols = new ArrayList<>();
        for (Tree type : unit.getTypeDecls()) symbol(unit, type, null, positions, text, lines, symbols);
        return symbols;
    }

    private void symbol(CompilationUnitTree unit, Tree tree, ClassTree owner, SourcePositions positions, String text, Lines lines, List<Object> into) {
        int[] name = nameOf(unit, tree, positions, text);
        if (name == null) return;
        long start = positions.getStartPosition(unit, tree);
        long end = positions.getEndPosition(unit, tree);
        List<Object> children = new ArrayList<>();
        String shown = text.substring(name[0], name[1]);
        String detail = null;
        int kind;
        if (tree instanceof ClassTree type) {
            kind = switch (type.getKind()) {
                case INTERFACE, ANNOTATION_TYPE -> 11;
                case ENUM -> 10;
                case RECORD -> 23;
                default -> 5;
            };
            for (Tree member : type.getMembers()) symbol(unit, member, type, positions, text, lines, children);
        } else if (tree instanceof MethodTree method) {
            boolean constructor = method.getName().toString().equals("<init>");
            kind = constructor ? 9 : 6;
            detail = "(" + String.join(", ", method.getParameters().stream().map(p -> p.getType() + " " + p.getName()).toList()) + ")"
                + (constructor || method.getReturnType() == null ? "" : ": " + method.getReturnType());
        } else if (tree instanceof VariableTree variable) {
            kind = owner != null && owner.getKind() == Tree.Kind.ENUM && variable.getType() != null
                && variable.getType().toString().equals(owner.getSimpleName().toString()) && variable.getInitializer() != null ? 22 : 8;
            if (kind == 8 && variable.getType() != null) detail = variable.getType().toString();
        } else {
            return;
        }
        into.add(Json.object(
            "name", shown, "detail", detail, "kind", kind, "range", lines.range((int) start, (int) end),
            "selectionRange", lines.range(name[0], name[1]), "children", children));
    }
}
