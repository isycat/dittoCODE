package ditto.ide.code.kotlin

import ditto.ide.gradle.BuildFiles
import ditto.ide.gradle.GradleBuilds
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * Checks that every Kotlin file of a project resolves as the IDE analyses it: each file's errors (an unresolved name, a
 * type that does not match, ...) counted as the IDE would mark them, without a window. The project's Gradle builds
 * are read first ([GradleBuilds]), as the IDE reads them, so a source set's files are analysed with its classpath and
 * its build scripts with theirs. A project that builds has no errors: every one counted is the IDE's.
 */
object ResolutionCheck {
    /** One file's errors. */
    class Counted(val file: Path, val errors: List<KotlinColouring.Problem>)

    /**
     * What the check found: each file's errors, the builds Gradle could not read, and the Kotlin files of a build that
     * are code of none of its source sets (test data in resources, a build among them too, which is not read), scripts of no definition their project's classpath carries, or build scripts of none of its projects (a project the
     * settings include only with a property set), which Gradle does not compile and which are not counted.
     */
    class Result(
        val files: List<Counted>, val buildFailures: Map<Path, String>, val outside: List<Path> = emptyList(),
        /** Each build's configurations Gradle could not resolve all of, with why: their files' errors are Gradle's too. */
        val unresolvedConfigurations: Map<Path, List<String>> = emptyMap(),
    ) {
        val errors: Int get() = files.sumOf { it.errors.size }
        val unresolved: Int get() = files.sumOf { counted -> counted.errors.count { it.name.startsWith("UNRESOLVED") } }
    }

    /**
     * Checks the Kotlin files (`.kt`) and scripts (`.kts`: Gradle's, and those of a definition on their project's classpath) under [root], whose modules are read from [sourceDirectory] where no
     * build says (the directory the IDE opened's, `Workspace.sourceDirectoryOf`). Waits for Gradle at most [gradleMinutes].
     * Tells [out] of each module as it is checked.
     */
    fun check(root: Path, sourceDirectory: Path?, out: PrintStream, gradleMinutes: Long = 15): Result {
        val files = kotlinFiles(root.toAbsolutePath().normalize())
        GradleBuilds.reads = true
        // The builds, outer ones first: a build among an outer one's resources is data (a test's fixture), not read.
        val pending = files.mapNotNullTo(LinkedHashSet(), GradleBuilds::rootOf)
        val builds = ArrayList<GradleBuilds.Build>()
        val resources = ArrayList<Path>()
        val started = System.nanoTime()
        while (true) {
            pending.removeAll { root -> resources.any(root::startsWith) }
            val outer = pending.filter { root -> pending.none { it != root && root.startsWith(it) } }
            if (outer.isEmpty()) break
            pending.removeAll(outer.toSet())
            // A build's directory an outer build includes as a project is that build's ([GradleBuilds.buildOf]): read once.
            val read = outer.mapNotNull(GradleBuilds::buildOf).distinct().filter { it !in builds }
            if (read.isEmpty()) continue
            out.println("Reading ${read.size} Gradle build(s)")
            GradleBuilds.awaitIdle(gradleMinutes * 60_000)
            builds += read
            resources += read.flatMap { build -> build.model?.sourceSets.orEmpty().flatMap { set -> set.resources.map { build.inIde(Path.of(it)) } } }
        }
        if (builds.isNotEmpty()) out.println("Gradle read in ${(System.nanoTime() - started) / 1_000_000} ms")
        val failures = builds.mapNotNull { build -> build.failure?.let { build.root to it } }.toMap()
        val unresolved = builds.mapNotNull { build -> build.model?.failures?.takeIf { it.isNotEmpty() }?.let { build.root to it } }.toMap()
        val outside = files.filter { file ->
            // Resources are data, a build kept among them too, which is never read.
            if (resources.any(file::startsWith)) return@filter true
            val model = GradleBuilds.modelOf(file)
            if (file.fileName.toString().endsWith(".gradle.kts")) {
                // Where Gradle gave no scripts (its scripts' model failed), every script is checked.
                model != null && model.scripts.isNotEmpty() && GradleBuilds.scriptOf(file) == null
            } else KotlinColouring.sourceSetOf(file) == null && model != null
        }.toSet()
        val checkedFiles = files.filter { it !in outside }
        val problems = KotlinColouring.problemsOf(checkedFiles, sourceDirectory) { checked, millis ->
            val first = checked.keys.first()
            val errors = checked.values.sumOf { problems -> problems.count { it.error } }
            out.println("checked ${checked.size} file(s) in $millis ms, $errors errors: ${root.relativize(if (checked.size == 1) first else first.parent)}")
        }
        for (build in builds.distinct()) build.model?.let(CompilerPlugins::leftOutOf)?.let(out::println)
        return Result(checkedFiles.map { file -> Counted(file, problems[file].orEmpty().filter { it.error }) }, failures, outside.toList(), unresolved)
    }

    /** Writes [result] to [out]: each file with errors, its counts by kind and its first errors, then the totals. */
    fun report(root: Path, result: Result, out: PrintStream) {
        for ((build, failure) in result.buildFailures) out.println("Gradle could not read ${build}: ${failure.lines().take(6).joinToString(" / ")}")
        for ((build, failures) in result.unresolvedConfigurations) {
            out.println("Gradle could not resolve all of ${failures.size} configuration(s) of $build:")
            for (failure in failures.take(EXAMPLES)) out.println("    ${failure.lines().first()}")
        }
        for (counted in result.files) {
            if (counted.errors.isEmpty()) continue
            val text = runCatching { Files.readString(counted.file) }.getOrDefault("")
            val kinds = counted.errors.groupingBy { it.name }.eachCount().entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}" }
            out.println("${root.relativize(counted.file)}: ${counted.errors.size} ($kinds)")
            for (error in counted.errors.take(EXAMPLES)) {
                val line = text.substring(0, error.start.coerceAtMost(text.length)).count { it == '\n' } + 1
                out.println("    $line: ${if (error.name == KotlinAnalysis.FAILED) error.message else error.message.lines().first()}")
            }
        }
        if (result.outside.isNotEmpty()) {
            val directories = result.outside.groupingBy { root.relativize(it.parent).toString() }.eachCount()
            out.println("${result.outside.size} Kotlin files are code of no source set or scripts of no project, not checked: " + directories.entries.take(EXAMPLES).joinToString(", ") { "${it.key} (${it.value})" } + if (directories.size > EXAMPLES) ", ..." else "")
        }
        val failing = result.files.count { it.errors.isNotEmpty() }
        out.println("${result.files.size} files, $failing with errors: ${result.errors} errors, ${result.unresolved} unresolved")
    }

    /** The Kotlin files under [root], but those in directories tools make. */
    private fun kotlinFiles(root: Path): List<Path> {
        val found = ArrayList<Path>()
        fun walk(directory: Path) {
            val children = runCatching { Files.list(directory).use { it.sorted().toList() } }.getOrDefault(emptyList())
            for (child in children) {
                if (child.isDirectory()) {
                    if (!BuildFiles.isMade(child.name)) walk(child)
                } else if (child.name.endsWith(".kt") || child.name.endsWith(".kts")) found.add(child.toAbsolutePath().normalize())
            }
        }
        walk(root)
        return found
    }

    /** How many of a file's errors are written out. */
    private const val EXAMPLES = 3
}
