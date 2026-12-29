package ditto.ide.gradle

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Path

/**
 * What the IDE knows of a Gradle build, read from Gradle itself ([GradleSync]): each source set's directories and the
 * classpath its code compiles against, and each Kotlin build script's classpath and imports. Kept on disk beside the
 * fingerprint of the files it was read from ([BuildFiles]), so a build whose files have not changed is never asked again.
 */
class GradleModel(
    /** The build's root directory, where its settings file is. */
    val root: String,
    /** [BuildFiles.fingerprint] of [buildFiles] as they were when the model was read. */
    val fingerprint: String,
    /** The files the model depends on: settings, build scripts, properties, version catalogues, the wrapper's properties. */
    val buildFiles: List<String>,
    /** The directories whose files the fingerprint also covers: included builds and `buildSrc`, whose code builds the scripts' plugins. */
    val buildCode: List<String>,
    val sourceSets: List<SourceSet>,
    val scripts: List<Script>,
    /** The configurations Gradle could not resolve all of, each with why: the rest of the build is read. */
    val failures: List<String> = emptyList(),
    /**
     * The files on the analysed compilations' classpaths that a task of the build makes, which are not code of the
     * build's (generated classes, a cinterop's klib): made after the model is read ([GradleBuilds]), as a terminal's
     * build makes them before compiling.
     */
    val made: List<Made> = emptyList(),
    /** The files its code is compiled against that builds it includes make. */
    val included: List<Included> = emptyList(),
) {
    /** A [file] of [project] (`:interpreter`) of the included build at [root], as Gradle makes it for the build including it. */
    class Included(val file: String, val root: String, val project: String)

    /** A [file] the task at [task] (`:project:task`) makes. */
    class Made(val task: String, val file: String)

    /**
     * A source set, by its [id] (`:app:main`, `:shared:jvmMain`) of its project [module]: [roots] are its code's directories
     * and [resources] its resources'; [classpath] what its code compiles against (in its JVM compilation, for a
     * [multiplatform] set), and [friendsClasspath] what its friends' is compiled against beyond that (main's `compileOnly`
     * libraries, for test); [friends], the source sets whose `internal` declarations it sees (main's, for test); [sees],
     * those of the projects it uses, analysed as modules of their own; [dependsOn], the multiplatform source sets it
     * gives the `actual`s of (`commonMain`, for `jvmMain`); [filters], the patterns Gradle picks its files of a root by
     * (a build script's `include` and `exclude`). Source sets are named by their ids.
     */
    class SourceSet(
        val id: String,
        val module: String,
        val multiplatform: Boolean,
        val roots: List<String>,
        val resources: List<String>,
        val classpath: List<String>,
        val friendsClasspath: List<String>,
        val friends: List<String>,
        val sees: List<String>,
        val dependsOn: List<String>,
        val filters: List<Filter>,
        /** Its project's directory. */
        val directory: String,
        /** The options of the compiler plugins its compilation's Kotlin is compiled with, `<id>:<key>=<value>`. */
        val compilerPlugins: List<String>,
        /** What its compilation compiles for: its [classpath] is a JVM classpath, else klibs. */
        val platform: Platform = Platform.JVM,
        /** The opt-in requirements its code is compiled with (`languageSettings.optIn`): annotations' qualified names. */
        val optIns: List<String> = emptyList(),
        /** Whether its code is tests: compiled in test compilations alone. */
        val test: Boolean = false,
        /**
         * What its compilation makes of its code (its classes' directories, its jar): where another build compiles
         * against one of them (an included build's), that build's code is read from this set's sources.
         */
        val makes: List<String> = emptyList(),
        /**
         * The arguments its compilation's Kotlin is compiled with that say how its code is read: the language and API
         * versions (Kotlin's plugin's own where the build names none) and the build's free arguments
         * (`-Xcontext-parameters`), as `kotlinc` takes them.
         */
        val arguments: List<String> = emptyList(),
        /** The Java version its Java is compiled for (`--release`, else its toolchain's); 0 where the build names none. */
        val javaRelease: Int = 0,
        /** The arguments its Java is compiled with that change what compiles (`--enable-preview`, `--add-exports`, ...). */
        val javaArgs: List<String> = emptyList(),
        /** The files the compiler plugins its compilation's Kotlin is compiled with are loaded from. */
        val pluginClasspath: List<String> = emptyList(),
        /** What its code may use that is not known, where its build was read as text ([GradleText]); null where Gradle read it. */
        val unread: Unread? = null,
    ) {
        /**
         * This set as one of another build's sets is named among the analysed build's: its id and the ids it names
         * (those it depends on, its friends, the sets it sees) put after its build's [root] and `|`.
         */
        fun inBuild(root: String): SourceSet {
            fun of(id: String) = "$root|$id"
            return SourceSet(
                of(id), module, multiplatform, roots, resources, classpath, friendsClasspath, friends.map(::of), sees.map(::of), dependsOn.map(::of),
                filters, directory, compilerPlugins, platform, optIns, test, makes, arguments, javaRelease, javaArgs, pluginClasspath, unread,
            )
        }

        /** Whether [file] is one of this source set's code files: under one of its roots, and taken by its patterns there. */
        fun holds(file: Path): Boolean = roots.any { root -> file.startsWith(root) && takes(root, file) }

        /**
         * Whether [root]'s patterns take [file]: those of the source directory set of the file's language that holds the root
         * (Kotlin's for `.kt`, Java's for `.java`), else those of any set holding it, or every file where none says.
         */
        private fun takes(root: String, file: Path): Boolean {
            val of = filters.filter { it.root == root }
            if (of.isEmpty()) return true
            val relative = Path.of(root).relativize(file).joinToString("/")
            val language = when (file.fileName.toString().substringAfterLast('.')) {
                "kt" -> Filter.KOTLIN
                "java" -> Filter.JAVA
                else -> null
            }
            return (of.filter { it.language == language }.ifEmpty { of }).any { it.patterns.takes(relative) }
        }
    }

    /**
     * What a source set of a build read as text is not known to have: [libraries] of its, or their versions; Java's and the Kotlin/JVM
     * standard library's own names where it is [java]'s; what its own platform has where it is analysed for another
     * ([foreign]); code its build [generated], for itself or for a project it uses ([generatedElsewhere]); and declarations
     * of [names], written in another language than Kotlin or made by the build's plugins.
     */
    class Unread internal constructor(val java: Boolean, val foreign: Boolean, val generated: Boolean, val generatedElsewhere: Boolean = false, val names: Set<String> = emptySet(), private val classpath: LaterClasspath? = null) {
        /** Whether a library may be missing or another version. Asked only of code that is looked at: it is found out by reading them. */
        val libraries: Boolean get() = classpath?.isWhole != true

        /** Whether the library that [file] is of is another version than the build asks for. */
        fun isOther(file: String): Boolean = classpath?.isOther(file) == true

        companion object {
            /** Of a file of the build that no source set found is known to hold: anything may be missing. */
            val ALL = Unread(java = true, foreign = true, generated = true)
        }
    }

    /**
     * The patterns on [root] of one source directory set, of [language] ([KOTLIN] or [JAVA]): its own `include` and
     * `exclude`. Its filter, which picks the files of its language (Java's takes `.java` files), is not kept: a file's
     * language is its type's.
     */
    class Filter(val root: String, val language: String, val patterns: Patterns) {
        companion object {
            const val KOTLIN = "kotlin"
            const val JAVA = "java"
        }
    }

    /**
     * Gradle's pattern set: Ant patterns on a file's path in its source directory, taking a file any include matches and
     * no exclude does, of it or of a directory it is in (an excluded directory's files are never walked).
     */
    class Patterns(val includes: List<String>, val excludes: List<String>) {
        private val include = includes.map(::regex)
        private val exclude = excludes.map(::regex)

        fun takes(relative: String): Boolean {
            if (include.isNotEmpty() && include.none { it.matches(relative) }) return false
            var directory = relative
            while (true) {
                if (exclude.any { it.matches(directory) }) return false
                directory = directory.substringBeforeLast('/', "").ifEmpty { return true }
            }
        }

        private companion object {
            /**
             * [pattern] as a regular expression: `**` any directories, `*` any characters of a name, `?` one; a trailing `/` any
             * directories and files below; `\` a directory's separator too, as Gradle reads it.
             */
            fun regex(pattern: String): Regex {
                val written = pattern.replace('\\', '/')
                val segments = (if (written.endsWith('/')) "$written**" else written).split('/').filter { it.isNotEmpty() }
                    // `**/**` is `**`.
                    .fold(ArrayList<String>()) { kept, segment -> kept.apply { if (segment != "**" || lastOrNull() != "**") add(segment) } }
                val out = StringBuilder()
                segments.forEachIndexed { i, segment ->
                    if (segment == "**") out.append(
                        when {
                            i == segments.lastIndex -> if (i == 0) ".*" else "(?:/.*)?"
                            i == 0 -> "(?:.*/)?"
                            else -> "/(?:.*/)?"
                        },
                    ) else {
                        if (i > 0 && segments[i - 1] != "**") out.append('/')
                        for (c in segment) out.append(
                            when (c) {
                                '*' -> "[^/]*"
                                '?' -> "[^/]"
                                else -> Regex.escape(c.toString())
                            },
                        )
                    }
                }
                return Regex(out.toString())
            }
        }
    }

    /** A Kotlin build script (`build.gradle.kts`, `settings.gradle.kts`, an init script) and what Gradle compiles it with. */
    class Script(val file: String, val classpath: List<String>, val imports: List<String>)

    /**
     * The source set [file] is code of: the one with the deepest root where roots nest, and where sets share that
     * root, that of the project whose directory holds it (a project's, of a file an included build compiles too), then
     * one Gradle builds here (a directory given to several native targets' sets is read as the host's target's).
     */
    fun sourceSetOf(file: Path): SourceSet? = sourceSets.filter { it.holds(file) }.maxWithOrNull(
        compareBy<SourceSet> { set -> set.roots.filter { file.startsWith(it) }.maxOf { it.length } }
            .thenBy { set -> if (file.startsWith(set.directory)) set.directory.length else -1 }
            .thenBy { set -> set.platform.kind != Platform.NATIVE || set.platform.target.startsWith(Platform.HOST_FAMILY) },
    )

    /**
     * The source set a Kotlin script [file] (`hud.dota.xml.kts`, under a project's directory but in no set's code) is
     * analysed with: of the main JVM sets of the deepest project whose directory holds it, the first whose classpath
     * [carries] a script definition. The script sees that set's code and libraries.
     */
    fun scriptSetOf(file: Path, carries: (SourceSet) -> Boolean): SourceSet? {
        val sets = sourceSets.filter { file.startsWith(it.directory) && it.platform.jvm && !it.test }
        val deepest = sets.maxOfOrNull { it.directory.length } ?: return null
        return sets.filter { it.directory.length == deepest }.firstOrNull(carries)
    }

    /**
     * Whether [dir] is the directory of one of the build's projects (one with a build script Gradle compiles, or with
     * source sets): not that of a build it includes, or its `buildSrc`, which are builds of their own.
     */
    fun hasProject(dir: Path): Boolean =
        buildCode.none { Path.of(it) == dir } && (scripts.any { Path.of(it.file).parent == dir } || sourceSets.any { Path.of(it.directory) == dir })

    /** The build script [file] is, where Gradle compiles it. */
    fun scriptOf(file: Path): Script? = scripts.firstOrNull { Path.of(it.file) == file }

    /** The same model under [fingerprint]. */
    fun withFingerprint(fingerprint: String) = GradleModel(root, fingerprint, buildFiles, buildCode, sourceSets, scripts, failures, made, included)

    /** The same model, of whose files its tasks make [made] alone. */
    fun withMade(made: List<Made>) = GradleModel(root, fingerprint, buildFiles, buildCode, sourceSets, scripts, failures, made, included)

    /**
     * Every code directory of the build's source sets, their packages' roots, each with whether it holds tests: a
     * directory of a test set's alone.
     */
    val codeRoots: Map<Path, Boolean> by lazy {
        HashMap<Path, Boolean>().also { roots ->
            for (set in sourceSets) for (root in set.roots) roots.merge(Path.of(root), set.test, Boolean::and)
        }
    }

    /** The source sets whose compilation makes each file made of its code ([SourceSet.makes]). */
    val makers: Map<String, List<SourceSet>> by lazy {
        HashMap<String, MutableList<SourceSet>>().also { makers -> for (set in sourceSets) for (file in set.makes) makers.getOrPut(file) { ArrayList() } += set }
    }

    /** Writes the model as [read] reads it. */
    fun write(out: DataOutputStream) {
        out.writeInt(FORMAT)
        out.writeUTF(root)
        out.writeUTF(fingerprint)
        out.strings(buildFiles)
        out.strings(buildCode)
        out.writeInt(sourceSets.size)
        for (set in sourceSets) {
            out.writeUTF(set.id)
            out.writeUTF(set.module)
            out.writeBoolean(set.multiplatform)
            out.strings(set.roots)
            out.strings(set.resources)
            out.strings(set.classpath)
            out.strings(set.friendsClasspath)
            out.strings(set.friends)
            out.strings(set.sees)
            out.strings(set.dependsOn)
            out.writeUTF(set.directory)
            out.strings(set.compilerPlugins)
            out.writeUTF(set.platform.kind)
            out.writeUTF(set.platform.target)
            out.writeUTF(set.platform.home)
            out.strings(set.optIns)
            out.writeBoolean(set.test)
            out.strings(set.makes)
            out.strings(set.arguments)
            out.writeInt(set.javaRelease)
            out.strings(set.javaArgs)
            out.strings(set.pluginClasspath)
            out.writeInt(set.filters.size)
            for (filter in set.filters) {
                out.writeUTF(filter.root)
                out.writeUTF(filter.language)
                out.strings(filter.patterns.includes)
                out.strings(filter.patterns.excludes)
            }
        }
        out.writeInt(scripts.size)
        for (script in scripts) {
            out.writeUTF(script.file)
            out.strings(script.classpath)
            out.strings(script.imports)
        }
        out.strings(failures)
        out.strings(made.map { it.task })
        out.strings(made.map { it.file })
        out.strings(included.map { it.file })
        out.strings(included.map { it.root })
        out.strings(included.map { it.project })
    }

    /**
     * What a compilation compiles for: the JVM, a Kotlin/Native [target] (`linux_x64`) with the Kotlin/Native
     * distribution at [home], whose standard library and platform libraries its compiler adds, or WebAssembly ([target]
     * `js` or `wasi`).
     */
    data class Platform(val kind: String, val target: String = "", val home: String = "") {
        val jvm: Boolean get() = kind == "jvm"

        /** Whether code compiled for [other] can be compiled against this one's: the same target, of whichever Kotlin. */
        fun compilesAs(other: Platform): Boolean = kind == other.kind && target == other.target

        companion object {
            val JVM = Platform("jvm")
            const val NATIVE = "native"
            const val WASM = "wasm"

            /** The prefix of the Kotlin/Native targets of the system the IDE runs on: Gradle builds those here. */
            internal val HOST_FAMILY = System.getProperty("os.name").lowercase().let {
                when {
                    it.startsWith("windows") -> "mingw_"
                    it.startsWith("mac") -> "macos_"
                    else -> "linux_"
                }
            }
        }
    }

    companion object {
        /** The version of [write]'s format: a model written in another is read again from Gradle. */
        private const val FORMAT = 16

        /** The model [write] wrote, or null where it was written in another format. */
        fun read(input: DataInputStream): GradleModel? {
            if (input.readInt() != FORMAT) return null
            val root = input.readUTF()
            val fingerprint = input.readUTF()
            val buildFiles = input.strings()
            val buildCode = input.strings()
            val sets = List(input.readInt()) {
                SourceSet(
                    input.readUTF(), input.readUTF(), input.readBoolean(),
                    input.strings(), input.strings(), input.strings(), input.strings(), input.strings(), input.strings(), input.strings(),
                    directory = input.readUTF(),
                    compilerPlugins = input.strings(),
                    platform = Platform(input.readUTF(), input.readUTF(), input.readUTF()),
                    optIns = input.strings(),
                    test = input.readBoolean(),
                    makes = input.strings(),
                    arguments = input.strings(),
                    javaRelease = input.readInt(),
                    javaArgs = input.strings(),
                    pluginClasspath = input.strings(),
                    filters = List(input.readInt()) { Filter(input.readUTF(), input.readUTF(), Patterns(input.strings(), input.strings())) },
                )
            }
            val scripts = List(input.readInt()) { Script(input.readUTF(), input.strings(), input.strings()) }
            val failures = input.strings()
            val made = input.strings().zip(input.strings(), ::Made)
            val files = input.strings()
            val roots = input.strings()
            val projects = input.strings()
            return GradleModel(root, fingerprint, buildFiles, buildCode, sets, scripts, failures, made, files.indices.map { Included(files[it], roots[it], projects[it]) })
        }

        private fun DataOutputStream.strings(strings: List<String>) {
            writeInt(strings.size)
            strings.forEach(::writeUTF)
        }

        private fun DataInputStream.strings(): List<String> = List(readInt()) { readUTF() }
    }
}
