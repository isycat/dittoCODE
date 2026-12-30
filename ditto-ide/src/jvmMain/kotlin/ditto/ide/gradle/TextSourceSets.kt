package ditto.ide.gradle

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/** The source sets of [build], and of the builds it includes that its projects use, as their scripts and directories say ([GradleText]). */
internal class TextSourceSets(
    private val build: TextBuild, included: List<TextBuild>, private val platform: GradleModel.Platform, private val classpath: List<String>,
) {
    private val builds = listOf(build) + included
    private val buildLibraries = CachedBuildLibraries(GradleText.libraries)
    private val accessors = HashMap<TextBuild, Map<String, TextProject>>()
    private val projects: Map<TextProject, Sets> = builds.flatMap { it.projects.values }.associateWith(::Sets)

    /** A use of the project [on] by a source set: whether its users see it too ([api]), and whether it is of its test fixtures. */
    private class Use(val on: TextProject, val api: Boolean, val fixtures: Boolean)

    /** A use of the library [name] (`group:name:version`), and whether its users see it too. */
    private class Named(val name: String, val api: Boolean)

    fun all(): List<GradleModel.SourceSet> {
        val own = projects.filterKeys { it.build === build }.values.flatMap { of -> of.names.map(of::made) }
        val ids = own.mapTo(HashSet()) { it.id }
        // Those of the included builds that are used, and what those use.
        val used = LinkedHashMap<String, GradleModel.SourceSet>()
        val waiting = ArrayDeque(own)
        val elsewhere = projects.filterKeys { it.build !== build }.values.flatMap { of -> of.names.map { of.id(it) to (of to it) } }.toMap()
        while (waiting.isNotEmpty()) for (id in waiting.removeFirst().let { it.sees + it.friends + it.dependsOn }) {
            if (id in ids || id in used) continue
            val (of, name) = elsewhere[id] ?: continue
            waiting += of.made(name).also { used[id] = it }
        }
        return own + used.values
    }

    private inner class Sets(val project: TextProject) {
        private val scripts = project.scripts
        private val src = project.directory.resolve("src")
        private val directories = directoriesIn(src).map { it.name }
        private val android = project.plugins.any { it.startsWith("com.android") }
        val multiplatform = MULTIPLATFORM in project.plugins || scripts.any { script -> script.blocks("kotlin").any { it.blocks("sourceSets").any { sets -> "commonMain" in sets.text } } } ||
            "commonMain" in directories && !android

        /** Each target's name, with what it compiles for. */
        private val targets = LinkedHashMap<String, String>()

        /** The source sets each depends on, as its scripts and Kotlin's hierarchy say. */
        private val parents = HashMap<String, MutableSet<String>>()
        private val uses = HashMap<String, MutableList<Use>>()
        private val libraries = HashMap<String, MutableList<Named>>()
        private val roots = HashMap<String, MutableSet<Path>>()

        /** Those whose directories its scripts give in place of Gradle's own. */
        private val placed = HashSet<String>()
        var generated = project.unwritten.any { id -> !WITHOUT_CODE.containsMatchIn(id) }
            private set

        /** The groups its scripts put targets in, by what says which: said before the targets are, or after. */
        private val grouped = ArrayList<Pair<String, String>>()

        /** What its scripts' values stand for, that are source sets. */
        private val values = HashMap<String, String>()

        init {
            if (multiplatform) targets()
            for (script in scripts) {
                for (statement in script.all()) SET_VALUE.find(statement.head)?.let { values[it.groupValues[1]] = it.groupValues[2].ifEmpty { it.groupValues[1] } }
                read(script.statements, null, false)
            }
        }

        val names: List<String> = (directories.filter { name -> LANGUAGES.any { src.resolve(name).resolve(it).isDirectory() } } + roots.keys)
            .distinct().filter { !(android && !multiplatform && it == "debug") }

        private fun targets() {
            fun target(name: String, kind: String) { targets.getOrPut(name) { kind } }
            for (script in scripts) for (statement in script.all()) {
                if (statement.head.startsWith("applyDefaultHierarchyTemplate")) groups(statement.statements, null)
                for (found in TARGET.findAll(statement.head)) {
                    val (function, name) = found.groupValues.drop(1)
                    if (found.value == function && statement.statements.isEmpty()) continue
                    if (function == "ios") listOf("iosX64", "iosArm64", "iosSimulatorArm64").forEach { target(it, it) }
                    else (if (function.startsWith("android") && !function.startsWith("androidNative")) "android" else function).let { kind -> target(name.ifEmpty { kind }, kind) }
                }
            }
            // Code not read here may give some: its directories say which there are.
            for (directory in directories) {
                val name = directory.removeSuffix("Main").takeIf { it != directory } ?: continue
                if (name in DEFAULT_GROUPS && targets.values.any { isOf(it, name) || familyOf(it) == name }) continue
                if (TARGET_NAME.matches(name)) target(name, name)
                else if (name == "desktop") target(name, "jvm")
                else DEFAULT_GROUPS[name]?.let { target(it, it) }
            }
            if (targets.isEmpty()) target("jvm", "jvm")
            for ((name, kind) in targets) edge(name, familyOf(kind) ?: "common")
            for ((group, above) in GROUPS) edge(group, above)
            for ((with, group) in grouped) for ((name, kind) in targets) if (isOf(kind, with)) edge(name, group)
        }

        private fun edge(from: String, to: String) {
            if (from == to) return
            parents.getOrPut("${from}Main") { LinkedHashSet() } += "${to}Main"
            parents.getOrPut("${from}Test") { LinkedHashSet() } += "${to}Test"
        }

        /** Kotlin's hierarchy as `applyDefaultHierarchyTemplate { common { group("desktop") { withJvm() } } }` adds to it. */
        private fun groups(statements: List<BuildScriptText>, inside: String?) {
            for (statement in statements) {
                val group = GROUP.find(statement.head)?.groupValues?.get(1) ?: if (statement.head == "common") "common" else null
                if (group != null) {
                    if (inside != null) edge(group, inside)
                    groups(statement.statements, group)
                } else {
                    if (inside != null) for (found in WITH.findAll(statement.head)) {
                        grouped += found.groupValues[1].replaceFirstChar(Char::lowercase) to inside
                    }
                    groups(statement.statements, inside)
                }
            }
        }

        /** Reads what [statements] say of the source set [of] (null: of the project), [inDependencies] what they say it uses. */
        private fun read(statements: List<BuildScriptText>, of: String?, inDependencies: Boolean) {
            for (statement in statements) {
                val head = statement.head
                if (head in OTHER_DIRECTORIES) continue
                val named = setNamed(head)
                val set = named ?: of
                for (found in DEPENDS_ON.findAll(head)) {
                    val from = found.groupValues[1].substringAfterLast("by getting").trim().ifEmpty { null }?.let(::setIn) ?: set ?: continue
                    val to = if (found.groupValues[2] == "this") of else setIn(found.groupValues[2])
                    if (to != null && to != from) parents.getOrPut(from) { LinkedHashSet() } += to
                }
                directories(head, set)
                val dependencies = inDependencies || DEPENDENCIES.containsMatchIn(head)
                if (dependencies || CONFIGURED.containsMatchIn(head)) use(statement, set)
                read(statement.statements, set, dependencies)
            }
        }

        /** The source set [head] is said of: `commonMain.dependencies`, `val jvmMain by getting`, `getByName("main")`, `main`. */
        private fun setNamed(head: String): String? {
            val name = SET_VALUE.find(head)?.let { it.groupValues[2].ifEmpty { it.groupValues[1] } } ?: SET_BY_NAME.find(head)?.groupValues?.get(1)
                ?: SET_PLAIN.find(head)?.groupValues?.get(1)?.let { values[it] ?: it } ?: return null
            return name.takeIf(::isSet)
        }

        private fun isSet(name: String) = name in directories || name in values.values || (if (multiplatform) name.endsWith("Main") || name.endsWith("Test") else name == "main" || name == "test" || name == "testFixtures")

        /** The source set an expression stands for: `commonMain.get()`, `getByName("x")`, `sourceSets["x"]`. */
        private fun setIn(expression: String): String? = BuildScriptText.strings(expression).firstOrNull()
            ?: IDENTIFIER.findAll(expression).map { it.value }.firstOrNull { it != "sourceSets" && it != "kotlin" }?.let { values[it] ?: it }

        /** Code directories given in a script: `kotlin.srcDir("...")`, `java.srcDirs = ["..."]`. */
        private fun directories(head: String, set: String?) {
            val (language, call, given) = SOURCE_DIRECTORY.find(head)?.destructured ?: return
            if (language in OTHER_DIRECTORIES || given.firstOrNull().let { it != '(' && it != '=' && it != '"' && it != '\'' }) return
            // Said of several sets, or of one whose name code works out.
            if (set == null) { generated = true; return }
            if (call == "setSrcDirs" || given.startsWith("=")) placed += set
            val written = Regex(""",(?![^(]*\))""").split(given.trim('=', ' ', '[', ']').removePrefix("(").removePrefix("listOf(").removePrefix("setOf("))
            for (one in written) {
                val directory = project.build.path(one, project.directory)
                if (directory == null) { if (one.any(Char::isLetter)) generated = true } else roots.getOrPut(set) { LinkedHashSet() }.add(directory)
            }
        }

        /** The projects [statement] says are used: by [set], or by the one its configuration's name says. */
        private fun use(statement: BuildScriptText, set: String?) {
            val head = statement.head
            val called = CONFIGURATION.find(head)?.groupValues?.get(1) ?: return
            val (of, kind) = configured(called) ?: return
            val into = (if (of.isEmpty() && set != null) set else if (of.isEmpty()) (if (multiplatform) "commonMain" else "main") else of)
            val api = kind.endsWith("Api") || kind == "Compile"
            val used = used(head)
            for (project in used) uses.getOrPut(into) { ArrayList() } += Use(project, api, "testFixtures(" in head)
            if (used.isEmpty()) for (library in named(head).ifEmpty { listOf(BuildLibraries.UNNAMED) }) libraries.getOrPut(into) { ArrayList() } += Named(library, api)
        }

        /** The libraries [head] names: by a catalog, as Kotlin's or Compose's plugin calls them, or written out. */
        private fun named(head: String): List<String> {
            val build = project.build
            val found = ArrayList<String>()
            for ((_, name) in LIBRARY.findAll(head).map { it.groupValues } + FOUND_LIBRARY.findAll(head).map { it.groupValues }) {
                val alias = name.replace('-', '.').replace('_', '.').removeSuffix(".get")
                build.catalogLibraries[alias]?.let(found::add)
                build.catalogBundles[alias.removePrefix("bundles.")]?.mapNotNullTo(found, build.catalogLibraries::get)
            }
            if (KOTLIN_TEST.containsMatchIn(head)) found += "org.jetbrains.kotlin:kotlin-test:${build.kotlin.orEmpty()}"
            COMPOSE.find(head)?.groupValues?.get(1)?.let { COMPOSE_LIBRARIES[it] }?.let { found += "$it:${build.compose}" }
            for ((_, library, version) in WRITTEN_LIBRARY.findAll(head).map { it.groupValues }) {
                val said = VERSION_IN_CATALOG.find(version)?.groupValues?.get(1)?.let(build.catalogVersions::get) ?: version.takeIf { '$' !in it }
                found += "$library:${said.orEmpty().substringBefore('@')}"
            }
            return found
        }

        /** What a configuration's name says: the source set its uses are of, empty where it names none, and how they are used. */
        private fun configured(name: String): Pair<String, String>? {
            val kind = KINDS.firstOrNull { name.endsWith(it) || name == it.replaceFirstChar(Char::lowercase) } ?: return null
            val of = if (name.length == kind.length) "" else name.removeSuffix(kind)
            return when {
                // Android's build types are main's.
                of == "debug" || of == "release" -> ""
                else -> of
            } to kind
        }

        private fun used(head: String): List<TextProject> {
            val found = ArrayList<TextProject>()
            if ("project" in head) for (path in BuildScriptText.strings(head)) {
                project.build.projects[path] ?.let(found::add) ?: project.build.projects[":$path"]?.takeIf { PROJECT.containsMatchIn(head) }?.let(found::add)
            }
            for (accessor in ACCESSOR.findAll(head)) project.build.let { build -> byAccessor(build)[accessor.groupValues[1]] }?.let(found::add)
            // A library that a build it includes makes.
            if (builds.size > 1) {
                val libraries = LIBRARY.findAll(head).mapNotNull { project.build.catalogLibraries[it.groupValues[1]] } + BuildScriptText.strings(head).filter { it.count { c -> c == ':' } in 1..2 }
                for (library in libraries) {
                    val name = library.split(':').getOrNull(1)?.takeIf { it.isNotEmpty() } ?: continue
                    builds.drop(1).firstNotNullOfOrNull { other -> other.projects.values.firstOrNull { it.name == name && it.path != ":" || it.path == ":" && other.name == name } }?.let(found::add)
                }
            }
            return found.filter { it !== project }
        }

        private fun closure(name: String): Set<String> = LinkedHashSet<String>().also { all ->
            fun add(name: String) { for (parent in parents[name].orEmpty()) if (all.add(parent)) add(parent) }
            add(name)
            if (multiplatform && name != "commonMain" && name != "commonTest") when {
                name.startsWith("android") && isTest(name) -> { all += "commonTest" }
                all.isEmpty() && name.endsWith("Main") -> all += "commonMain"
                all.isEmpty() && isTest(name) && parents[name] == null && "${name.removeSuffix("Test")}Main".let { it in directories || it in parents } -> all += "commonTest"
            }
            all -= name
        }

        /** What [name] is compiled for: every target whose code it is part of. */
        private fun kindsOf(name: String): Set<String> {
            if (!multiplatform) return setOf(if (android) "android" else "jvm")
            // A test set between others is for the targets whose tests depend on it, whether there is main code of its name or not.
            if (isTest(name)) targets.filter { (target, _) -> "${target}Test" == name || name in closure("${target}Test") }.values.toSet().let { if (it.isNotEmpty()) return it }
            val main = mainOf(name) ?: name
            return targets.filter { (target, _) -> "${target}Main" == main || main in closure("${target}Main") }.values.toSet()
        }

        private fun isTest(name: String) = name == "testFixtures" || name == "test" || name.endsWith("Test") || name.startsWith("test") || name.startsWith("androidTest")

        /** The code [name] tests: null where it is no test. */
        private fun mainOf(name: String): String? = when {
            !isTest(name) -> if (multiplatform || name == "main") null else "main"
            !multiplatform -> "main"
            name.startsWith("android") && !name.startsWith("androidNative") -> targets.entries.firstOrNull { it.value == "android" }?.let { "${it.key}Main" } ?: "androidMain"
            else -> name.removeSuffix("Test").let { base ->
                // A compilation of a target's own (`jvmIntegrationTest`) tests that target's code.
                val target = if ("${base}Main" in directories || "${base}Main" in parents || base == "common") base else targets.keys.filter(base::startsWith).maxByOrNull { it.length }
                "${target ?: "common"}Main"
            }
        }

        private fun friendsOf(name: String): List<String> {
            val main = mainOf(name) ?: return emptyList()
            val more = if (multiplatform) "${main.removeSuffix("Main")}Test".let { if (it == name) emptyList() else listOf(it) + closure(it) } else when (name) {
                "test" -> listOf("testFixtures")
                "testFixtures" -> emptyList()
                else -> listOf("test", "testFixtures")
            }
            return (listOf(main) + closure(main) + more).filter { it != name }
        }

        /** The source sets of it that code compiled for [kinds] can use. */
        fun seenBy(kinds: Set<String>): List<String> {
            if (!multiplatform) return listOf("main")
            val sets = names.filter { !isTest(it) && it.endsWith("Main") }
            if (kinds.isEmpty()) return listOf("commonMain").filter(sets::contains)
            return sets.filter { set -> kinds.all { kind ->
                val target = targets.entries.firstOrNull { it.value == kind } ?: if (kind == "android" || kind == "jvm") targets.entries.firstOrNull { it.value == "jvm" || it.value == "android" } else null
                val main = target?.let { "${it.key}Main" } ?: "commonMain"
                set == main || set in closure(main)
            } }
        }

        fun fixtures(): List<String> = listOf("testFixtures").filter(names::contains)

        /** What the source sets [of] use, and what those give their users, with the source sets of each that code for [kinds] can use; the libraries put in [named]. */
        fun seen(of: Collection<String>, kinds: Set<String>, named: MutableSet<String>): List<String> {
            val seen = LinkedHashSet<String>()
            val met = HashSet<TextProject>()
            fun add(used: Sets, use: Use?) {
                val sets = used.seenBy(kinds)
                if (use?.fixtures == true) used.fixtures().forEach { seen += used.id(it) }
                sets.forEach { seen += used.id(it) }
                if (!met.add(used.project)) return
                for (set in (sets + if (used.multiplatform) listOf("commonMain") else emptyList()).distinct()) {
                    for (next in used.uses[set].orEmpty()) if (next.api) add(projects.getValue(next.on), next)
                    for (library in used.libraries[set].orEmpty()) if (library.api) named += library.name
                }
            }
            for (set in of) {
                for (use in uses[set].orEmpty()) add(projects.getValue(use.on), use)
                libraries[set]?.mapTo(named) { it.name }
            }
            // No script says what it uses, or it has Gradle's own code by being a plugin of its.
            if (scripts.all { it.statements.isEmpty() } || project.plugins.any(GRADLES::contains)) named += BuildLibraries.UNNAMED
            return seen.toList()
        }

        /** `:app:main`, after its build's root where that is one included. */
        fun id(name: String) = (if (project.build === build) "" else "${project.build.root}|") + project.path.removeSuffix(":") + ":" + name

        fun rootsOf(name: String): List<Path> {
            val own = if (name in placed) emptyList() else (if (android && !multiplatform && name == "main") listOf(name, "debug") else listOf(name)).flatMap { set -> LANGUAGES.map { src.resolve(set).resolve(it) } }.filter { it.isDirectory() }
            return (own + roots[name].orEmpty().filter { it.exists() }).distinct()
        }

        fun made(name: String): GradleModel.SourceSet {
            val dependsOn = closure(name).filter { it in names }
            val friends = friendsOf(name).filter { it in names && it !in dependsOn }
            val kinds = kindsOf(name)
            val with = listOf(name) + closure(name) + friendsOf(name)
            val named = LinkedHashSet<String>()
            val sees = seen(with, kinds, named)
            val classpath = LaterClasspath(classpath, named, buildLibraries)
            val java = kinds.isNotEmpty() && kinds.all { it == "jvm" || it == "android" }
            val all = scripts.map { it.text }
            return GradleModel.SourceSet(
                id(name), project.path, multiplatform, rootsOf(name).map { it.toString() }, listOf(src.resolve(name).resolve("resources").toString()), classpath, emptyList(),
                friends.map(::id), sees.filter { it != id(name) }, dependsOn.map(::id), emptyList(), project.directory.toString(), emptyList(), platform,
                optIns = all.flatMap { text -> OPT_IN.findAll(text).flatMap { BuildScriptText.strings(it.value) } }.distinct(), test = isTest(name),
                arguments = project.build.kotlin?.let { listOf("-language-version", it, "-api-version", it) }.orEmpty() + all.flatMap { text -> ARGUMENT.findAll(text).map { it.groupValues[1] } }.distinct(),
                unread = GradleModel.Unread(java && !platform.jvm, if (platform.jvm) (if (kinds.isEmpty()) multiplatform && name != "commonMain" && name != "commonTest" else kinds.none { it == "jvm" || it == "android" }) else kinds.none { familyOf(it) == "web" }, generated,
                    (dependsOn.asSequence().map(::id) + friends.map(::id) + sees).any { sets[it]?.first?.generated == true }, namesGiven(listOf(id(name)) + friends.map(::id) + sees), classpath),
            )
        }

        /** The names code of the source sets [ids] can use that Kotlin's analysis does not read: Java's classes, and what plugins make. */
        private fun namesGiven(ids: List<String>): Set<String> {
            val names = HashSet<String>()
            for ((id, of) in sets) if (id in ids) names += of.first.javaClasses(of.second)
            if (projects.keys.any { of -> of.plugins.any { "serialization" in it } }) names += "serializer"
            if ("org.jetbrains.compose" in project.plugins) names += "Res"
            if (android || targets.containsValue("android")) names += listOf("R", "BuildConfig")
            return names
        }

        fun javaClasses(name: String): Set<String> = java.getOrPut(name) {
            val found = HashSet<String>()
            for (root in rootsOf(name)) runCatching { Files.walk(root).use { files -> files.filter { it.name.endsWith(".java") }.forEach { found += it.name.removeSuffix(".java") } } }
            found
        }
        private val java = HashMap<String, Set<String>>()
    }

    /** Every source set by its id. */
    private val sets: Map<String, Pair<Sets, String>> by lazy { projects.values.flatMap { of -> of.names.map { of.id(it) to (of to it) } }.toMap() }

    /** A build's projects by their type-safe accessors: `projects.coreUi` is `:core-ui`. */
    private fun byAccessor(build: TextBuild): Map<String, TextProject> = accessors.getOrPut(build) {
        build.projects.values.associateBy { project ->
            project.path.split(':').filter { it.isNotEmpty() }.joinToString(".") { part -> part.split('-', '_', '.').filter { it.isNotEmpty() }.mapIndexed { i, word -> if (i == 0) word else word.replaceFirstChar(Char::uppercase) }.joinToString("") }
        }
    }

    private companion object {
        const val MULTIPLATFORM = "org.jetbrains.kotlin.multiplatform"
        val LANGUAGES = listOf("kotlin", "java")

        /** The plugins, by a part of their ids, known to write no Kotlin that a project's code uses: any other may. */
        val WITHOUT_CODE = Regex(
            """^(java|groovy|scala|application|base|distribution|idea|eclipse|signing|checkstyle|pmd|jacoco|war|version-catalog|jvm-|kotlin|test-)|^org\.(jetbrains\.(?!kotlin\.kapt)|gradle\.|jlleitschuh)|""" +
                """^(com\.android|androidx\.(baselineprofile|benchmark)|com\.gradle)\b|publish|dokka|lint|detekt|spotless|shadow|versions|nexus|release|jmh|atomicfu|compatibility|foojay|dependency-analysis|sonar|git-properties""",
        )

        /** The directories of a source set that hold no code. */
        val OTHER_DIRECTORIES = setOf("resources", "assets", "res", "manifest", "aidl", "jniLibs")

        /** Kotlin's own hierarchy: each group of targets, with the one above it. */
        val GROUPS = listOf(
            "native" to "common", "apple" to "native", "ios" to "apple", "tvos" to "apple", "watchos" to "apple", "macos" to "apple",
            "linux" to "native", "mingw" to "native", "androidNative" to "native", "web" to "common",
        )

        /** A target of each group, where a build's targets are not read. */
        val DEFAULT_GROUPS = mapOf("native" to "linuxX64", "apple" to "macosArm64", "ios" to "iosArm64", "macos" to "macosArm64", "linux" to "linuxX64", "mingw" to "mingwX64", "web" to "js", "tvos" to "tvosArm64", "watchos" to "watchosArm64")
        val APPLE = listOf("ios", "tvos", "watchos", "macos")
        val WITH_FAMILIES = APPLE + listOf("linux", "mingw", "androidNative")

        fun familyOf(kind: String): String? = when {
            kind == "js" || kind.startsWith("wasm") -> "web"
            else -> WITH_FAMILIES.firstOrNull(kind::startsWith)
        }

        /** Whether a hierarchy's `with...()` of [with] takes a target of [kind]. */
        fun isOf(kind: String, with: String): Boolean = when (with) {
            "native" -> familyOf(kind).let { it != null && it != "web" }
            "apple" -> APPLE.any(kind::startsWith)
            "wasm" -> kind.startsWith("wasm")
            in WITH_FAMILIES -> kind.startsWith(with)
            else -> kind == with || kind == "android" && with.startsWith("android") && !with.startsWith("androidNative")
        }

        const val TARGETS = "jvm|androidTarget|androidLibrary|android|js|wasmJs|wasmWasi|ios|linuxX64|linuxArm64|mingwX64|macosX64|macosArm64|iosX64|iosArm64|iosSimulatorArm64|" +
            "tvosX64|tvosArm64|tvosSimulatorArm64|watchosX64|watchosArm32|watchosArm64|watchosSimulatorArm64|watchosDeviceArm64|androidNativeX64|androidNativeX86|androidNativeArm32|androidNativeArm64"
        val TARGET = Regex("""(?<![\w."'])($TARGETS)(?![\w.])(?:\s*\(\s*(?:["']([^"']+)["'])?|\s*$)""")
        val TARGET_NAME = Regex(TARGETS)
        val GROUP = Regex("""^group\(\s*"([^"]+)"""")
        val WITH = Regex("""\bwith(\w+)\(""")

        val SET_VALUE = Regex("""^(?:val|def)\s+(\w+)\s*(?:by\s+(?:\w+\.)*(?:creating|getting|registering|existing)|=\s*(?:\w+\.)*(?:create|maybeCreate|getByName|named|register)\(\s*["']([^"']+)["'])""")
        val SET_BY_NAME = Regex("""^(?:\w+\.)*(?:getByName|named|create|maybeCreate|register|sourceSets)\s*[(\[]\s*["']([^"']+)["']\s*[)\]]""")
        val SET_PLAIN = Regex("""^(?:kotlin\.)?(?:sourceSets\.)?(\w+)(?=$|\.|\s*\{)""")
        val IDENTIFIER = Regex("""\w+""")
        val DEPENDS_ON = Regex("""(?:^|[\s;])?([\w.()\["'\]]*?)\.?\bdependsOn\(((?:[^()]|\([^()]*\))*)\)""")
        val SOURCE_DIRECTORY = Regex("""(?:\b(\w+)\.)?\b(srcDirs?|setSrcDirs)\b\s*(.*)$""")
        val DEPENDENCIES = Regex("""(?:^|\.)dependencies$""")

        /** A use written outside `dependencies`: a plugin class' `add("implementation", project(...))`. */
        val CONFIGURED = Regex("""^add\(\s*["']\w+["']""")
        val CONFIGURATION = Regex("""^(?:add\(\s*)?["']?(\w+)["']?""")
        val KINDS = listOf("CompileOnlyApi", "Api", "Implementation", "CompileOnly", "Compile")
        val PROJECT = Regex("""\bproject\(""")
        val ACCESSOR = Regex("""\bprojects\.([\w.]+)""")
        val LIBRARY = Regex("""\blibs\.([\w.]+)""")
        val FOUND_LIBRARY = Regex("""\bfind(?:Library|Bundle)\(\s*["']([\w.-]+)["']""")
        val KOTLIN_TEST = Regex("""\bkotlin\(\s*["']test(?:-[\w-]+)?["']""")
        val WRITTEN_LIBRARY = Regex("""["']([\w.-]+:[\w.-]+)(?::([^"']*))?["']""")
        val VERSION_IN_CATALOG = Regex("""\blibs\.versions\.([\w.]+?)\.get\(\)""")

        /** What Compose Multiplatform's plugin calls its libraries by: `compose.material3`. */
        val COMPOSE = Regex("""(?<![.\w])compose\.([\w.]+)""")
        val COMPOSE_LIBRARIES = listOf(
            "runtime" to "runtime:runtime", "runtimeSaveable" to "runtime:runtime-saveable", "foundation" to "foundation:foundation", "animation" to "animation:animation", "material" to "material:material",
            "material3" to "material3:material3", "ui" to "ui:ui", "components.resources" to "components:components-resources", "materialIconsExtended" to "material:material-icons-extended",
        ).associate { (name, library) -> name to "org.jetbrains.compose.$library" }
        val OPT_IN = Regex("""\boptIn(?:\.add|\.addAll)?\([^)]*\)""")

        /** The plugins that give a project Gradle's own code. */
        val GRADLES = setOf("java-gradle-plugin", "kotlin-dsl", "org.gradle.kotlin.kotlin-dsl", "groovy-gradle-plugin")
        val ARGUMENT = Regex("""["'](-X[\w-]+(?:=[\w,:.-]+)?)["']""")
    }
}
