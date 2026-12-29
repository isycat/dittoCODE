package ditto.ide.gradle

import java.io.File

/**
 * The build's projects as the IDE's own model of them gives them (`ditto-ide-model.gradle`, an init script Gradle
 * runs with the build's own plugins): their source sets as [GradleModel.SourceSet]s, each with the classpath of the
 * compilation it is analysed as (a JVM one's, else a Kotlin/Native or wasm one's klibs), what it depends on, the projects' source sets it sees, and what failed to resolve.
 */
internal object IdeModelText {
    private class Project(val path: String) {
        val sets = LinkedHashMap<String, Set>()
        val compilations = LinkedHashMap<String, Compilation>()
        val scripts = ArrayList<String>()
        var directory = ""
    }

    private class Set(val name: String, val multiplatform: Boolean, val roots: List<String>, val resources: List<String>) {
        val dependsOn = ArrayList<String>()
        val optIns = ArrayList<String>()
        val filters = ArrayList<GradleModel.Filter>()
    }

    private class Compilation(val id: String, val platform: String, val sets: List<String>) {
        val classpath = ArrayList<String>()
        /** Its classpath as read, in order: each file, and whether it is from no repository (on it unless a project of the build makes it). */
        val read = ArrayList<Pair<String, Boolean>>()
        /** The projects it uses, each with the file of theirs it is compiled against. */
        val uses = ArrayList<Pair<String, String>>()
        val makes = ArrayList<String>()
        val sees = ArrayList<String>()
        /** The options of the compiler plugins its Kotlin is compiled with (`plugin` lines), and the files they are loaded from (`pluginClasspath` lines). */
        val plugins = ArrayList<String>()
        val pluginClasspath = ArrayList<String>()
        /** The arguments its Kotlin is compiled with (`argument` lines). */
        val arguments = ArrayList<String>()
        /** The files of its classpath, and the directories of its code, that a task makes of what is no code of the build's (`make` lines). */
        val made = ArrayList<GradleModel.Made>()
        /**
         * Its compiler plugins' options, and the files they are loaded from: as its compile task has them, then those its
         * build gives the compiler as arguments (`-P plugin:<id>:<key>=<value>`, `-Xplugin=<files>`).
         */
        val pluginOptions: List<String> get() = (plugins + arguments.zipWithNext().filter { it.first == "-P" }.flatMap { it.second.split(',') }.map { it.removePrefix("plugin:") }).distinct()
        val pluginFiles: List<String> get() = (pluginClasspath + arguments.filter { it.startsWith(PLUGIN) }.flatMap { it.removePrefix(PLUGIN).split(',') }).distinct()
        /** Whether it compiles tests (a `tests` line). */
        var tests = false
        /** The Java version and arguments its Java is compiled with (a `javac` line). */
        var javaRelease = 0
        var javaArgs = emptyList<String>()
        /** Its Kotlin/Native or wasm target, as the `target` line gives it. */
        var target: GradleModel.Platform? = null
        val jvm: Boolean get() = platform == "jvm" || platform == "androidJvm"

        /** What it compiles for, where the IDE analyses it: the JVM, a Kotlin/Native target, wasm. */
        val analysed: GradleModel.Platform? get() = if (jvm) GradleModel.Platform.JVM else target
    }

    /** The compiler's argument that names files its plugins are loaded from. */
    private const val PLUGIN = "-Xplugin="

    /** The source sets [text] names, the build scripts of its projects, and the configurations that failed with why. */
    class Read(val sourceSets: List<GradleModel.SourceSet>, val scripts: List<String>, val failures: List<String>, val made: List<GradleModel.Made> = emptyList(), val included: List<GradleModel.Included> = emptyList())

    fun read(text: String): Read {
        val projects = LinkedHashMap<String, Project>()
        val failures = ArrayList<String>()
        val included = LinkedHashMap<String, GradleModel.Included>()
        fun directories(field: String) = field.split(File.pathSeparator).filter { it.isNotEmpty() }
        for (line in text.lineSequence()) {
            val fields = line.split('\t')
            if (fields.size < 2) continue
            val project = projects.getOrPut(fields[1]) { Project(fields[1]) }
            fun compilation() = project.compilations[fields[2]]
            when (fields[0]) {
                "project" -> project.directory = fields.getOrElse(2) { "" }
                "script" -> project.scripts += fields[2]
                "set" -> project.sets[fields[2]] = Set(fields[2], fields[3] == "multiplatform", directories(fields[4]), directories(fields.getOrElse(5) { "" }))
                "dependsOn" -> project.sets[fields[2]]?.dependsOn?.add(fields[3])
                "optIn" -> project.sets[fields[2]]?.optIns?.add(fields[3])
                "filter" -> project.sets[fields[2]]?.filters?.add(
                    GradleModel.Filter(fields[3], fields.getOrElse(4) { "" }, patterns(fields, 5, 6)),
                )
                "compilation" -> project.compilations[fields[2]] = Compilation(fields[2], fields[3], fields[4].split(',').filter { it.isNotEmpty() })
                "classpath" -> compilation()?.read?.add(fields[3] to false)
                "built" -> {
                    compilation()?.read?.add(fields[3] to true)
                    if (fields.size > 5 && fields[4].isNotEmpty()) included[fields[3]] = GradleModel.Included(fields[3], fields[4], fields[5])
                }
                "uses" -> compilation()?.uses?.add(fields[3] to fields.getOrElse(4) { "" })
                "makes" -> compilation()?.makes?.add(fields[3])
                "sees" -> compilation()?.sees?.add(fields[3])
                "plugin" -> compilation()?.plugins?.add(fields[3])
                "pluginClasspath" -> compilation()?.pluginClasspath?.add(fields[3])
                "argument" -> compilation()?.arguments?.add(fields[3])
                "make" -> compilation()?.made?.add(GradleModel.Made(fields[3], fields.getOrElse(4) { "" }))
                "tests" -> compilation()?.tests = true
                "javac" -> compilation()?.let {
                    it.javaRelease = fields.getOrElse(3) { "" }.toIntOrNull() ?: 0
                    it.javaArgs = fields.getOrElse(4) { "" }.split('\u001F').filter(String::isNotEmpty)
                }
                "target" -> compilation()?.target = GradleModel.Platform(fields[3], fields.getOrElse(4) { "" }, fields.getOrElse(5) { "" })
                "failure" -> failures += "${fields[1]} ${fields[2]}: ${fields.getOrElse(3) { "" }}"
            }
        }
        // A built file a project of the build makes of its sources (its classes, given as `files(task)`) is that project's
        // own code, which is read from its sources; any other (classes generated from what is not source) is a library.
        val made = projects.values.flatMap { project -> project.compilations.values.flatMap { it.makes } }.map { File(it).absoluteFile.toPath() }
        for (project in projects.values) for (compilation in project.compilations.values) {
            for ((file, built) in compilation.read) if (!built || made.none { File(file).absoluteFile.toPath().startsWith(it) }) compilation.classpath += file
        }
        fun id(project: Project, set: String) = "${project.path.trimEnd(':')}:$set"
        // The compilation of a used project [user] is compiled against: the one that makes the file Gradle chose for it
        // (its variant), else, where that file is none's own (a cinterop's klib, which comes beside its project's), the
        // main one that compiles for what [user] does.
        fun producer(used: Project, file: String, user: Compilation): Compilation? =
            used.compilations.values.firstOrNull { file in it.makes }
                ?: used.compilations.values.filter { it.id.substringAfter('/') == "main" }.firstOrNull {
                    if (user.jvm) it.jvm else it.target != null && it.target?.kind == user.target?.kind && it.target?.target == user.target?.target
                }
        val sets = ArrayList<GradleModel.SourceSet>()
        // What the compilations the sets are analysed as are compiled against that a task makes.
        val byTasks = LinkedHashMap<String, GradleModel.Made>()
        for (project in projects.values) for (set in project.sets.values) {
            // The compilation it is analysed as: of those it is compiled in, a JVM one (the JVM target's before Android's),
            // else a Kotlin/Native one (the host's own target first, which Gradle builds here), else a wasm one; of those,
            // the one with the fewest source sets, so a set of several targets reads as its own target's.
            val compilation = project.compilations.values.filter { it.analysed != null && set.name in it.sets }.minWithOrNull(
                compareBy({ rank(it) }, { it.sets.size }),
            ) ?: continue
            val platform = compilation.analysed ?: continue
            for (file in compilation.made) byTasks.putIfAbsent(file.task + '\t' + file.file, file)
            // Whose internals it sees, as Kotlin's associations go: on through those they see (integration tests see test's,
            // and through it main's).
            val seen = LinkedHashSet<Compilation>().also { seen ->
                fun see(of: Compilation) = of.sees.mapNotNull(project.compilations::get).filter { it !== compilation && seen.add(it) }.forEach(::see)
                see(compilation)
            }.toList()
            val friends = seen.flatMap { it.sets }.distinct().map { id(project, it) }
            val sees = compilation.uses.filter { it.first != project.path }.flatMap { (path, file) ->
                val used = projects[path] ?: return@flatMap emptyList()
                producer(used, file, compilation)?.sets.orEmpty().map { id(used, it) }
            }.distinct()
            sets += GradleModel.SourceSet(
                id(project, set.name), project.path, set.multiplatform, set.roots, set.resources, compilation.classpath.distinct(),
                // What its friends are compiled against, which their code is read with where it is read with this set's.
                seen.flatMap { it.classpath }.distinct() - compilation.classpath.toSet(),
                friends, sees, set.dependsOn.filter { it in compilation.sets }.map { id(project, it) }, set.filters, project.directory, compilation.pluginOptions,
                platform, set.optIns.distinct(),
                // A test set: compiled in test compilations alone (commonTest in each target's test).
                test = project.compilations.values.filter { set.name in it.sets }.all { it.tests },
                makes = compilation.makes.distinct(),
                arguments = compilation.arguments,
                javaRelease = compilation.javaRelease,
                javaArgs = compilation.javaArgs,
                pluginClasspath = compilation.pluginFiles,
            )
        }
        return Read(sets, projects.values.flatMap { it.scripts }, failures, byTasks.values.toList(), included.values.toList())
    }

    /** Which compilation a source set is analysed as, the lowest first: JVM, Android's JVM, the host's Kotlin/Native target, another's, wasm. */
    private fun rank(compilation: Compilation): Int = when {
        compilation.platform == "jvm" -> 0
        compilation.jvm -> 1
        compilation.target?.kind == GradleModel.Platform.NATIVE -> if (compilation.target!!.target.startsWith(GradleModel.Platform.HOST_FAMILY)) 2 else 3
        else -> 4
    }

    /** The patterns of fields [includes] and [excludes], each joined by U+001F. */
    private fun patterns(fields: List<String>, includes: Int, excludes: Int): GradleModel.Patterns {
        fun of(index: Int) = fields.getOrElse(index) { "" }.split('\u001F').filter { it.isNotEmpty() }
        return GradleModel.Patterns(of(includes), of(excludes))
    }
}
