package ditto.ide.java.server;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Scope;
import com.sun.source.tree.Tree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Code completion over javac: member completion after `.` (packages, static members, instance members with generic
 * type substitution, array `.length`) and scope completion (locals, parameters, enclosing members, imports, same-package
 * types, `java.lang` types and keywords).
 */
final class Complete {
    private static final String SENTINEL = "__ditto_complete__";
    private static final int MAX_ITEMS = 250;

    private static final List<String> JAVA_LANG = List.of(
        "Object", "String", "StringBuilder", "StringBuffer", "CharSequence",
        "Integer", "Long", "Double", "Float", "Boolean", "Byte", "Short", "Character", "Number", "Void",
        "System", "Math", "StrictMath", "Class", "Enum", "Record", "Iterable", "Comparable", "AutoCloseable",
        "Runnable", "Thread", "Cloneable", "Throwable", "Exception", "RuntimeException", "Error",
        "IllegalArgumentException", "IllegalStateException", "NullPointerException",
        "IndexOutOfBoundsException", "UnsupportedOperationException", "AssertionError",
        "Override", "Deprecated", "SuppressWarnings", "FunctionalInterface", "SafeVarargs"
    );

    private static final List<String> KEYWORDS = List.of(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
        "continue", "default", "do", "double", "else", "enum", "extends", "false", "final",
        "finally", "float", "for", "if", "implements", "import", "instanceof", "int", "interface",
        "long", "native", "new", "non-sealed", "null", "package", "permits", "private", "protected",
        "public", "record", "return", "sealed", "short", "static", "super", "switch", "synchronized",
        "this", "throw", "throws", "transient", "true", "try", "var", "void", "volatile", "while", "yield"
    );

    private static final Set<String> OBJECT_METHODS = Set.of(
        "equals", "hashCode", "toString", "getClass", "notify", "notifyAll", "wait", "clone", "finalize"
    );

    private record Entry(String label, int kind, String detail, String description, String insertText, int format, int rank) {}

    private Complete() {}

    static List<Object> complete(Project project, String uri, int line, int column) throws IOException {
        String text = project.open.get(uri);
        if (text == null) return List.of();
        Context context = project.context(uri);
        int offset = new Lines(text).offset(line, column);

        int wordStart = offset;
        while (wordStart > 0 && isIdentPart(text.charAt(wordStart - 1))) wordStart--;
        String prefix = text.substring(wordStart, offset);

        int before = wordStart;
        while (before > 0 && (text.charAt(before - 1) == ' ' || text.charAt(before - 1) == '\t')) before--;
        boolean afterDot = before > 0 && text.charAt(before - 1) == '.' && !(before > 1 && text.charAt(before - 2) == '.');
        int dotPos = afterDot ? before - 1 : -1;

        List<Entry> entries = new ArrayList<>();
        if (afterDot) {
            completeAfterDot(project, context, uri, text, wordStart, offset, dotPos, prefix, entries);
        } else {
            completeInScope(project, context, uri, text, wordStart, offset, prefix, entries);
        }

        // Deduplicate by (label, detail) keeping the best rank.
        Map<String, Entry> deduped = new LinkedHashMap<>();
        for (Entry entry : entries) {
            if (!matches(entry.label, prefix)) continue;
            String key = entry.label + "\0" + (entry.detail == null ? "" : entry.detail);
            Entry prev = deduped.get(key);
            if (prev == null || entry.rank < prev.rank) deduped.put(key, entry);
        }

        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        List<Entry> sorted = new ArrayList<>(deduped.values());
        sorted.sort(Comparator
            .comparingInt((Entry e) -> prefixTier(e.label, lowerPrefix))
            .thenComparingInt(Entry::rank)
            .thenComparing(e -> e.label.toLowerCase(Locale.ROOT))
            .thenComparing(Entry::label));

        List<Object> items = new ArrayList<>(Math.min(sorted.size(), MAX_ITEMS));
        int index = 0;
        for (Entry entry : sorted) {
            if (index >= MAX_ITEMS) break;
            String sortText = String.format(Locale.ROOT, "%05d_%s", index++, entry.label);
            Map<String, Object> labelDetails = (entry.detail != null || entry.description != null)
                ? Json.object("detail", entry.detail, "description", entry.description)
                : null;
            items.add(Json.object(
                "label", entry.label,
                "kind", entry.kind,
                "labelDetails", labelDetails,
                "insertText", entry.insertText,
                "insertTextFormat", entry.format,
                "sortText", sortText
            ));
        }
        return items;
    }

    private static void completeAfterDot(
        Project project, Context context, String uri, String text, int wordStart, int offset, int dotPos, String prefix, List<Entry> out
    ) throws IOException {
        Project.Compilation compilation = null;
        TreePath selectPath = null;
        for (String replacement : patchVariants(text, offset)) {
            String patched = text.substring(0, wordStart) + replacement + text.substring(offset);
            Project.Compilation attempt = project.attributedWith(context, uri, patched);
            CompilationUnitTree unit = attempt.unitOf(uri);
            if (unit == null) continue;
            TreePath found = findSentinelSelect(attempt, unit, dotPos);
            if (found != null) {
                compilation = attempt;
                selectPath = found;
                break;
            }
        }
        if (compilation == null || selectPath == null) return;

        Trees trees = Trees.instance(compilation.task);
        Elements elements = compilation.task.getElements();
        Types types = compilation.task.getTypes();
        MemberSelectTree select = (MemberSelectTree) selectPath.getLeaf();
        TreePath receiverPath = new TreePath(selectPath, select.getExpression());

        Scope scope = safeScope(trees, selectPath);
        TypeElement enclosingType = scope == null ? null : scope.getEnclosingClass();
        CompilationUnitTree unit = selectPath.getCompilationUnit();
        String currentPkg = packageName(unit);

        Element receiverElement = safeElement(trees, receiverPath);
        TypeMirror receiverType = safeType(trees, receiverPath);

        if (receiverElement instanceof PackageElement pkg) {
            addPackageMembers(project, context, pkg.getQualifiedName().toString(), prefix, out);
            return;
        }
        if (receiverElement instanceof TypeElement typeElement && (receiverType == null || receiverType.getKind() != TypeKind.ERROR)) {
            addTypeMembers(typeElement, null, true, enclosingType, currentPkg, elements, types, out);
            out.add(new Entry("class", 14, null, null, "class", 1, 50));
            return;
        }
        if (receiverType != null && receiverType.getKind() != TypeKind.ERROR && receiverType.getKind() != TypeKind.NONE) {
            addInstanceMembers(receiverType, enclosingType, currentPkg, elements, types, out);
            return;
        }
        // Fallback: receiver might be a package prefix that javac could not resolve (e.g. partial package path).
        String receiverText = select.getExpression().toString();
        if (receiverText.matches("[A-Za-z_][A-Za-z0-9_.]*")) {
            addPackageMembers(project, context, receiverText, prefix, out);
        }
    }

    private static void completeInScope(
        Project project, Context context, String uri, String text, int wordStart, int offset, String prefix, List<Entry> out
    ) throws IOException {
        Project.Compilation compilation = null;
        TreePath idPath = null;
        for (String replacement : patchVariants(text, offset)) {
            String patched = text.substring(0, wordStart) + replacement + text.substring(offset);
            Project.Compilation attempt = project.attributedWith(context, uri, patched);
            CompilationUnitTree unit = attempt.unitOf(uri);
            if (unit == null) continue;
            TreePath found = findSentinelIdentifier(attempt, unit, wordStart);
            if (found != null) {
                compilation = attempt;
                idPath = found;
                break;
            }
        }

        if (compilation != null && idPath != null) {
            Trees trees = Trees.instance(compilation.task);
            Elements elements = compilation.task.getElements();
            Types types = compilation.task.getTypes();
            CompilationUnitTree unit = idPath.getCompilationUnit();
            String currentPkg = packageName(unit);
            Scope scope = safeScope(trees, idPath);
            TypeElement enclosingType = scope == null ? null : scope.getEnclosingClass();
            boolean inStatic = isStaticContext(scope);

            // Walk lexical scopes: locals, parameters, pattern/resource variables.
            Set<String> seenLocals = new HashSet<>();
            for (Scope s = scope; s != null; s = s.getEnclosingScope()) {
                for (Element local : s.getLocalElements()) {
                    String name = local.getSimpleName().toString();
                    if (name.isEmpty() || name.equals(SENTINEL) || name.startsWith("<")) continue;
                    if (!seenLocals.add(name)) continue;
                    addElement(local, null, 10, types, out);
                }
            }

            // Enclosing class members (walking nested outer classes too).
            for (TypeElement owner = enclosingType; owner != null; owner = enclosingClassOf(owner)) {
                boolean staticOnly = inStatic && owner == enclosingType;
                DeclaredType declared = owner.asType() instanceof DeclaredType d ? d : null;
                addTypeMembers(owner, declared, staticOnly, enclosingType, currentPkg, elements, types, out);
                if (!staticOnly) {
                    // Also include static members of enclosing class in non-static context.
                    addTypeMembers(owner, null, true, enclosingType, currentPkg, elements, types, out);
                }
            }

            // Explicit imports.
            for (ImportTree imp : unit.getImports()) {
                String qualified = imp.getQualifiedIdentifier().toString();
                if (qualified.endsWith(".*")) {
                    String base = qualified.substring(0, qualified.length() - 2);
                    if (imp.isStatic()) {
                        TypeElement importedType = elements.getTypeElement(base);
                        if (importedType != null) addTypeMembers(importedType, null, true, enclosingType, currentPkg, elements, types, out);
                    } else {
                        addPackageMembers(project, context, base, prefix, out);
                    }
                } else if (imp.isStatic()) {
                    int lastDot = qualified.lastIndexOf('.');
                    if (lastDot > 0) {
                        TypeElement importedType = elements.getTypeElement(qualified.substring(0, lastDot));
                        String memberName = qualified.substring(lastDot + 1);
                        if (importedType != null) {
                            for (Element member : elements.getAllMembers(importedType)) {
                                if (member.getSimpleName().contentEquals(memberName) && member.getModifiers().contains(Modifier.STATIC)) {
                                    addElement(member, null, 25, types, out);
                                }
                            }
                        }
                    }
                } else {
                    int lastDot = qualified.lastIndexOf('.');
                    String simple = lastDot >= 0 ? qualified.substring(lastDot + 1) : qualified;
                    TypeElement importedType = elements.getTypeElement(qualified);
                    if (importedType != null) {
                        addElement(importedType, null, 30, types, out);
                    } else if (!simple.isEmpty()) {
                        out.add(new Entry(simple, 7, null, lastDot >= 0 ? qualified.substring(0, lastDot) : null, simple, 1, 32));
                    }
                }
            }

            // Same-package classes from project sources.
            addSamePackageSources(context, currentPkg, out);
        }

        // Common java.lang classes.
        for (String name : JAVA_LANG) {
            out.add(new Entry(name, 7, null, "java.lang", name, 1, 40));
        }

        // Java keywords.
        for (String kw : KEYWORDS) {
            out.add(new Entry(kw, 14, null, null, kw, 1, 55));
        }
    }

    private static List<String> patchVariants(String text, int offset) {
        int next = offset;
        while (next < text.length() && (text.charAt(next) == ' ' || text.charAt(next) == '\t')) next++;
        boolean statementEnd = next >= text.length() || text.charAt(next) == '\n' || text.charAt(next) == '\r' || text.charAt(next) == '}';
        // `expr.x;` is not a valid Java StatementExpression (javac wraps it in ErroneousTree), while `expr.x();` is.
        return statementEnd
            ? List.of(SENTINEL + "();", SENTINEL + ";", SENTINEL + "()", SENTINEL)
            : List.of(SENTINEL, SENTINEL + "()", SENTINEL + "();", SENTINEL + ";");
    }

    private static TreePath findSentinelSelect(Project.Compilation compilation, CompilationUnitTree unit, int dotPos) {
        SourcePositions positions = Trees.instance(compilation.task).getSourcePositions();
        TreePath[] found = new TreePath[1];
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                if (found[0] == null && node.getIdentifier().contentEquals(SENTINEL)) {
                    long start = positions.getStartPosition(unit, node);
                    long end = positions.getEndPosition(unit, node);
                    if (start <= dotPos && (end < 0 || dotPos <= end)) {
                        found[0] = getCurrentPath();
                    }
                }
                return super.visitMemberSelect(node, unused);
            }
        }.scan(unit, null);
        return found[0];
    }

    private static TreePath findSentinelIdentifier(Project.Compilation compilation, CompilationUnitTree unit, int wordStart) {
        SourcePositions positions = Trees.instance(compilation.task).getSourcePositions();
        TreePath[] found = new TreePath[1];
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree node, Void unused) {
                if (found[0] == null && node.getName().contentEquals(SENTINEL)) {
                    long start = positions.getStartPosition(unit, node);
                    if (Math.abs(start - wordStart) <= 2) {
                        found[0] = getCurrentPath();
                    }
                }
                return super.visitIdentifier(node, unused);
            }
        }.scan(unit, null);
        return found[0];
    }

    private static void addInstanceMembers(
        TypeMirror type, TypeElement enclosingType, String currentPkg, Elements elements, Types types, List<Entry> out
    ) {
        if (type instanceof ArrayType) {
            out.add(new Entry("length", 5, null, "int", "length", 1, 15));
            TypeElement obj = elements.getTypeElement("java.lang.Object");
            if (obj != null) addTypeMembers(obj, (DeclaredType) obj.asType(), false, enclosingType, currentPkg, elements, types, out);
            return;
        }
        if (type instanceof TypeVariable tv) {
            addInstanceMembers(tv.getUpperBound(), enclosingType, currentPkg, elements, types, out);
            return;
        }
        if (type instanceof WildcardType wt) {
            TypeMirror bound = wt.getExtendsBound();
            if (bound != null) addInstanceMembers(bound, enclosingType, currentPkg, elements, types, out);
            return;
        }
        if (type instanceof IntersectionType it) {
            for (TypeMirror bound : it.getBounds()) addInstanceMembers(bound, enclosingType, currentPkg, elements, types, out);
            return;
        }
        if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement typeElement) {
            addTypeMembers(typeElement, declared, false, enclosingType, currentPkg, elements, types, out);
        }
    }

    private static void addTypeMembers(
        TypeElement typeElement, DeclaredType receiverType, boolean staticOnly,
        TypeElement enclosingType, String currentPkg, Elements elements, Types types, List<Entry> out
    ) {
        Map<String, ExecutableElement> methodsBySig = new LinkedHashMap<>();
        List<Element> nonMethods = new ArrayList<>();
        for (Element member : elements.getAllMembers(typeElement)) {
            if (member.getKind() == ElementKind.CONSTRUCTOR || member.getKind() == ElementKind.STATIC_INIT || member.getKind() == ElementKind.INSTANCE_INIT) continue;
            String name = member.getSimpleName().toString();
            if (name.isEmpty() || name.contains("$")) continue;
            boolean isStatic = member.getModifiers().contains(Modifier.STATIC);
            boolean isType = member instanceof TypeElement;
            if (staticOnly) {
                if (!isStatic && !isType) continue;
            } else {
                if (isStatic || isType) continue;
            }
            if (!isAccessible(member, enclosingType, currentPkg, elements, types)) continue;

            if (member instanceof ExecutableElement method) {
                String sig = methodKey(method, types);
                ExecutableElement existing = methodsBySig.get(sig);
                if (existing == null || isMoreSpecific(method, existing, elements)) {
                    methodsBySig.put(sig, method);
                }
            } else {
                nonMethods.add(member);
            }
        }

        for (Element member : nonMethods) {
            int rank = member instanceof TypeElement ? 30 : 15;
            addElement(member, receiverType, rank, types, out);
        }
        for (ExecutableElement method : methodsBySig.values()) {
            Element owner = method.getEnclosingElement();
            boolean fromObject = owner instanceof TypeElement te && te.getQualifiedName().contentEquals("java.lang.Object");
            int rank = fromObject && !typeElement.getQualifiedName().contentEquals("java.lang.Object") ? 28 : 20;
            addElement(method, receiverType, rank, types, out);
        }
    }

    private static boolean isMoreSpecific(ExecutableElement candidate, ExecutableElement existing, Elements elements) {
        if (candidate.getEnclosingElement() instanceof TypeElement owner) {
            try {
                return elements.overrides(candidate, existing, owner);
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        return false;
    }

    private static String methodKey(ExecutableElement method, Types types) {
        StringBuilder sb = new StringBuilder(method.getSimpleName());
        sb.append('(');
        for (VariableElement param : method.getParameters()) {
            TypeMirror erased = types.erasure(param.asType());
            sb.append(erased).append(',');
        }
        sb.append(')');
        return sb.toString();
    }

    private static void addElement(Element element, DeclaredType receiverType, int rank, Types types, List<Entry> out) {
        String name = element.getSimpleName().toString();
        if (name.isEmpty() || name.equals(SENTINEL)) return;
        switch (element.getKind()) {
            case METHOD -> {
                ExecutableElement method = (ExecutableElement) element;
                ExecutableType memberType = null;
                if (receiverType != null) {
                    try {
                        if (types.asMemberOf(receiverType, method) instanceof ExecutableType et) memberType = et;
                    } catch (IllegalArgumentException ignored) {
                        // Static or uninstantiated member: use its declared signature.
                    }
                }
                List<? extends VariableElement> params = method.getParameters();
                List<? extends TypeMirror> paramTypes = memberType != null ? memberType.getParameterTypes() : null;
                StringBuilder sig = new StringBuilder("(");
                for (int i = 0; i < params.size(); i++) {
                    if (i > 0) sig.append(", ");
                    TypeMirror pt = paramTypes != null && i < paramTypes.size() ? paramTypes.get(i) : params.get(i).asType();
                    if (method.isVarArgs() && i == params.size() - 1 && pt instanceof ArrayType at) {
                        sig.append(shortType(at.getComponentType())).append("...");
                    } else {
                        sig.append(shortType(pt));
                    }
                    String pName = params.get(i).getSimpleName().toString();
                    if (!pName.isEmpty() && !pName.startsWith("arg")) sig.append(' ').append(pName);
                }
                sig.append(')');
                TypeMirror ret = memberType != null ? memberType.getReturnType() : method.getReturnType();
                String insert = params.isEmpty() ? name + "()" : name + "($1)";
                int format = params.isEmpty() ? 1 : 2;
                out.add(new Entry(name, 2, sig.toString(), shortType(ret), insert, format, rank));
            }
            case FIELD -> {
                TypeMirror fieldType = element.asType();
                if (receiverType != null) {
                    try {
                        fieldType = types.asMemberOf(receiverType, element);
                    } catch (IllegalArgumentException ignored) {
                        // Keep declared type.
                    }
                }
                Set<Modifier> mods = element.getModifiers();
                int kind = mods.contains(Modifier.STATIC) && mods.contains(Modifier.FINAL) ? 21 : 5;
                out.add(new Entry(name, kind, null, shortType(fieldType), name, 1, rank));
            }
            case ENUM_CONSTANT -> out.add(new Entry(name, 20, null, shortType(element.asType()), name, 1, rank));
            case LOCAL_VARIABLE, PARAMETER, EXCEPTION_PARAMETER, RESOURCE_VARIABLE, BINDING_VARIABLE ->
                out.add(new Entry(name, 6, null, shortType(element.asType()), name, 1, rank));
            case CLASS, RECORD -> out.add(new Entry(name, 7, null, ownerPackage(element), name, 1, rank));
            case INTERFACE, ANNOTATION_TYPE -> out.add(new Entry(name, 8, null, ownerPackage(element), name, 1, rank));
            case ENUM -> out.add(new Entry(name, 13, null, ownerPackage(element), name, 1, rank));
            case TYPE_PARAMETER -> out.add(new Entry(name, 25, null, null, name, 1, rank));
            default -> {
                // Other element kinds are not offered in code completion.
            }
        }
    }

    private static void addPackageMembers(Project project, Context context, String pkg, String prefix, List<Entry> out) {
        JavaFileManager fm = project.fileManager(context);
        if (fm == null) return;
        Set<JavaFileObject.Kind> kinds = Set.of(JavaFileObject.Kind.CLASS, JavaFileObject.Kind.SOURCE);
        List<JavaFileManager.Location> locations = List.of(
            StandardLocation.PLATFORM_CLASS_PATH, StandardLocation.CLASS_PATH, StandardLocation.SOURCE_PATH
        );
        Set<String> seenTypes = new HashSet<>();
        Set<String> seenSubpackages = new HashSet<>();
        String dotPrefix = pkg.isEmpty() ? "" : pkg + ".";
        for (JavaFileManager.Location location : locations) {
            try {
                // Direct classes in pkg.
                for (JavaFileObject obj : fm.list(location, pkg, kinds, false)) {
                    String binary = fm.inferBinaryName(location, obj);
                    if (binary == null || binary.contains("$") || binary.endsWith(".package-info") || binary.endsWith(".module-info")) continue;
                    String simple = binary.substring(binary.lastIndexOf('.') + 1);
                    if (seenTypes.add(simple)) {
                        out.add(new Entry(simple, 7, null, pkg, simple, 1, 30));
                    }
                }
                // Subpackages: scan recursive only when package has at least one segment (avoid walking entire JDK root).
                if (!pkg.isEmpty() && location != StandardLocation.PLATFORM_CLASS_PATH) {
                    for (JavaFileObject obj : fm.list(location, pkg, kinds, true)) {
                        String binary = fm.inferBinaryName(location, obj);
                        if (binary == null || !binary.startsWith(dotPrefix)) continue;
                        String rest = binary.substring(dotPrefix.length());
                        int dot = rest.indexOf('.');
                        if (dot > 0) {
                            String sub = rest.substring(0, dot);
                            if (seenSubpackages.add(sub)) out.add(new Entry(sub, 9, null, pkg, sub, 1, 35));
                        }
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // A location absent from the file manager adds nothing.
            }
        }
        // Standard JDK subpackages for common roots like `java.` / `javax.`.
        if (pkg.equals("java")) {
            for (String sub : List.of("lang", "util", "io", "nio", "net", "time", "math", "text", "sql", "security", "function", "stream")) {
                if (seenSubpackages.add(sub)) out.add(new Entry(sub, 9, null, pkg, sub, 1, 35));
            }
        } else if (pkg.equals("java.util")) {
            for (String sub : List.of("concurrent", "function", "stream", "regex", "logging", "zip", "jar")) {
                if (seenSubpackages.add(sub)) out.add(new Entry(sub, 9, null, pkg, sub, 1, 35));
            }
        } else if (pkg.equals("java.nio")) {
            for (String sub : List.of("file", "charset", "channels")) {
                if (seenSubpackages.add(sub)) out.add(new Entry(sub, 9, null, pkg, sub, 1, 35));
            }
        }
        if (!pkg.isEmpty()) addSamePackageSources(context, pkg, out);
    }

    private static void addSamePackageSources(Context context, String pkg, List<Entry> out) {
        String rel = pkg.replace('.', '/');
        for (Path root : context.sources()) {
            Path dir = rel.isEmpty() ? root : root.resolve(rel);
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> list = Files.list(dir)) {
                for (Path file : list.toList()) {
                    String name = file.getFileName().toString();
                    if (!name.endsWith(".java") || name.equals("package-info.java") || name.equals("module-info.java")) continue;
                    String simple = name.substring(0, name.length() - 5);
                    out.add(new Entry(simple, 7, null, pkg.isEmpty() ? null : pkg, simple, 1, 31));
                }
            } catch (IOException ignored) {
                // Unreadable source directory adds nothing.
            }
        }
    }

    private static boolean isAccessible(
        Element member, TypeElement enclosingType, String currentPkg, Elements elements, Types types
    ) {
        Set<Modifier> mods = member.getModifiers();
        if (mods.contains(Modifier.PUBLIC)) return true;
        Element owner = member.getEnclosingElement();
        if (!(owner instanceof TypeElement ownerType)) return true;
        if (mods.contains(Modifier.PRIVATE)) {
            return enclosingType != null && topLevel(enclosingType).equals(topLevel(ownerType));
        }
        PackageElement ownerPkg = elements.getPackageOf(ownerType);
        String ownerPkgName = ownerPkg == null ? "" : ownerPkg.getQualifiedName().toString();
        if (ownerPkgName.equals(currentPkg)) return true;
        if (mods.contains(Modifier.PROTECTED) && enclosingType != null) {
            for (TypeElement cur = enclosingType; cur != null; cur = enclosingClassOf(cur)) {
                if (types.isSubtype(types.erasure(cur.asType()), types.erasure(ownerType.asType()))) return true;
            }
        }
        return false;
    }

    private static TypeElement topLevel(TypeElement type) {
        Element cur = type;
        while (cur.getEnclosingElement() instanceof TypeElement parent) cur = parent;
        return (TypeElement) cur;
    }

    private static TypeElement enclosingClassOf(TypeElement type) {
        return type.getEnclosingElement() instanceof TypeElement parent ? parent : null;
    }

    private static boolean isStaticContext(Scope scope) {
        if (scope == null) return false;
        ExecutableElement method = scope.getEnclosingMethod();
        if (method != null) return method.getModifiers().contains(Modifier.STATIC);
        return false;
    }

    private static String packageName(CompilationUnitTree unit) {
        return unit.getPackageName() == null ? "" : unit.getPackageName().toString();
    }

    private static String ownerPackage(Element element) {
        Element cur = element.getEnclosingElement();
        while (cur != null && cur.getKind() != ElementKind.PACKAGE) cur = cur.getEnclosingElement();
        if (cur instanceof PackageElement pkg) {
            String name = pkg.getQualifiedName().toString();
            return name.isEmpty() ? null : name;
        }
        return null;
    }

    private static String shortType(TypeMirror type) {
        if (type == null) return "";
        String raw = type.toString();
        // Strip package prefixes from qualified type names (`java.lang.String` -> `String`, `java.util.List<java.lang.String>` -> `List<String>`).
        StringBuilder out = new StringBuilder(raw.length());
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (Character.isJavaIdentifierStart(c)) {
                int start = i;
                while (i < raw.length() && (Character.isJavaIdentifierPart(raw.charAt(i)) || raw.charAt(i) == '.')) i++;
                String token = raw.substring(start, i);
                int lastDot = token.lastIndexOf('.');
                out.append(lastDot >= 0 ? token.substring(lastDot + 1) : token);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static boolean isIdentPart(char c) {
        return Character.isJavaIdentifierPart(c);
    }

    private static boolean matches(String label, String typed) {
        if (typed.isEmpty()) return true;
        int ti = 0;
        for (int li = 0; li < label.length() && ti < typed.length(); li++) {
            if (Character.toLowerCase(label.charAt(li)) == Character.toLowerCase(typed.charAt(ti))) ti++;
        }
        return ti == typed.length();
    }

    private static int prefixTier(String label, String lowerPrefix) {
        if (lowerPrefix.isEmpty()) return 0;
        String lower = label.toLowerCase(Locale.ROOT);
        if (lower.equals(lowerPrefix)) return 0;
        if (lower.startsWith(lowerPrefix)) return 1;
        return 2;
    }

    private static Scope safeScope(Trees trees, TreePath path) {
        for (TreePath cur = path; cur != null; cur = cur.getParentPath()) {
            try {
                Scope scope = trees.getScope(cur);
                if (scope != null) return scope;
            } catch (RuntimeException ignored) {
                // Walk up to an enclosing tree whose scope is attributed.
            }
        }
        return null;
    }

    private static Element safeElement(Trees trees, TreePath path) {
        try {
            return trees.getElement(path);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static TypeMirror safeType(Trees trees, TreePath path) {
        try {
            return trees.getTypeMirror(path);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
