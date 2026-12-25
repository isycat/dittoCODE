package ditto.ide.gradle

import org.gradle.tooling.CancellationTokenSource
import org.gradle.tooling.GradleConnector
import org.gradle.tooling.internal.consumer.ConnectionFactory
import org.gradle.tooling.internal.consumer.DefaultGradleConnector
import org.gradle.tooling.internal.consumer.DistributionFactory
import org.gradle.tooling.internal.consumer.SynchronizedLogging
import org.gradle.tooling.internal.consumer.loader.CachingToolingImplementationLoader
import org.gradle.tooling.internal.consumer.loader.DefaultToolingImplementationLoader
import org.gradle.tooling.internal.consumer.loader.SynchronizedToolingImplementationLoader
import org.gradle.tooling.model.kotlin.dsl.KotlinDslScriptsModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Path
import kotlin.io.path.isDirectory

/**
 * Reads a build's [GradleModel] from Gradle through its Tooling API, as IntelliJ IDEA's Gradle import does: the IDE's
 * own model, given by an init script (each project's source sets, multiplatform ones with what they depend on, and each
 * compilation's classpath and the projects it uses, every configuration resolved leniently on its own) and the Kotlin DSL's
 * scripts model (each build script's classpath and imports). Gradle runs in a daemon of the IDE's own kind ([ownDaemon]),
 * out of the IDE's process, with the build's own Gradle (its wrapper's). Blocking: called on [GradleBuilds]' thread only.
 */
internal object GradleSync {
    /** A build's root and the Gradle it is read with (its wrapper's distribution, or the installation a terminal runs). */
    private data class Connected(val root: Path, val gradle: Any?)

    /**
     * The connections the reads go through, one per build and Gradle, open as long as a daemon they started may run:
     * Gradle's Tooling API stops the daemons a connector started only while its connections are open ([stopDaemons]).
     * A build whose Gradle changed gets a new one; the one before stays open, so its daemon is still stopped.
     */
    private val connections = java.util.concurrent.ConcurrentHashMap<Connected, Pair<GradleConnector, org.gradle.tooling.ProjectConnection>>()

    /**
     * The arguments that keep a run in a daemon no terminal's or other program's build is given, and that is given none
     * of theirs: Gradle hands an idle daemon to any build that asks for one like it, whoever started it, and stopping it
     * then stops their build. A daemon of low priority is unlike the ones they ask for, and leaves the processor to the
     * person at work. Left idle, by a program that was killed too, it ends after [EDITED_IDLE_MINUTES], not Gradle's three
     * hours (while the program runs, [freeIdle] stops it sooner), unless the build of [root] says how long itself.
     */
    private fun ownDaemon(root: Path): List<String> =
        listOf("-Dorg.gradle.priority=low") +
            (if (propertyOf(root, IDLE_PROPERTY) != null) emptyList() else listOf("-D$IDLE_PROPERTY=${EDITED_IDLE_MINUTES * 60_000}")) +
            givingBack(propertyOf(root, JVM_ARGUMENTS_PROPERTY))

    /**
     * Has the daemon give the heap a run no longer needs back to the system as it waits for the next: Java collects an
     * idle program's heap, and shrinks it, only where told to, so a daemon given 2.5 GB kept 1.5 of them. Before the
     * build's own [jvmArguments], which win over them; a Java that knows one of these not (before 12) passes it over.
     * Nothing where the build names none: Gradle's own are then kept, whose heap is small.
     */
    internal fun givingBack(jvmArguments: String?): List<String> =
        if (jvmArguments.isNullOrBlank()) emptyList() else listOf("-D$JVM_ARGUMENTS_PROPERTY=$GIVE_BACK ${jvmArguments.trim()}")

    private const val GIVE_BACK = "-XX:+IgnoreUnrecognizedVMOptions -XX:G1PeriodicGCInterval=10000 -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=30"

    private const val JVM_ARGUMENTS_PROPERTY = "org.gradle.jvmargs"

    /** How long a daemon waits for another run: an idle one holds hundreds of megabytes, and most projects are read once as they open. */
    private const val IDLE_MINUTES = 1

    /** The same once a build is [edited]: the next change is likely near, and a daemon started for it takes half a minute more. */
    private const val EDITED_IDLE_MINUTES = 10

    /** Whether a person has had a build's files open, or changed them. */
    @Volatile
    var edited = false

    /** How long a daemon of [root] is left idle, in milliseconds: as the build or the person says, else [IDLE_MINUTES], or [EDITED_IDLE_MINUTES]. */
    internal fun idleMillis(root: Path): Long =
        propertyOf(root, IDLE_PROPERTY)?.trim()?.toLongOrNull() ?: ((if (edited) EDITED_IDLE_MINUTES else IDLE_MINUTES) * 60_000L)

    private const val IDLE_PROPERTY = "org.gradle.daemon.idletimeout"

    /** The directory Gradle keeps the person's settings and what it downloads in. */
    internal fun userHome(environment: Map<String, String> = System.getenv()): File = environment["GRADLE_USER_HOME"]?.let(::File) ?: File(System.getProperty("user.home"), ".gradle")

    /** [property] as the `gradle.properties` Gradle reads for [root] says: the Gradle user home's, which wins, else the build's; null where neither names it. */
    private fun propertyOf(root: Path, property: String, environment: Map<String, String> = System.getenv()): String? {
        return listOf(File(userHome(environment), "gradle.properties"), root.resolve("gradle.properties").toFile()).firstNotNullOfOrNull { file ->
            if (file.isFile) runCatching { java.util.Properties().apply { file.reader().use(::load) }.getProperty(property) }.getOrNull() else null
        }
    }

    /**
     * Stops the daemons the runs started, as the IDE ends, each once idle: a build someone gave it all the same (one that
     * asks for low priority too) ends first. Any run of the IDE's is cancelled. Not from a shutdown hook: the Tooling API
     * refuses then.
     */
    fun stopDaemons() = synchronized(connections) {
        for (key in connections.keys.toList()) connections.remove(key)?.let { (connector, _) -> runCatching { connector.disconnect() } }
        freeGradle()
    }

    // What of the Tooling API holds the classes of the Gradles run, and how many runs are at work with it. Guarded by [connections].
    private var tooling: Tooling? = null
    private var running = 0

    // When each build's last run ended, by System.nanoTime. Guarded by [connections].
    private val ended = HashMap<Path, Long>()

    // The same of each build's last read: a daemon that only ran tasks has yet to load what a read runs. Guarded by [connections].
    private val readEnded = HashMap<Path, Long>()

    /**
     * Stops what is left of the daemons, and frees Gradle's classes, once no run was made for as long as a daemon lives
     * idle: there is none left to stop by then, and Gradle's classes take tens of megabytes. The next run loads them again.
     */
    fun freeIdle(now: Long = System.nanoTime()) = synchronized(connections) {
        if (tooling != null && running == 0 && ended.all { (root, at) -> now - at >= idleMillis(root) * 1_000_000 }) stopDaemons()
    }

    /** Whether a daemon that read [root] still waits for its next read, as far as is known here. */
    fun waits(root: Path): Boolean = synchronized(connections) { readEnded[root]?.let { System.nanoTime() - it < idleMillis(root) * 1_000_000 } == true }

    /** Whether Gradle's classes are in memory. */
    internal val loaded: Boolean get() = synchronized(connections) { tooling != null }

    /** Frees Gradle's classes and the files they are read from, where no connection or run needs them. */
    private fun freeGradle() {
        if (running > 0 || connections.isNotEmpty()) return
        tooling?.let { runCatching { it.close() } }
        tooling = null
        ended.clear()
        readEnded.clear()
    }

    /**
     * The Tooling API's connectors, as `GradleConnector.newConnector()` makes them, with a loader of their own: Gradle's
     * API keeps the classes of each Gradle it connected to for as long as the process runs, in one loader for every
     * caller, and a program the editor is part of may use Gradle itself.
     */
    private class Tooling : AutoCloseable {
        private val clock = org.gradle.internal.time.Time.clock()
        private val executors = org.gradle.internal.concurrent.DefaultExecutorFactory()
        private val loader = SynchronizedToolingImplementationLoader(CachingToolingImplementationLoader(DefaultToolingImplementationLoader()))
        private val connections = ConnectionFactory(loader, executors, SynchronizedLogging(clock, org.gradle.internal.operations.DefaultBuildOperationIdFactory()))
        private val distributions = DistributionFactory(clock)

        fun connector(): GradleConnector = DefaultGradleConnector(connections, distributions)

        override fun close() {
            loader.close()
            executors.stop()
        }
    }

    /**
     * [run] with the connection [root] is run through: its Gradle, its own wrapper's (which the Tooling API takes by itself); else,
     * for a build inside another's directory (a buildSrc, an included build, an example), the wrapper of the nearest
     * directory above that has one, as the repository runs it; else the `gradle` on the PATH, as a terminal at it runs.
     * Fails where the run is no longer [wanted], asked as no [stopDaemons] is at work: none starts a daemon after it.
     */
    private fun <T> connected(root: Path, wanted: () -> Boolean, run: (org.gradle.tooling.ProjectConnection) -> T): T {
        val wrapper = wrapperAbove(root)
        val gradle: Any? = if (wrapper != null) wrapperDistribution(wrapper) else terminalGradle(root, toolkit.shell.PersonsEnvironment.of())
        val connection = synchronized(connections) {
            check(wanted()) { "The build is no longer open" }
            val tooling = tooling ?: Tooling().also { tooling = it }
            connections.computeIfAbsent(Connected(root, gradle)) {
                val connector = tooling.connector().forProjectDirectory(root.toFile())
                if (wrapper != null) { if (wrapper != root && gradle is java.net.URI) connector.useDistribution(gradle) }
                else if (gradle is File) connector.useInstallation(gradle)
                connector to connector.connect()
            }.second.also { running++ }
        }
        try {
            return run(connection)
        } finally {
            synchronized(connections) {
                running--
                ended[root] = System.nanoTime()
                // Stopped while it ran: what it held is freed now.
                freeGradle()
            }
        }
    }

    /** The Java [root] is run with, as [terminalJava] finds it: a buildSrc runs with the Java of the build around it. */
    private fun javaOf(root: Path): File? = terminalJava(if (GradleBuilds.isBuildSrc(root)) root.parent else root)

    /**
     * Runs [tasks] of [root] (paths, `:project:task`), as `./gradlew <tasks>` in a terminal at it runs them, in the
     * daemon the reads run in ([ownDaemon]), on half the processors, as the person works meanwhile; one task failing
     * leaves the others run. [cancel] stops it. Throws where Gradle fails, or the run is not [wanted] as it begins.
     */
    fun make(root: Path, tasks: List<String>, cancel: CancellationTokenSource, wanted: () -> Boolean = { true }) {
        val output = ByteArrayOutputStream()
        val java = javaOf(root)
        val workers = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
        try {
            connected(root, wanted) { connection ->
                connection.newBuild().forTasks(*tasks.toTypedArray())
                    .withCancellationToken(cancel.token())
                    .apply { if (java != null) setJavaHome(java) }
                    .setEnvironmentVariables(toolkit.shell.PersonsEnvironment.of())
                    .setStandardOutput(output).setStandardError(output)
                    .withArguments(ownDaemon(root) + listOf("--max-workers=$workers", "--continue"))
                    .run()
            }
        } catch (failure: Exception) {
            throw GradleFailure(failure, output)
        }
    }

    /** Reads [root]'s model; [cancel] stops Gradle where the model is no longer wanted. Throws where Gradle fails, or the read is not [wanted] as it begins. */
    fun read(root: Path, cancel: CancellationTokenSource, wanted: () -> Boolean = { true }): GradleModel =
        connected(root, wanted) { connection ->
            try {
                read(root, connection, cancel)
            } finally {
                synchronized(connections) { readEnded[root] = System.nanoTime() }
            }
        }

    private fun read(root: Path, connection: org.gradle.tooling.ProjectConnection, cancel: CancellationTokenSource): GradleModel {
        val own = ownDaemon(root)
        val output = ByteArrayOutputStream()
        val java = javaOf(root)
        fun <T> model(type: Class<T>, vararg arguments: String): T = connection.model(type)
            .withCancellationToken(cancel.token())
            .apply { if (java != null) setJavaHome(java) }
            // Gradle runs as from a terminal at the project, with nothing of the IDE's launcher.
            .setEnvironmentVariables(toolkit.shell.PersonsEnvironment.of())
            .setStandardOutput(output).setStandardError(output)
            .withArguments(own + arguments)
            .get()
        // One Gradle run: the IDE's own model, asked of each project (its source sets, multiplatform ones too, each
        // configuration resolved alone), the builds the build includes, and the classpath of every script, as the
        // run configured them. Not in classpath mode, which configures a broken build leniently, as if it were whole.
        val ide = runCatching {
            connection.action(IdeModelAction()).withCancellationToken(cancel.token())
                .apply { if (java != null) setJavaHome(java) }
                .setEnvironmentVariables(toolkit.shell.PersonsEnvironment.of())
                .setStandardOutput(output).setStandardError(output)
                .withArguments(own + listOf("--init-script", initScript(root).path))
                .run()
        }
        val read = ide.getOrElse { failure ->
            // As IntelliJ asks for it, in classpath mode, Gradle gives the scripts' model where the build fails to
            // configure too, each script with what it compiles against up to the failure: a broken build's scripts
            // still resolve the Gradle API and their plugins.
            val scripts = runCatching { model(KotlinDslScriptsModel::class.java, CLASSPATH_MODE) }.getOrNull()
            throw GradleFailure(failure, output, scripts?.let(::scriptsOf).orEmpty())
        }
        // Where the run gave no scripts' model, it is asked for alone, as where the build fails.
        val scripts = read.scripts?.map { GradleModel.Script(it.file, it.classpath, it.imports) }
            ?: runCatching { model(KotlinDslScriptsModel::class.java, CLASSPATH_MODE) }.getOrNull()?.let(::scriptsOf)
        val text = IdeModelText.read(read.lines.joinToString("\n"))
        // Script plugins (`apply(from = "gradle/x.gradle.kts")`), which Gradle models only where named, as IntelliJ names them.
        val plugins = scriptPlugins(root, text, scripts.orEmpty())
        val pluginScripts = if (plugins.isEmpty()) emptyList()
        else runCatching { model(KotlinDslScriptsModel::class.java, CLASSPATH_MODE, "-P$SCRIPTS_PROPERTY=" + plugins.joinToString("|")) }.getOrNull()?.let(::scriptsOf).orEmpty()
        return model(root, text, read.included, scripts?.let { known -> known + pluginScripts.filter { plugin -> known.none { it.file == plugin.file } } })
    }

    /** The project property naming the scripts Gradle gives the Kotlin DSL's model of (`KotlinDslScriptsModel`), joined by `|`. */
    private const val SCRIPTS_PROPERTY = "org.gradle.tooling.model.kotlin.dsl.scripts"

    /**
     * The Kotlin scripts of [root]'s projects that are none of those Gradle models by itself (settings, build scripts,
     * init scripts, precompiled script plugins in `src`): the script plugins build scripts apply, under a directory of the
     * build that no build of its own holds (a directory with settings of its own counts where the build has a project there).
     */
    private fun scriptPlugins(root: Path, ide: IdeModelText.Read, scripts: List<GradleModel.Script>): List<String> {
        val projects = (ide.scripts.mapNotNull { Path.of(it).parent } + ide.sourceSets.map { Path.of(it.directory) }).toSet()
        val known = scripts.mapTo(HashSet()) { Path.of(it.file) } + ide.scripts.map { Path.of(it) }
        val found = ArrayList<String>()
        fun walk(dir: Path) {
            val children = runCatching { java.nio.file.Files.list(dir).use { it.sorted().toList() } }.getOrDefault(emptyList())
            for (child in children) {
                val name = child.fileName.toString()
                if (child.isDirectory()) {
                    if (BuildFiles.isMade(name) || name == "src" || name == "buildSrc") continue
                    if (child !in projects && listOf("settings.gradle.kts", "settings.gradle").any { java.nio.file.Files.isRegularFile(child.resolve(it)) }) continue
                    walk(child)
                } else if (name.endsWith(".gradle.kts") && child !in known && name != "build.gradle.kts" && name != "settings.gradle.kts" &&
                    !name.endsWith(".settings.gradle.kts") && name != "init.gradle.kts" && !name.endsWith(".init.gradle.kts")
                ) found.add(child.toString())
            }
        }
        walk(root)
        return found
    }

    /**
     * The Java `./gradlew` run in a terminal at [root] runs Gradle on, where Gradle is not told one itself: `JAVA_HOME`,
     * else the `java` found on `PATH`, as the wrapper's script finds it. Null where the build names its own (a `gradle.properties` Gradle reads, the build's or the Gradle user home's,
     * names `org.gradle.java.home`, or `gradle/gradle-daemon-jvm.properties` names the daemon's Java), which Gradle then
     * uses, or where no Java is found. The Tooling API would otherwise run Gradle on the IDE's own runtime, which the build's dependencies may
     * not accept: a library made for a newer Java fails to resolve on an older one.
     */
    internal fun terminalJava(root: Path, environment: Map<String, String> = System.getenv()): File? {
        val named = propertyOf(root, "org.gradle.java.home", environment) != null
        // A build naming the Java its daemon runs on (`gradle/gradle-daemon-jvm.properties`) has Gradle choose it.
        if (named || root.resolve("gradle").resolve("gradle-daemon-jvm.properties").toFile().isFile) return null
        environment["JAVA_HOME"]?.takeIf { it.isNotBlank() }?.let { home -> File(home).takeIf { it.isDirectory } }?.let { return it }
        val executable = if (System.getProperty("os.name").startsWith("Windows")) listOf("java.exe") else listOf("java")
        val path = environment.entries.firstOrNull { it.key.equals("PATH", ignoreCase = true) }?.value ?: return null
        for (directory in path.split(File.pathSeparator)) for (name in executable) {
            val found = File(directory.trim('"'), name)
            // The home of the Java the command runs: links followed (`/usr/bin/java`), the directory above its `bin`.
            if (found.isFile) return runCatching { found.toPath().toRealPath().parent.parent.toFile() }.getOrNull()?.takeIf { File(it, "bin").isDirectory }
        }
        return null
    }

    /** The nearest of [root] and the directories above it that holds a Gradle wrapper, or null where none does. */
    internal fun wrapperAbove(root: Path): Path? =
        generateSequence(root) { it.parent }.firstOrNull { it.resolve("gradle").resolve("wrapper").resolve("gradle-wrapper.properties").toFile().isFile }

    /** The distribution [root]'s wrapper names (`distributionUrl`), or null where it has no wrapper. */
    internal fun wrapperDistribution(root: Path): java.net.URI? {
        val file = root.resolve("gradle").resolve("wrapper").resolve("gradle-wrapper.properties").toFile()
        if (!file.isFile) return null
        val url = runCatching { java.util.Properties().apply { file.reader().use(::load) }.getProperty("distributionUrl") }.getOrNull() ?: return null
        return runCatching { java.net.URI(url) }.getOrNull()
    }

    /**
     * The Gradle installation `gradle` runs in a terminal at [root] where neither it nor a directory above it has a
     * wrapper ([wrapperAbove]): the first `gradle` on [environment]'s `PATH`, links followed, the directory above its
     * `bin`. Null where there is a wrapper, or where no `gradle` is on the `PATH`, where the Tooling API runs its own
     * Gradle's version.
     */
    internal fun terminalGradle(root: Path, environment: Map<String, String>): File? {
        if (wrapperAbove(root) != null) return null
        val names = if (System.getProperty("os.name").startsWith("Windows")) listOf("gradle.bat", "gradle.cmd") else listOf("gradle")
        val path = environment.entries.firstOrNull { it.key.equals("PATH", ignoreCase = true) }?.value ?: return null
        for (directory in path.split(File.pathSeparator)) for (name in names) {
            val found = File(directory.trim('"'), name)
            if (!found.isFile) continue
            val home = runCatching { found.toPath().toRealPath().parent.parent.toFile() }.getOrNull() ?: continue
            // An installation: its launcher in bin, its jars in lib (a script named gradle elsewhere is not one).
            if (File(home, "lib").isDirectory) return home
        }
        return null
    }

    /**
     * A Gradle run that failed: its cause, the last of what Gradle printed, which says why, and the scripts' classpaths
     * Gradle gave all the same ([scripts]), empty where it gave none.
     */
    class GradleFailure(cause: Throwable, output: ByteArrayOutputStream, scripts: List<GradleModel.Script> = emptyList()) :
        GradleRunFailure(why(cause) + "\n" + output.toString().takeLast(4_000), cause, scripts)

    /**
     * What [failure] says, and below it each reason at its root, once: Gradle wraps the reason in the steps it failed in
     * ("Multiple build operations failed", "A problem occurred configuring root project"), which alone say nothing of it.
     */
    private fun why(failure: Throwable): String {
        val first = failure.cause?.message ?: failure.message ?: "Gradle failed"
        val reasons = LinkedHashSet<String>()
        fun walk(failure: org.gradle.tooling.Failure) {
            if (failure.causes.isEmpty()) failure.message?.let(reasons::add) else failure.causes.forEach(::walk)
        }
        // Gradle before 8.12 gives none here: its causes are then the exception's own.
        (failure as? org.gradle.tooling.GradleConnectionException)?.failures?.forEach(::walk)
        if (reasons.isEmpty()) generateSequence(failure) { it.cause }.last().message?.let(reasons::add)
        // Its own first line is the reason where one reason is all there is: what shows in a line says why.
        return if (reasons.size == 1) reasons.first() else (listOf(first.lineSequence().first()) + reasons.filter { it != first }).joinToString("\n")
    }

    /** Has Gradle give the Kotlin DSL's scripts model leniently, without running the scripts' bodies again, as IntelliJ asks for it. */
    private const val CLASSPATH_MODE = "-Dorg.gradle.kotlin.dsl.provider.mode=classpath"

    private fun scriptsOf(scripts: KotlinDslScriptsModel): List<GradleModel.Script> = scripts.scriptModels.map { (file, script) ->
        GradleModel.Script(file.path, script.classPath.map(File::getPath), script.implicitImports)
    }

    /** The model of the IDE's own model ([IdeModelText]), the builds the build includes and its scripts' model (where Gradle gave it). */
    private fun model(root: Path, ide: IdeModelText.Read, included: List<String>, scripts: List<GradleModel.Script>?): GradleModel {
        val scriptModels = scripts.orEmpty()
        val rootFile = root.toFile()
        val buildFiles = (
            listOf("settings.gradle.kts", "settings.gradle", "gradle.properties", "gradle/wrapper/gradle-wrapper.properties").map { rootFile.resolve(it).path } +
                (rootFile.resolve("gradle").listFiles { file -> file.name.endsWith(".versions.toml") }?.map(File::getPath) ?: emptyList()) +
                ide.scripts + scriptModels.map { it.file }
            ).distinct().sorted()
        val buildCode = (included + listOfNotNull(root.resolve("buildSrc").takeIf { it.isDirectory() }?.toString())).distinct().sorted()
        return GradleModel(root.toString(), BuildFiles.fingerprint(buildFiles, buildCode), buildFiles, buildCode, ide.sourceSets, scriptModels, ide.failures, ide.made, ide.included)
    }

    /**
     * The init script that gives [IdeModel], written beside where the model is kept (the build's `build/ditto`), as
     * Gradle runs an init script from a file.
     */
    private fun initScript(root: Path): File {
        val file = root.resolve("build").resolve("ditto").resolve(INIT_SCRIPT).toFile()
        val text = checkNotNull(GradleSync::class.java.getResourceAsStream(INIT_SCRIPT)) { "the IDE's Gradle model script is missing" }.use { it.readBytes() }
        if (!file.isFile || !file.readBytes().contentEquals(text)) {
            file.parentFile.mkdirs()
            file.writeBytes(text)
        }
        return file
    }

    private const val INIT_SCRIPT = "ditto-ide-model.gradle"
}

/** The IDE's own model of a build, as its init script gives it (by this name): [IdeModelText]'s lines. */
interface IdeModel {
    val text: String
}

/**
 * Asks each project of the build for its [IdeModel], as Gradle lets a model's builder resolve only its own project's
 * configurations, at once where Gradle can (in parallel, Gradle 6.8 on), and names the builds it includes. Runs in
 * Gradle's daemon.
 */
internal class IdeModelAction : org.gradle.tooling.BuildAction<IdeModelAction.Result> {
    /**
     * Each project's model's text, the directories of the builds the build includes, and each Kotlin DSL script's
     * classpath and imports, null where Gradle gave no scripts' model.
     */
    class Result(val lines: List<String>, val included: List<String>, val scripts: List<Script>?) : java.io.Serializable

    /** A Kotlin DSL script's path, the classpath it compiles against, and its implicit imports. */
    class Script(val file: String, val classpath: List<String>, val imports: List<String>) : java.io.Serializable

    /** One project's model's text. */
    private class Of(val project: org.gradle.tooling.model.gradle.BasicGradleProject) : org.gradle.tooling.BuildAction<String?> {
        override fun execute(controller: org.gradle.tooling.BuildController): String? = controller.findModel(project, IdeModel::class.java)?.text
    }

    override fun execute(controller: org.gradle.tooling.BuildController): Result {
        val build = controller.buildModel
        val actions = build.projects.map(::Of)
        val parallel = runCatching { controller.getCanQueryProjectModelInParallel(IdeModel::class.java) }.getOrDefault(false)
        val texts = if (parallel) controller.run(actions) else actions.map { it.execute(controller) }
        val scripts = runCatching { controller.findModel(KotlinDslScriptsModel::class.java) }.getOrNull()?.scriptModels?.map { (file, script) ->
            Script(file.path, script.classPath.map(File::getPath), script.implicitImports.toList())
        }
        return Result(texts.filterNotNull(), build.includedBuilds.map { it.rootProject.projectDirectory.path }, scripts)
    }
}
