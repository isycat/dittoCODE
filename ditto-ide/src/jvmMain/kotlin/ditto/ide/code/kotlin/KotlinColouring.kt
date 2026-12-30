package ditto.ide.code.kotlin

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.future.await
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtPsiUtil
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import toolkit.files.filePath
import toolkit.text.loc

/**
 * Makes the analysis' thread, at normal priority, as every Java thread must be: a safepoint or handshake waits for each
 * thread, and one at the lowest priority, passed over while the machine was busy as it started, held the interface
 * for 2.5 s as a code view opened. Set, not taken from the thread that starts it; and so is its class loader, which the
 * compiler loads its scripts' definitions by: a thread of the native program has none, and every analysis failed.
 */
internal val analysisThreads = java.util.concurrent.ThreadFactory { task ->
    Thread(task, "ditto Kotlin analysis").apply {
        isDaemon = true
        priority = Thread.NORM_PRIORITY
        contextClassLoader = KotlinColouring::class.java.classLoader
    }
}

/**
 * IntelliJ's Kotlin colours for open files ([KotlinFollow]), worked out off the interface's thread: after typing pauses for [KotlinFollow.PAUSE_MILLIS]
 * (IntelliJ's daemon's default delay), the file's text is analysed with its module's other sources on one
 * thread, and the marks go over the text only if it has not changed since; until then the marks given last stay in
 * place, moved with the edits. An edit in one open file analyses the others again, as their references may have
 * changed. Game code is analysed against the engine's runtime classpath, as it compiles. The compiler's environment is
 * made on the first analysis and freed [RELEASE_SECONDS] after the last Kotlin file closes.
 */
object KotlinColouring {
    /**
     * The libraries Kotlin is analysed against: the host's (the editor names the engine's runtime, which game code is
     * compiled against), by default the Kotlin standard library the IDE itself runs with. A project that uses a
     * [KotlinDialect] has its library too ([KotlinDialect.library]), as its build does ([KotlinDialect.usedBy]).
     */
    @Volatile
    var classpath: () -> List<Path> = {
        KotlinStandardLibrary.of(System.getProperty("java.class.path").split(java.io.File.pathSeparator)).map(Path::of)
    }

    /** What code no build says the target of is compiled for, whose libraries [classpath] then are: the JVM, but in a page, which has no Java. */
    @Volatile
    var platform: ditto.ide.gradle.GradleModel.Platform = ditto.ide.gradle.GradleModel.Platform.JVM

    /**
     * Whether a Gradle source set's code is analysed against [classpath] too, ahead of what its build gives: on in the
     * editor, which compiles game code against the engine's runtime itself. Off, the build's classpath alone, as Gradle
     * compiles it.
     */
    @Volatile
    var hostUnderBuild = false

    /**
     * The compiler arguments, as `kotlinc` takes them, the host compiles [file][Path] with where it compiles it itself, so
     * the file is analysed in the same Kotlin (`-language-version`, `-api-version`): none by default. They come after the
     * arguments its build gives, if any, so they win over the same ones there. Not asked for a Gradle build script, which
     * Gradle compiles. Asked at each analysis, on any thread, so it answers from what it knows already. A host whose
     * answer changes says so ([hostArgumentsChanged]).
     */
    @Volatile
    var hostArguments: (file: Path) -> List<String> = { emptyList() }

    /** Analyses each open file again whose [hostArguments] differ from those its last analysis was made with. On any thread. */
    fun hostArgumentsChanged() {
        executor.execute {
            beyond.clear()
            ownPeerCounts.clear()
        }
        ditto.ide.gradle.GradleBuilds.changed()
    }

    private fun hostArgumentsOf(file: Path): List<String> = if (ditto.ide.gradle.GradleBuilds.scriptOf(file) != null) emptyList() else hostArguments(file)

    /** What a file is analysed against: its libraries, and for a Gradle build script, the Kotlin DSL's imports. */
    private data class Environment(
        val classpath: List<java.io.File>, val gradleScripts: List<String>? = null, val multiplatform: Boolean = false, val javaSources: List<java.io.File> = emptyList(),
        val compilerPlugins: KotlinAnalysis.Plugins = KotlinAnalysis.Plugins.NONE,
        /** What the analysed code compiles against, where [classpath] also holds its modules' own libraries. */
        val moduleClasspath: List<java.io.File>? = null,
        /** What the code is compiled for: the JVM, else a Kotlin/Native target or wasm, whose [classpath] is klibs. */
        val platform: ditto.ide.gradle.GradleModel.Platform = ditto.ide.gradle.GradleModel.Platform.JVM,
        /** The opt-in requirements the code is compiled with. */
        val optIns: List<String> = emptyList(),
        /** The compiler arguments the code is compiled with: its build's ([ditto.ide.gradle.GradleModel.SourceSet.arguments]), then the host's ([hostArguments]). */
        val arguments: List<String> = emptyList(),
        /** How many times its build made the files of [classpath] its tasks make (GradleBuilds.madeFor): read again after each. */
        val made: Long = 0,
        /** Whether a Kotlin script is analysed: its definitions are read from [classpath] ([ScriptTemplates]). */
        val scripts: Boolean = false,
    )

    /**
     * The Gradle source set [file] is analysed with: the set whose code it is, else for a Kotlin script (not a build
     * script) the set of its project whose classpath carries script definitions ([GradleModel.scriptSetOf]).
     */
    internal fun sourceSetOf(file: Path): ditto.ide.gradle.GradleModel.SourceSet? = ditto.ide.gradle.GradleBuilds.sourceSetOf(file)
        ?: if (!ScriptTemplates.isScript(file.fileName.toString())) null
        else ditto.ide.gradle.GradleBuilds.scriptSetOf(file) { set -> ScriptTemplates.namesIn(set.classpath.map { java.io.File(it) }).isNotEmpty() }

    /**
     * What [file] is analysed against with [sources], the module's others: a Gradle build script, the classpath Gradle
     * compiles it with; a Gradle source set's code, its classpath ([GradleBuilds]); else [classpath]; with a
     * [KotlinDialect]'s library where its files are among them, or its project uses it. [set]: as [moduleSources]'.
     */
    private fun libraries(file: Path, sources: List<KotlinAnalysis.Source>, set: ditto.ide.gradle.GradleModel.SourceSet? = sourceSetOf(file)): Environment {
        ditto.ide.gradle.GradleBuilds.scriptOf(file)?.let { script ->
            return Environment(script.classpath.map { java.io.File(it) }, script.imports, made = ditto.ide.gradle.GradleBuilds.madeFor(file)?.second ?: 0)
        }
        val model = set?.let { ditto.ide.gradle.GradleBuilds.modelOf(file) }
        val platform = set?.platform ?: platform
        // The editor's own classes are JVM classes: klib code is not read against them.
        val host = if (set == null || hostUnderBuild && platform.jvm) classpath().map { it.toAbsolutePath().normalize().toFile() } else emptyList()
        // Files another build makes (an included build's classes) are read from its sources (gradleModules), not as built.
        val elsewhere = set?.let { producedElsewhere(it, model).keys }.orEmpty()
        val built = host + set?.classpath.orEmpty().filter { it !in elsewhere }.map { java.io.File(it) }
        // A dialect's library where the project uses it, or has its files; a carried library's source is read against its library.
        val dialects = if (!platform.jvm) emptyList() else KotlinDialects.all.filter { dialect ->
            KotlinDialects.of(file.fileName.toString()) === dialect || sources.any { KotlinDialects.of(it.name) === dialect } ||
                LibrarySources.isLibrarySource(file) || dialect.usedBy(file)
        }
        val own = (built + dialects.flatMap { dialect -> dialect.library.map { it.absoluteFile.normalize() } }).distinct()
        // The projects it uses are read with their libraries too, which its own code does not see (KotlinAnalysis.Module.classpath).
        val modules = sources.mapNotNull { it.module?.classpath }.flatten().map { it.absoluteFile.normalize() }.distinct()
        // So are those that use its set, where its uses are looked for: one environment for its analysis and for that.
        val dependents = set?.let { dependentsOf(it, model) }.orEmpty()
        val used = dependents.flatMap { of -> of.classpath - producedElsewhere(of, model).keys }.map { java.io.File(it).absoluteFile.normalize() }
        val all = (own + modules + used).distinct()
        val plugins = set?.let(CompilerPlugins::of) ?: KotlinAnalysis.Plugins.NONE
        return Environment(all, moduleClasspath = own.takeIf { all.size > it.size }, multiplatform = set != null && multiplatform(set, model), javaSources = set?.let { javaSources(it, model) }.orEmpty(), compilerPlugins = plugins, platform = platform, optIns = set?.optIns.orEmpty(), arguments = set?.arguments.orEmpty() + hostArgumentsOf(file), made = ditto.ide.gradle.GradleBuilds.madeFor(file)?.second ?: 0, scripts = platform.jvm && ScriptTemplates.isScript(file.fileName.toString()))
    }

    /**
     * Makes ready, on the analysis' thread, what [file] is analysed with: the compiler's environment and its libraries'
     * sessions, which take two seconds of a cold start (docs/ide-performance.md), made as the window opens rather than
     * after it has drawn the file. Where no editor comes to follow a file, released as [forget] releases what it used:
     * a follow starting after it cancels that, as its first task on the analysis' thread comes after this one's. On any
     * thread.
     */
    fun prepare(file: Path, sourceDirectory: Path?) {
        val alone = documents.isEmpty()
        // Its kept marks, looked up beside the compiler's making, so its editor has them for its first frame.
        val prepared = file.toAbsolutePath().normalize()
        early = prepared to java.util.concurrent.CompletableFuture.supplyAsync({
            runCatching { fileText(prepared)?.let { text -> text to storedNow(prepared, text) } }.getOrNull()
        }, kotlinx.coroutines.Dispatchers.IO.asExecutor())
        executor.execute {
            val target = file.toAbsolutePath().normalize()
            // Over the module's sources, as its colouring will be: with a dialect's library where its files are among them.
            runCatching { analysisFor(target, moduleSources(target, sourceDirectory, emptyMap()).first) }
            if (alone) {
                release?.cancel(false)
                release = executor.schedule(::releaseAll, RELEASE_SECONDS, TimeUnit.SECONDS)
            }
        }
    }

    /**
     * As the project at [root] opens with no Kotlin file yet: makes ready what its file analysed last ([StoredMarks.last])
     * is analysed with, its module's declarations too, and analyses it, as IntelliJ reads a project as it opens. The
     * compiler's code is warm then, and a file of that module waits for its own code only. It gives way to a file opened
     * meanwhile: at once where that is of another module, else once the module is ready, which that file needs as well.
     */
    suspend fun ready(root: Path, sourceDirectory: Path?) = withContext(dispatcher) {
        if (documents.isNotEmpty() || colouringWaits.get() > 0) return@withContext
        val target = StoredMarks.last(root)?.toAbsolutePath()?.normalize() ?: return@withContext
        val text = fileText(target) ?: return@withContext
        // Its build unread, it is not known what it is analysed with.
        if (awaitsModel(target)) return@withContext
        release?.cancel(false)
        try {
            val sources = moduleSources(target, sourceDirectory, emptyMap()).first
            val analysis = analysisFor(target, sources)
            val source = KotlinAnalysis.Source(target.fileName.toString(), text)
            val set = sourceSetOf(target)
            analysis.declare(listOf(source) + sources) { !isActive || waiting?.let { colouringWaits.get() > 0 && sourceSetOf(it) !== set } == true }
            analysis.analyse(source, sources, checkDialects = false) { !isActive || colouringWaits.get() > 0 }
        } catch (stopped: java.util.concurrent.CancellationException) {
            if (!isActive) throw stopped
        } finally {
            if (documents.isEmpty()) release = executor.schedule(::releaseAll, READY_SECONDS, TimeUnit.SECONDS)
        }
    }

    /** Called whenever compiler environments are released, so [ditto.ide.library.AnalysisServer] can reclaim the freed heap once quiet. */
    @Volatile
    internal var onReleased: () -> Unit = {}

    /** Frees all that is held, for a program that asks no more here. */
    internal fun release() {
        executor.execute(::releaseAll)
    }

    /** Total incremental in-block hits across live analyses, for tests verifying caches stay warm. */
    internal suspend fun incrementalHits(): Int = withContext(dispatcher) {
        analyses.values.sumOf { it.incrementalHits }
    }

    /** Frees the compiler's environments and what was kept of their analyses. On the analysis thread. */
    private fun releaseAll() {
        val had = analyses.isNotEmpty() || kept.isNotEmpty() || latest.isNotEmpty() || beyond.isNotEmpty() || ownPeerCounts.isNotEmpty()
        kept.clear()
        KotlinOccurrences.forget()
        analyses.values.forEach(KotlinAnalysis::close)
        analyses.clear()
        latest.clear()
        beyond.clear()
        ownPeerCounts.clear()
        read.clear()
        if (had) onReleased()
    }

    /** The analysis over what [file] is analysed against, made the first time one is needed. */
    private fun analysisFor(file: Path, sources: List<KotlinAnalysis.Source>): KotlinAnalysis =
        analysisFor(libraries(file, sources)).also { latest[file] = it }

    /** The analysis over [environment], made the first time one is needed. */
    private fun analysisFor(environment: Environment): KotlinAnalysis = environment.let { environment ->
        analyses.getOrPut(environment) { freeOthers(); newAnalysis(environment) }.also { used ->
            // The modules the others keep are freed: those of one source set's projects can be hundreds of megabytes.
            for (analysis in analyses.values) if (analysis !== used) analysis.releaseModules()
        }
    }

    /**
     * Frees the environments no open file's analysis is of, but [used]'s, where memory is short: another takes hundreds of
     * megabytes beside them, as does the code that can use a file. A file analysed against one of them has it made again.
     */
    private fun freeOthers(used: KotlinAnalysis? = null) {
        if (!shortOfMemory()) return
        val freed = analyses.values.filter { one -> one !== used && kept.values.none { it.analysis === one } }
        free(freed)
    }

    /**
     * Whether heap occupancy has passed [SHORT_OF_MEMORY]: reads the long-lived memory pool where the runtime exposes
     * one (HotSpot), else falls back to [Runtime] (GraalVM native image, where no pool supports usage thresholds).
     */
    internal fun shortOfMemory(): Boolean {
        val usage = memory?.usage
        if (usage != null && usage.max > 0) return usage.used >= usage.max * SHORT_OF_MEMORY
        val runtime = Runtime.getRuntime()
        val max = runtime.maxMemory()
        if (max <= 0 || max == Long.MAX_VALUE) return false
        val used = runtime.totalMemory() - runtime.freeMemory()
        return used >= max * SHORT_OF_MEMORY
    }

    /**
     * Frees the environments every file has left for another, as its build's model came or changed: none is analysed
     * against them again, and each holds its libraries, up to 160 MB. Those of files closed since are kept.
     */
    private fun freeLeft() = free(analyses.values.filter { one -> latest.values.none { it === one } && kept.values.none { it.analysis === one } })

    private fun free(freed: List<KotlinAnalysis>) {
        if (freed.isEmpty()) return
        val all = freed.toSet()
        analyses.values.removeAll(all)
        latest.values.removeAll(all)
        KotlinOccurrences.forget()
        freed.forEach(KotlinAnalysis::close)
        onReleased()
    }

    // What each file was last analysed against ([freeLeft]). On the analysis thread.
    private val latest = HashMap<Path, KotlinAnalysis>()

    /** How many compiler environments are held now, for tests. */
    internal fun environments(): Int = executor.submit<Int> { analyses.size }.get()

    /** The part of the heap that holds what lives long: the rest is mostly garbage, whatever is kept. */
    private val memory = java.lang.management.ManagementFactory.getMemoryPoolMXBeans().firstOrNull { it.type == java.lang.management.MemoryType.HEAP && it.isUsageThresholdSupported }

    /** How much of the most the heap may hold is short of memory. */
    private const val SHORT_OF_MEMORY = 0.6

    private fun newAnalysis(environment: Environment): KotlinAnalysis {
        // A multiplatform source set's code is compiled as part of a multiplatform project: `expect` and `actual` are its.
        val features = if (environment.multiplatform) setOf(org.jetbrains.kotlin.config.LanguageFeature.MultiPlatformProjects) else emptySet()
        return KotlinAnalysis(environment.classpath, features, environment.gradleScripts, environment.javaSources, environment.compilerPlugins, environment.moduleClasspath, environment.platform, environment.optIns, environment.scripts, environment.arguments)
    }

    /** How long the environment is kept once no Kotlin file is open, in seconds. */
    const val RELEASE_SECONDS = 60L

    /** How long what was made ready for a project as it opened ([ready]) is kept while no Kotlin file opens, in seconds. */
    private const val READY_SECONDS = 600L

    private val executor = Executors.newSingleThreadScheduledExecutor(analysisThreads)
    private val dispatcher = executor.asCoroutineDispatcher()

    // Made on the analysis thread the first time it is needed, and freed there once no file follows it for a while.
    // One for each classpath files are analysed against (with a dialect's library and without, each Gradle source set's
    // and build scripts'), the [MOST_ENVIRONMENTS] last used: the one used longest ago is freed with what was kept of it.
    private val analyses = object : LinkedHashMap<Environment, KotlinAnalysis>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Environment, KotlinAnalysis>): Boolean {
            if (size <= MOST_ENVIRONMENTS) return false
            val freed = eldest.value
            kept.values.removeIf { it.analysis === freed }
            latest.values.removeIf { it === freed }
            KotlinOccurrences.forget()
            freed.close()
            onReleased()
            return true
        }
    }

    /** How many compiler environments are kept at once, where memory is not short ([freeOthers]): each holds its libraries' sessions, up to 160 MB. */
    private const val MOST_ENVIRONMENTS = 4

    /**
     * Where [symbol], a declaration of a library [current] was analysed against, is in its source: a carried library's,
     * or a jar's as IntelliJ attaches it ([JarSources]), fetched from the build's repositories only where [fetch].
     */
    private fun libraryDeclaration(current: Kept, symbol: org.jetbrains.kotlin.fir.symbols.FirBasedSymbol<*>, fetch: Boolean): Pair<Path, org.jetbrains.kotlin.psi.KtDeclaration>? =
        current.analysis.librarySources.declaration(symbol, fetch)
    private var release: ScheduledFuture<*>? = null

    // The module's files read from disk, by path, with when they were read, so unchanged files are not read again.
    // Read off the analysis thread too, as what is kept of a file is looked up ([prepare]).
    private val read = java.util.concurrent.ConcurrentHashMap<Path, Pair<Long, String>>()

    // The file made ready last ([prepare]) and what is kept of it ([StoredMarks]) for the text it held, taken by the
    // first editor to follow it.
    @Volatile
    private var early: Pair<Path, java.util.concurrent.CompletableFuture<Pair<String, KotlinStored?>?>>? = null

    /** Each followed document's last analysis: the text it read, the analysis, and the path of each other source's tree. */
    private class Kept(val text: String, val resolved: KotlinAnalysis.Resolved, val paths: Map<org.jetbrains.kotlin.psi.KtFile, Path>, val analysis: KotlinAnalysis)

    // Touched on the analysis thread only.
    private val kept = HashMap<Long, Kept>()

    /** A compiler's error or warning: from [start] to [end] of the text analysed, painted with [key] where coloured by keys. */
    class Problem(val start: Int, val end: Int, val error: Boolean, val message: String, val key: ditto.ide.code.HighlightKey? = null, val name: String = "")

    /** A parameter's name to draw before the argument at [offset] of the text analysed. */
    class ParameterHint(val offset: Int, val text: String)

    /** What an analysis gives an editor: its marks by line, and its problems. */
    private class Colouring(
        val lines: List<IntArray?>, val problems: List<Problem>, val hints: List<KotlinParameterHints.Hint> = emptyList(),
        /** What was read of the file's build as it was analysed ([ditto.ide.gradle.GradleBuilds.readOf]). */
        val read: Pair<ditto.ide.gradle.GradleModel?, String?>? = null,
        /** The arguments the host gave for it ([hostArguments]). */
        val hostArguments: List<String> = emptyList(),
        /** Which change of the sources given from memory it was analysed with ([givenTo]). */
        val given: Long = 0,
        /** How many compiler plugins were left out as it was analysed ([CompilerPlugins.leftOutCount]). */
        val pluginsLeftOut: Int = 0,
    )

    /**
     * Whether document [document]'s last analysis of [file] was made with what is read of its build now: its model, or
     * its failure. False before any is made. For checks that look at a file once its build is read, as the smoke test does.
     */
    fun givenWithBuildAsRead(file: Path): Boolean {
        val target = file.toAbsolutePath().normalize()
        val now = ditto.ide.gradle.GradleBuilds.readOf(target)
        return documents.values.any { it.file == target && it.read == java.util.Optional.ofNullable(now) }
    }

    /**
     * What [givenWithBuildAsRead] compared, as words: for a check that failed to say why. Whether each document of [file]
     * was analysed at all, and with a model, a failure or neither; and what the build is read as now.
     */
    fun buildReadState(file: Path): String {
        val target = file.toAbsolutePath().normalize()
        fun word(read: Pair<ditto.ide.gradle.GradleModel?, String?>?): String = when {
            read == null -> "none"
            read.first != null -> "model" + (read.second?.let { " and failure" } ?: "")
            else -> "failure ${read.second}"
        }
        val followed = documents.values.filter { it.file == target }
        val analysed = if (followed.isEmpty()) "no document followed" else followed.joinToString { f -> f.read?.let { "analysed with ${word(it.orElse(null))}" } ?: "never analysed" }
        return "$analysed; the build is read as ${word(ditto.ide.gradle.GradleBuilds.readOf(target))}"
    }

    /** Where a declaration is: its file and its offset there. */
    class Location(val file: Path, val offset: Int)

    /** How many colourings wait for the analysis' thread: usages being counted stop for them. */
    private val colouringWaits = java.util.concurrent.atomic.AtomicInteger()

    /**
     * How many other questions of someone at the keyboard wait for it (completion, a name's documentation): usages being
     * counted stop for them too, and go on after.
     */
    private val questions = java.util.concurrent.atomic.AtomicInteger()

    /** [answer] on the analysis' thread, before the usages being counted there. */
    private suspend fun <T> ahead(answer: suspend kotlinx.coroutines.CoroutineScope.() -> T): T {
        waitsIn(questions)
        return withContext(dispatcher) { answer() }
    }

    /**
     * Counts what is given to the analysis' thread next as waiting in [waits] until its turn there, when [turn] is run. The
     * thread's own queue says when that is: a caller cancelled with its window is never resumed, and could not.
     */
    private fun waitsIn(waits: java.util.concurrent.atomic.AtomicInteger, turn: () -> Unit = {}) {
        waits.incrementAndGet()
        executor.execute { waits.decrementAndGet(); turn() }
    }

    /** How many colourings wait or are at work: Gradle's run for a build waits for them ([ditto.ide.gradle.GradleBuilds.analysing]). */
    private val colourings = java.util.concurrent.atomic.AtomicInteger()

    init {
        ditto.ide.gradle.GradleBuilds.analysing = { colourings.get() > 0 }
        ditto.ide.HeapRest.start()
        ditto.ide.GivenSources.listen { ditto.ide.gradle.GradleBuilds.changed() }
    }

    /** The file whose colouring waited last. */
    @Volatile
    private var waiting: Path? = null

    /** How long the last analysis took, in milliseconds, for measures. */
    @Volatile
    var lastMillis = 0L
        private set

    /** Each document followed ([KotlinAnalyses]): its file, and what was read of its build and the host's arguments as its last analysis was made. */
    private class Followed(
        val file: Path, @Volatile var read: java.util.Optional<Pair<ditto.ide.gradle.GradleModel?, String?>>? = null,
        @Volatile var hostArguments: List<String> = emptyList(),
        @Volatile var given: Long = 0,
        /** How many compiler plugins were left out ([CompilerPlugins.leftOutCount]). */
        @Volatile var pluginsLeftOut: Int = 0,
    )

    // The documents followed, by their id; the environments are freed [RELEASE_SECONDS] after the last is forgotten.
    private val documents = java.util.concurrent.ConcurrentHashMap<Long, Followed>()

    /**
     * Document [document], the file [file] as [text], analysed among the Kotlin sources under [sourceDirectory] ([open]
     * standing for what the module's open files hold) on the analysis' thread: its colours, problems and hints, and kept
     * as its last analysis. Cancelled, it stops where the analysis next looks.
     */
    suspend fun colour(document: Long, file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>): KotlinAnalysed {
        val target = file.toAbsolutePath().normalize()
        if (documents.putIfAbsent(document, Followed(target)) == null) executor.execute { release?.cancel(false) }
        // Usages being counted give way to it ([usageCounts]).
        waiting = target
        colourings.incrementAndGet()
        // Queued behind it at its turn, this is run once it is done, or was cancelled before it began.
        waitsIn(colouringWaits) { executor.execute { colourings.decrementAndGet() } }
        val colouring = withContext(dispatcher) { colour(document, file, text, sourceDirectory, open, stop = { !isActive }) }
        documents[document]?.let {
            it.hostArguments = colouring.hostArguments
            it.given = colouring.given
            it.pluginsLeftOut = colouring.pluginsLeftOut
            it.read = java.util.Optional.ofNullable(colouring.read)
        }
        return KotlinAnalysed(
            KotlinLines(colouring.lines),
            colouring.problems.map { KotlinProblem(it.start, it.end, it.error, it.message, it.key) },
            colouring.hints.map { KotlinHint(it.offset, it.text) },
        )
    }

    /**
     * What is kept ([StoredMarks]) of [file] as [text], where it is: what [prepare] looked up as the program opened with
     * the file, else read now, off the analysis' thread.
     */
    suspend fun stored(file: Path, text: String): KotlinStored? {
        val target = file.toAbsolutePath().normalize()
        val prepared = early?.takeIf { (path, _) -> path == target }?.second
        if (prepared != null) early = null
        prepared?.await()?.let { (held, stored) -> if (held == text) return stored }
        return withContext(kotlinx.coroutines.Dispatchers.IO) { storedNow(target, text) }
    }

    /** Whether what is read of document [document]'s build now, the host's arguments for it or the sources a program gives it differ from what its last analysis was made with. */
    suspend fun buildChanged(document: Long): Boolean {
        val followed = documents[document] ?: return true
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            followed.read != java.util.Optional.ofNullable(ditto.ide.gradle.GradleBuilds.readOf(followed.file)) || followed.hostArguments != hostArgumentsOf(followed.file) || followed.given != givenTo(followed.file) ||
                followed.pluginsLeftOut != CompilerPlugins.leftOutCount
        }
    }

    /**
     * The number of the last change of the sources a program gives from memory ([ditto.ide.GivenSources]), for a file that
     * can be analysed with them: one of a dialect of declarations ([KotlinDialect.loneModule]); 0 for any other.
     */
    private fun givenTo(file: Path): Long = if (KotlinDialects.isDeclarations(file.fileName.toString())) ditto.ide.GivenSources.changes else 0

    /** Returns once any build was read anew after [revision]: the revision read then. */
    suspend fun buildRead(revision: Long): Long = ditto.ide.gradle.GradleBuilds.revisions.first { it > revision }

    /** Document [document] is no longer followed: its last analysis is freed, and the environments once none is. */
    fun forget(document: Long) {
        documents.remove(document)
        executor.execute {
            kept.remove(document)
            if (documents.isEmpty()) {
                release?.cancel(false)
                release = executor.schedule(::releaseAll, RELEASE_SECONDS, TimeUnit.SECONDS)
            }
        }
    }

    /**
     * Where the name at [offset] of document [document]'s text, [text], was declared, analysing the text again where it changed
     * since: in the module's sources, or a carried library's ([LibrarySources]); where a [KotlinDialect] says the name
     * goes beyond Kotlin (a binding to code in another language), where it says. Null where it refers to nothing found.
     */
    suspend fun definition(document: Long, file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): Location? =
        ahead {
            val current = kept[document]?.takeIf { it.text == text } ?: run {
                colour(document, file, text, sourceDirectory, open)
                kept[document]
            } ?: return@ahead null
            atName(text, offset) { definitionIn(current, file, it, fetch = true) }
        }

    /** What [find] finds at [offset], or where that is nothing and a name ends there, on that name: the caret just after a name is on it. */
    private inline fun <T : Any> atName(text: String, offset: Int, find: (Int) -> T?): T? = find(offset) ?: endedName(text, offset)?.let { find(it) }

    /** Within the name that ends at [offset], where one does. */
    private fun endedName(text: String, offset: Int): Int? = (offset - 1).takeIf {
        it in text.indices && Character.isJavaIdentifierPart(text[it]) && (offset == text.length || !Character.isJavaIdentifierPart(text[offset]))
    }

    /**
     * Whether the name at [offset] of document [document]'s text, [text], has a definition to go to, from the last analysis of that
     * text alone (none is made for it): false where that analysis was of other text. For the link Ctrl shows.
     */
    suspend fun hasDefinition(document: Long, file: Path, text: String, offset: Int): Boolean = ahead {
        val current = kept[document]?.takeIf { it.text == text } ?: return@ahead false
        runCatching { atName(text, offset) { definitionIn(current, file, it, fetch = false) } }.getOrNull() != null
    }

    private fun definitionIn(current: Kept, file: Path, offset: Int, fetch: Boolean): Location? {
        val declaration = KotlinColours.declarationAt(current.resolved, offset)
        val pathOf = { tree: org.jetbrains.kotlin.psi.KtFile -> if (tree === current.resolved.file) file else current.paths[tree] }
        for (dialect in KotlinDialects.all) {
            dialect.definition(current.resolved.file, file, offset, declaration, pathOf)?.let { (path, at) -> return Location(path, at) }
        }
        if (declaration == null) {
            // A library's declaration: in its source; a version catalog's accessor, in its catalog.
            val symbol = KotlinColours.symbolAt(current.resolved, offset) ?: return null
            KotlinColours.nameAt(current.resolved, offset)?.let { name -> CatalogAccessors.definition(file, name, symbol) }?.let { return it }
            val (path, found) = libraryDeclaration(current, symbol, fetch) ?: return null
            return Location(path, ((found as? org.jetbrains.kotlin.psi.KtNamedDeclaration)?.nameIdentifier ?: found).textRange.startOffset)
        }
        val tree = declaration.containingFile
        val path = if (tree === current.resolved.file) file.toAbsolutePath().normalize() else current.paths[tree] ?: return null
        return Location(path, declaration.textRange.startOffset)
    }

    /**
     * What is from [start] to [end] of document [document]'s text, [text] ([KotlinInspection]). Resting on it, only a name,
     * and from the last analysis of that text alone; [asked] for, an expression too, the text analysed first where the last
     * analysis was of other text.
     */
    suspend fun inspect(document: Long, file: Path, text: String, start: Int, end: Int, asked: Boolean, sourceDirectory: Path?, open: Map<Path, String>): ditto.ide.Inspection? =
        ahead {
            val current = kept[document]?.takeIf { it.text == text } ?: if (asked) {
                colour(document, file, text, sourceDirectory, open)
                kept[document]
            } else null
            if (current == null) return@ahead null
            val classpath = sourceSetOf(file.toAbsolutePath().normalize())?.classpath as? ditto.ide.gradle.LaterClasspath
            val inspection = KotlinInspection(current.resolved, { symbol ->
                libraryDeclaration(current, symbol, fetch = false)?.let { (path, found) -> path.fileName.toString() to found }
            }) { classpath?.otherVersion(it) }
            if (asked) inspection.of(start, end) else inspection.ofName(start)
        }

    /**
     * The completion offers for the word typed before [offset] of [text] ([prefix], from [wordStart]): the text is
     * analysed with [KotlinCompletions.PLACEHOLDER] in the word's place, as IntelliJ completes.
     */
    suspend fun complete(file: Path, text: String, wordStart: Int, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): List<KotlinOffer> =
        ahead {
            val placed = text.substring(0, wordStart) + KotlinCompletions.PLACEHOLDER + text.substring(offset)
            val target = file.toAbsolutePath().normalize()
            val sources = moduleSources(target, sourceDirectory, open).first
            // Resolved only: what is offered comes from the resolution, and no diagnostic of the placeholder's text shows.
            val analysis = analysisFor(target, sources)
            fun resolve(text: String, at: Int) = analysis.analyse(KotlinAnalysis.Source(target.fileName.toString(), text), sources, checks = false, passing = true, at = at, incremental = true)
            val resolved = resolve(placed, wordStart) ?: return@ahead emptyList()
            val prefix = text.substring(wordStart, offset)
            val missing = KotlinCompletions.missing(resolved, wordStart)
            if (missing.isEmpty()) return@ahead KotlinCompletions.at(resolved, wordStart, prefix)
            // A name before the dot is not imported: what it has is found in the text with its import.
            KotlinCompletions.merged(prefix, missing.mapNotNull { name ->
                val imports = KotlinIntentions.importEdits(resolved.file, listOf(name))
                val at = wordStart + imports.sumOf { it.text.length }
                resolve(imports.asReversed().fold(placed) { with, edit -> with.replaceRange(edit.start, edit.end, edit.text) }, at)
                    ?.let { KotlinCompletions.at(it, at, prefix, name, resolved.file) }
            })
        }

    /**
     * The uses in document [document]'s text, [text], of what the name at [offset] stands for, from the last analysis: null where
     * that analysis was not of this text, or the caret is on no such name.
     */
    suspend fun occurrences(document: Long, text: String, offset: Int): List<KotlinOccurrence>? =
        ahead { kept[document]?.takeIf { it.text == text }?.let { KotlinOccurrences.at(it.resolved, offset) } }

    /**
     * The Alt+Enter actions for the caret at [offset] of document [document]'s text, [text], from the last analysis; where that was
     * of other text and [file] is given, the text is analysed first (with the module's sources under [sourceDirectory],
     * [open] standing for the files open in editors). Null where there is no analysis of the text.
     */
    suspend fun intentions(
        document: Long, text: String, offset: Int, file: Path? = null, sourceDirectory: Path? = null, open: Map<Path, String> = emptyMap(),
    ): List<KotlinIntentions.Action>? = ahead {
        val current = kept[document]?.takeIf { it.text == text } ?: if (file != null) {
            colour(document, file, text, sourceDirectory, open)
            kept[document]
        } else null
        current?.let { KotlinIntentions.at(it.resolved, offset) }
    }

    /** [action]'s edits, worked out on the analysis' thread, as its tree is read there. */
    suspend fun change(action: KotlinIntentions.Action): KotlinChange = ahead { action.change() }

    /** What making a component came to: the [written] edits to make, or [why] it cannot be made of that. */
    class Extracted(val written: InterfaceEdits.Written?, val why: String?)

    /**
     * Makes a component named [name] of the call written as the [length] characters from [start] of [file]'s
     * [text] ([InterfaceExtract]), analysed with the module's sources under [sourceDirectory], [open] standing for
     * the files open in editors. The text the edits make is analysed too: where it has an error the text had not,
     * as when the call reads what only its surroundings can, nothing is to be written and the error says why.
     */
    suspend fun extractComponent(file: Path, text: String, start: Int, length: Int, name: String, sourceDirectory: Path?, open: Map<Path, String>): Extracted =
        ahead {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val analysis = analysisFor(target, others)
            val source = target.fileName.toString()
            val before = analysis.analyse(KotlinAnalysis.Source(source, text), others, checkDialects = false) ?: return@ahead Extracted(null, "the code could not be read")
            val written = InterfaceExtract.extract(before, start, length, name) ?: return@ahead Extracted(null, "no call is written there")
            val after = analysis.analyse(KotlinAnalysis.Source(source, KotlinChanges.apply(text, written.change)), others, checkDialects = false)
                ?: return@ahead Extracted(null, "the code it makes could not be read")
            InterfaceExtract.broken(before, after)?.let { Extracted(null, it) } ?: Extracted(written, null)
        }

    /**
     * What can be introduced as a variable from [start] to [end] of [file] holding [text] ([KotlinIntroduceVariable]),
     * or, where they are one, each expression round the caret there, innermost first; analysed with the module's
     * sources as [extractComponent] is. Only ranges and text come back: the analysis stays on its thread.
     */
    suspend fun introduceCandidates(file: Path, text: String, start: Int, end: Int, sourceDirectory: Path?, open: Map<Path, String>): KotlinIntroduceCandidates =
        ahead {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false, checks = false)
                ?: return@ahead KotlinIntroduceCandidates(emptyList(), "the code could not be read")
            val ranges = if (start == end) KotlinExtractFunction.atCaret(resolved, start) else listOf(start until end)
            var why: String? = if (ranges.isEmpty()) KotlinIntroduceVariable.NO_EXPRESSION else null
            val candidates = ranges.mapNotNull { range ->
                val found = KotlinIntroduceVariable.find(resolved, range.first, range.last + 1)
                val chosen = found.target ?: run { why = why ?: found.why; return@mapNotNull null }
                KotlinIntroduceCandidate(chosen.range, shortText(text, chosen.range), chosen.scopes.map { scope ->
                    KotlinIntroduceScope(scope.container, scopeLabel(text, scope.container, target), scope.occurrences, scope.destructuring)
                })
            }
            KotlinIntroduceCandidates(candidates, if (candidates.isEmpty()) why ?: KotlinIntroduceVariable.NO_EXPRESSION else null)
        }

    /**
     * Introduces the expression at [range] of [file] holding [text] as a variable declared in its [scope]th place
     * ([introduceCandidates]), as [options] say; the text it makes is analysed too, for the types it needs written
     * ([KotlinIntroduceVariable.completed]) and for errors: where it has one the text had not, nothing is introduced
     * and the error says why.
     */
    suspend fun introduceVariable(
        file: Path, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, sourceDirectory: Path?, open: Map<Path, String>,
    ): KotlinIntroducedVariable = ahead {
        when (val made = made(file, text, range, scope, options, null, sourceDirectory, open, check = true)) {
            is Made.Not -> KotlinIntroducedVariable(null, made.why)
            is Made.Done -> KotlinIntroducedVariable(made.introduced, null, placeIn(made.text, made.introduced.caret))
        }
    }

    /**
     * How the variable [introduced] (by [introduceVariable], making [made]) is written with its type the other way
     * round from [options]': null where that changes nothing, or where the type must stay written (the value's would not
     * be inferred alone). Worked out off the interface's thread.
     */
    suspend fun introducedTypeWriting(
        file: Path, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, introduced: KotlinIntroduced,
        sourceDirectory: Path?, open: Map<Path, String>,
    ): KotlinTypeWriting? = ahead {
        if (introduced.names.size != 1 || introduced.declared.isEmpty()) return@ahead null
        val name = introduced.names.single()
        val madeText = KotlinChanges.apply(text, introduced.change)
        val flipped = KotlinIntroduceOptions(options.all, options.isVar, !options.explicitType, options.destructure)
        val other = made(file, text, range, scope, flipped, name, sourceDirectory, open, check = false) as? Made.Done ?: return@ahead null
        val without = if (options.explicitType) other else Made.Done(introduced, madeText)
        // Where the type must be written, it is in both.
        if (without.text.startsWith(":", without.introduced.declared.last + 1)) return@ahead null
        fun firstUse(made: KotlinIntroduced) = made.uses.minOfOrNull { it.first } ?: Int.MAX_VALUE
        fun shifts(from: String, fromMade: KotlinIntroduced, to: String, toMade: KotlinIntroduced): Pair<KotlinShift?, KotlinShift?>? {
            val before = difference(from, 0, fromMade.declared.first, to, 0, toMade.declared.first, 0)
            val nameEnd = fromMade.declared.last + 1
            val after = difference(from, nameEnd, from.length, to, toMade.declared.last + 1, to.length, nameEnd)
            // The uses, whose name is typed, stay as they are.
            if (after != null && nameEnd + after.end > firstUse(fromMade)) return null
            return before to after
        }
        val there = shifts(madeText, introduced, other.text, other.introduced) ?: return@ahead null
        val back = shifts(other.text, other.introduced, madeText, introduced) ?: return@ahead null
        if (there.first == null && there.second == null) return@ahead null
        KotlinTypeWriting(options.explicitType, there.first, there.second, KotlinTypeWriting(!options.explicitType, back.first, back.second, null))
    }

    /** The one edit that makes [from]'s [fromStart] to [fromEnd] read as [to]'s [toStart] to [toEnd], at offsets less [base]; null where they read alike. */
    private fun difference(from: String, fromStart: Int, fromEnd: Int, to: String, toStart: Int, toEnd: Int, base: Int): KotlinShift? {
        var head = 0
        val most = minOf(fromEnd - fromStart, toEnd - toStart)
        while (head < most && from[fromStart + head] == to[toStart + head]) head++
        var tail = 0
        while (tail < most - head && from[fromEnd - 1 - tail] == to[toEnd - 1 - tail]) tail++
        if (head == fromEnd - fromStart && head == toEnd - toStart) return null
        val start = fromStart + head
        val end = fromEnd - tail
        return KotlinShift(start - base, end - base, from.substring(start, end), to.substring(toStart + head, toEnd - tail))
    }

    private sealed interface Made {
        class Done(val introduced: KotlinIntroduced, val text: String) : Made
        class Not(val why: String?) : Made
    }

    /** The variable introduced and the text it makes, its types completed; [check]ed for errors the text had not. */
    private fun made(
        file: Path, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, name: String?, sourceDirectory: Path?, open: Map<Path, String>,
        check: Boolean,
    ): Made {
        val target = file.toAbsolutePath().normalize()
        val (others, _) = moduleSources(target, sourceDirectory, open)
        val analysis = analysisFor(target, others)
        val source = target.fileName.toString()
        val before = analysis.analyse(KotlinAnalysis.Source(source, text), others, checkDialects = false) ?: return Made.Not("the code could not be read")
        val found = KotlinIntroduceVariable.find(before, range.first, range.last + 1)
        val chosen = found.target ?: return Made.Not(found.why)
        val place = chosen.scopes.getOrNull(scope) ?: return Made.Not(KotlinIntroduceVariable.NO_CONTAINER)
        val made = KotlinIntroduceVariable.introduce(before, chosen, place, options, name) ?: return Made.Not(KotlinIntroduceVariable.NO_CONTAINER)
        val madeText = KotlinChanges.apply(text, made.change)
        // Written out, the type needs nothing completed.
        if (options.explicitType && !check) return Made.Done(made, madeText)
        val after = analysis.analyse(KotlinAnalysis.Source(source, madeText), others, checkDialects = false) ?: return Made.Not("the code it makes could not be read")
        val completed = KotlinIntroduceVariable.completed(before, chosen, made, after, options)
        val completedText = if (completed === made) madeText else KotlinChanges.apply(text, completed.change)
        if (!check) return Made.Done(completed, completedText)
        // The types completing it adds are checked as they stand.
        val checked = if (completed === made) after else analysis.analyse(KotlinAnalysis.Source(source, completedText), others, checkDialects = false)
            ?: return Made.Not("the code it makes could not be read")
        return InterfaceExtract.broken(before, checked)?.let { Made.Not(it) } ?: Made.Done(completed, completedText)
    }

    /**
     * What can be extracted as a function from [start] to [end] of [file] holding [text] ([KotlinExtractFunction]),
     * or, where they are one, what the caret there offers ([KotlinExtractFunction.atCaret]); analysed as [introduceCandidates] is.
     */
    suspend fun extractCandidates(file: Path, text: String, start: Int, end: Int, sourceDirectory: Path?, open: Map<Path, String>): KotlinExtractCandidates =
        ahead {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false, checks = false)
                ?: return@ahead KotlinExtractCandidates(emptyList(), "the code could not be read")
            val ranges = if (start == end) KotlinExtractFunction.atCaret(resolved, start) else listOf(start until end)
            var why: String? = if (ranges.isEmpty()) KotlinExtractFunction.NO_EXPRESSION else null
            val candidates = ranges.mapNotNull { range ->
                val found = KotlinExtractFunction.find(resolved, range.first, range.last + 1)
                val selection = found.selection ?: run { why = why ?: found.why; return@mapNotNull null }
                KotlinExtractCandidate(selection.range, shortText(text, selection.range), found.targets)
            }.distinctBy { it.range }
            KotlinExtractCandidates(candidates, if (candidates.isEmpty()) why ?: KotlinExtractFunction.NO_EXPRESSION else null)
        }

    /**
     * Extracts the code at [range] of [file] holding [text] as a function put in its [target]th place
     * ([extractCandidates]); the text it makes is analysed too: an error it has that the text had not is one of the
     * conflicts, as IntelliJ's are, which the person may extract anyway.
     */
    suspend fun extractFunction(file: Path, text: String, range: IntRange, target: Int, sourceDirectory: Path?, open: Map<Path, String>): KotlinExtractedFunction =
        ahead {
            val path = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(path, sourceDirectory, open)
            val analysis = analysisFor(path, others)
            val source = path.fileName.toString()
            fun analyse(t: String) = analysis.analyse(KotlinAnalysis.Source(source, t), others, checkDialects = false)
            val before = analyse(text) ?: return@ahead KotlinExtractedFunction(null, "the code could not be read")
            val found = KotlinExtractFunction.find(before, range.first, range.last + 1, target = target)
            val selection = found.selection ?: return@ahead KotlinExtractedFunction(null, found.why)
            val result = KotlinExtractFunction.extract(before, selection, ::analyse)
            val extracted = result.extracted ?: return@ahead KotlinExtractedFunction(null, result.why.joinToString("; ").ifEmpty { "it could not be worked out".loc })
            val after = result.made ?: return@ahead KotlinExtractedFunction(null, "the code it makes could not be read")
            KotlinExtractedFunction(extracted, null, extracted.conflicts + listOfNotNull(InterfaceExtract.broken(before, after)?.takeIf { extracted.conflicts.isEmpty() }?.let { "The code made has an error: $it" }))
        }

    suspend fun inlineOffer(file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): KotlinInlineOffer? =
        ahead {
            val sources = InlineModule(file, text, sourceDirectory, open)
            try {
                val (module, found) = sources.find(offset)
                val target = found.target ?: return@ahead found.why?.let { KotlinInlineOffer("Inline".loc, emptyList(), emptyList(), it) }
                val offer = KotlinInline.offer(module, target)
                val here = offer.uses.filter { it.first == sources.current }.map { it.second }
                val declared = offer.declared?.takeIf { it.first == sources.current }?.second
                val asked = here.filter { use -> offset in use.first..use.last + 1 }.ifEmpty { here.take(1) }
                val marks = if (offer.choices.isEmpty()) listOf(here + listOfNotNull(declared))
                else offer.choices.map { (_, options) -> if (options.only) asked else here + listOfNotNull(declared.takeIf { !options.keep }) }
                KotlinInlineOffer(target.title, offer.choices.map { it.first }, marks, null)
            } finally {
                sources.release()
            }
        }

    suspend fun inline(file: Path, text: String, offset: Int, choice: Int, sourceDirectory: Path?, open: Map<Path, String>): KotlinInlined =
        ahead {
            val sources = InlineModule(file, text, sourceDirectory, open)
            try {
                val (module, found) = sources.find(offset)
                val target = found.target ?: return@ahead KotlinInlined("Inline".loc, emptyMap(), found.why ?: "nothing here can be inlined".loc)
                val options = KotlinInline.offer(module, target).choices.getOrNull(choice)?.second ?: KotlinInline.Options()
                val result = KotlinInline.inline(module, target, options, sources::analyse)
                val changes = result.changes ?: return@ahead KotlinInlined(target.title, emptyMap(), result.why ?: "it could not be worked out".loc)
                val files = LinkedHashMap<String, Pair<String, List<KotlinEdit>>>()
                for ((i, change) in changes.withIndex()) if (change != null) files[sources.paths[i].toString()] = sources.texts[i] to change.edits
                // Each file changed checked, before and after, as it is checked open.
                val made = result.texts ?: sources.texts
                val conflict = changes.indices.firstNotNullOfOrNull { i ->
                    if (changes[i] == null) return@firstNotNullOfOrNull null
                    val before = sources.checked(i, sources.texts) ?: return@firstNotNullOfOrNull null
                    val after = sources.checked(i, made) ?: return@firstNotNullOfOrNull "the code made could not be read"
                    InterfaceExtract.broken(before, after)
                }
                KotlinInlined(target.title, files, null, conflict?.let { "The code made has an error: $it" })
            } finally {
                sources.release()
            }
        }

    /**
     * The module [file] is in, [file] holding [text] first, with those it is compiled with and uses, and (once the
     * declaration is found) the dependent source sets that may use it: its files' [paths] and [texts]. Only the files
     * that may use what is inlined ([find]) are resolved in full, as the rest of a project's code takes more memory
     * than there is.
     */
    private class InlineModule(file: Path, text: String, private val sourceDirectory: Path?, private val open: Map<Path, String>) {
        private val target = file.toAbsolutePath().normalize()
        private val openWithTarget = open + (target to text)
        private val others = moduleSources(target, sourceDirectory, open)
        private var sources = listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + others.first
        private var analysis = analysisFor(target, others.first)
        var paths = listOf(target) + others.second
            private set
        var texts = sources.map { it.text }
            private set
        /** Index of [file] in [paths] and [texts]. */
        var current = 0
            private set

        /** The files whose bodies are resolved. */
        private var using = setOf(0)

        private fun holding(texts: List<String>) = sources.indices.map { KotlinAnalysis.Source(sources[it].name, texts[it], sources[it].module) }

        /** The module with its files holding [texts]. */
        fun analyse(texts: List<String>): List<KotlinAnalysis.Resolved> = analysis.analyseModule(holding(texts), bodies = using::contains)

        /** Frees any dependent modules built to inline across source sets. */
        fun release() = analysis.releaseDependents()

        /** What there is to inline at [offset] of the file, and the module with each file that may use it resolved. */
        fun find(offset: Int): Pair<List<KotlinAnalysis.Resolved>, KotlinInline.Found> {
            fun found() = analyse(texts).let { it to KotlinInline.find(it, current, offset, analysis::librarySource) }
            using = setOf(0)
            val first = found()
            val chosen = first.second.target ?: return first
            if (expandDependents(chosen)) return found()
            using = usersOf(chosen)
            return if (using.size == 1) first else found()
        }

        /**
         * Where [chosen] is a non-private, non-local declaration of a Gradle source set whose dependent source sets
         * (tests, other projects) may mention it, rebuilds the module list around the declaring file with those
         * dependents included so every caller across the build is updated together.
         */
        private fun expandDependents(chosen: KotlinInline.Target): Boolean {
            if (chosen.library != null) return false
            val declaration = chosen.declaration as? KtNamedDeclaration ?: return false
            if (declaration.name == null || KtPsiUtil.isLocal(declaration) || KotlinUsages.isWithin(declaration, KtTokens.PRIVATE_KEYWORD)) return false
            val declPath = paths[chosen.file]
            if (sourceSetOf(declPath) == null) return false
            val mentions = KotlinUsages.mentionsOf(declaration)
            val (expandedOthers, expandedPaths) = moduleSources(declPath, sourceDirectory, openWithTarget, withKotlin = true, usedIn = mentions::mayBeIn)
            if (expandedOthers.none { it.module?.use == KotlinAnalysis.Module.Use.DEPENDENT }) return false
            val allPaths = listOf(declPath) + expandedPaths
            val newCurrent = allPaths.indexOf(target)
            if (newCurrent < 0) return false
            val allSources = listOf(KotlinAnalysis.Source(declPath.fileName.toString(), texts[chosen.file])) + expandedOthers
            sources = allSources
            paths = allPaths
            texts = allSources.map { it.text }
            current = newCurrent
            analysis = analysisFor(declPath, expandedOthers)
            using = setOf(0, current) + sources.indices.filter { i ->
                val use = sources[i].module?.use
                (use == null || use == KotlinAnalysis.Module.Use.DEPENDENT) && mentions.mayBeIn(sources[i].name, sources[i].text, internals = true, unimported = false)
            }
            return true
        }

        /** The files that may use [target], and its own. */
        private fun usersOf(target: KotlinInline.Target): Set<Int> {
            val library = target.library != null
            val own = if (library) setOf(0) else setOf(0, target.file)
            val declaration = target.declaration as? KtNamedDeclaration
            // One declared in a body, or a private one, no other file sees.
            if (declaration?.name == null || !library && (KtPsiUtil.isLocal(declaration) || KotlinUsages.isWithin(declaration, KtTokens.PRIVATE_KEYWORD))) return own
            val mentions = KotlinUsages.mentionsOf(declaration)
            val module = if (library) null else sources[target.file].module
            return own + sources.indices.filter { i ->
                val use = sources[i].module?.use
                // The projects a module uses don't use it, and a library is inlined in the file's own module.
                (module != null || use != KotlinAnalysis.Module.Use.DEPENDENCY) && mentions.mayBeIn(sources[i].name, sources[i].text, internals = true, unimported = library)
            }
        }

        /** The file [index] holding its text of [texts], checked as an editor checks it: its diagnostics found. */
        fun checked(index: Int, texts: List<String>): KotlinAnalysis.Resolved? {
            val all = holding(texts)
            if (all[index].module == null) return analysis.analyse(all[index], all.filterIndexed { i, s -> i != index && s.module?.use != KotlinAnalysis.Module.Use.DEPENDENT }, checkDialects = false)
            // Of another module, which sees what that is compiled with.
            val there = moduleSources(paths[index], sourceDirectory, open + paths.zip(texts)).first
            return analysisFor(libraries(paths[index], there)).analyse(KotlinAnalysis.Source(all[index].name, all[index].text), there, checkDialects = false)
        }
    }

    private fun placeIn(text: String, offset: Int): ditto.ide.code.Place {
        val at = offset.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', at - 1) + 1
        var line = 0
        for (i in 0 until lineStart) if (text[i] == '\n') line++
        return ditto.ide.code.Place(line, at - lineStart)
    }

    /** [range] of [text] on one line, as a list names an expression: its lines joined, long ones cut in the middle. */
    private fun shortText(text: String, range: IntRange): String {
        val one = text.substring(range.first, range.last + 1).lines().joinToString(" ") { it.trim() }.trim()
        return if (one.length <= 80) one else one.take(48) + " \u2026 " + one.takeLast(28)
    }

    /** The place [range] stands for, as the list of places names it: the file, or the line its code begins on. */
    private fun scopeLabel(text: String, range: IntRange, file: Path): String {
        if (range.first == 0 && range.last + 1 >= text.trimEnd().length) return "File ${file.fileName}"
        val start = text.lastIndexOf('\n', range.first - 1) + 1
        val end = text.indexOf('\n', range.first).let { if (it < 0) text.length else it }
        val line = text.substring(start, end).trim()
        return if (line.length <= 80) line else line.take(77) + "\u2026"
    }

    /**
     * The edits that put what a component does in place of the call of it written as the [length] characters from
     * [start] of [file] holding [text] ([InterfaceInline]); analysed as [extractComponent] is, so that where the
     * text they make has an error the text had not, nothing is to be written and the error says why.
     */
    suspend fun inlineComponent(file: Path, text: String, start: Int, length: Int, sourceDirectory: Path?, open: Map<Path, String>): Extracted =
        ahead {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val analysis = analysisFor(target, others)
            val source = target.fileName.toString()
            val before = analysis.analyse(KotlinAnalysis.Source(source, text), others, checkDialects = false) ?: return@ahead Extracted(null, "the code could not be read")
            val inlined = InterfaceInline.inline(before, start, length)
            val written = inlined.written ?: return@ahead Extracted(null, inlined.why)
            val after = analysis.analyse(KotlinAnalysis.Source(source, KotlinChanges.apply(text, written.change)), others, checkDialects = false)
                ?: return@ahead Extracted(null, "the code it makes could not be read")
            InterfaceExtract.broken(before, after)?.let { Extracted(null, it) } ?: Extracted(written, null)
        }

    /**
     * What one analysis says of a call in interface code: what it can be given, what it reads of its class, and
     * what each call of a chain it is given (its `Modifier`'s) can be given in turn ([InterfaceSignature.links]).
     */
    class InterfaceCall(
        val parameters: List<InterfaceSignature.Parameter>?, val reads: InterfaceSignature.Reads?,
        val links: Map<Int, List<InterfaceSignature.Linked>> = emptyMap(),
    )

    /**
     * What the function called by the call written as the [length] characters from [start] of [file] holding [text]
     * can be given, and what the call's arguments read of the class it is written in ([InterfaceSignature]), the
     * file analysed once with the module's sources as [extractComponent] does.
     */
    suspend fun interfaceCall(file: Path, text: String, start: Int, length: Int, sourceDirectory: Path?, open: Map<Path, String>): InterfaceCall? =
        ahead {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false, checks = false) ?: return@ahead null
            InterfaceCall(InterfaceSignature.parameters(resolved, start, length), InterfaceSignature.reads(resolved, start, length), InterfaceSignature.links(resolved, start, length))
        }

    /**
     * A name's uses: in each file (by path), each use's start and end, in order. Those of [byFile] that are a
     * declaration's own name, not a use of it, are in [declared], by where they begin. [texts] holds each file's text
     * as the uses were found in it (lines ending in `\n` alone), which their offsets are of.
     */
    class Uses(val name: String, val byFile: Map<Path, List<IntRange>>, val declared: Map<Path, Set<Int>> = emptyMap(), val texts: Map<Path, String> = emptyMap())

    /**
     * The uses across the module of what the name at [offset] of [file] holding [text] stands for (declared there, or
     * referred to), its declaration's own name among them; null where it stands for nothing the module declares.
     */
    suspend fun uses(file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>, exact: Boolean = false, conventions: Boolean = false): Uses? =
        ahead {
            val target = file.toAbsolutePath().normalize()
            // A dialect file's uses include the Kotlin's, which builds against it.
            val (seen, seenPaths) = moduleSources(target, sourceDirectory, open, withKotlin = true)
            val analysis = analysisFor(target, seen)
            // What the name stands for says which bodies may use it: those of the rest of the module are not resolved.
            val here = analysis.analyseMentions(listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + seen, null, at = offset, within = { false }, next = { !exact })
            val named = KotlinUsages.symbolsAt(here, 0, offset, ownOnly = true).ifEmpty {
                return@ahead endedName(text, offset)?.let { uses(file, text, it, sourceDirectory, open, exact, conventions) }
            }
            // Another source set's declaration is used wherever that set's code can be: its uses are looked for from there.
            val declaration = KotlinUsages.declarationOf(here.first()!!, named)
            declaration?.takeIf { (other, _) -> other >= 0 }?.let { (other, at) ->
                val path = seenPaths[other]
                if (sourceSetOf(path)?.id != sourceSetOf(target)?.id) return@ahead uses(path, seen[other].text, at, sourceDirectory, open + (target to text), exact, conventions)
            }
            val mentions = KotlinUsages.mentionsOf(named, overrides = !exact)
            val (others, paths) = moduleSources(target, sourceDirectory, open, withKotlin = true, usedIn = { name, code, internals -> mentions?.mayBeIn(name, code, internals) != false })
            val sources = listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + others
            // What its own source set declares, no project it uses can use; a declaration there it overrides, one can.
            fun mayUse(source: Int) = !exact || declaration == null ||
                sources[source].module?.use.let { it != KotlinAnalysis.Module.Use.DEPENDENCY && it != KotlinAnalysis.Module.Use.FRIEND }
            val module = if (mentions == null) analysis.analyseModule(sources) else analysis.analyseMentions(sources, mentions, at = offset, within = ::mayUse)
            analysis.releaseDependents()
            // Exactly what is declared there, as its usages are counted ([usageCounts]); else with its overrides, as renamed.
            val targets = (if (exact) KotlinUsages.symbolsAt(module, 0, offset, ownOnly = true) else KotlinUsages.targets(module, 0, offset)).ifEmpty { return@ahead null }
            val allPaths = listOf(target) + paths
            val found = KotlinUsages.usages(module, targets, conventions)
            val byFile = HashMap(found.groupBy({ allPaths[it.file] }, { it.start until it.end }))
            val declared = HashMap<Path, MutableSet<Int>>()
            for (own in KotlinUsages.declared(module, targets)) declared.getOrPut(allPaths[own.file]) { HashSet() } += own.start
            val texts = HashMap<Path, String>()
            // A common set's, in the code of each other platform too.
            val set = sourceSetOf(target)
            val model = ditto.ide.gradle.GradleBuilds.modelOf(target)
            if (mentions != null && set != null && model != null) for (seen in seenBy(set, model)) {
                val (all, seenPaths) = moduleSources(target, sourceDirectory, open, withKotlin = true, usedIn = mentions::mayBeIn, set = seen)
                val uses = usesOwn(all, seenPaths, seen)
                if (true !in uses) continue
                newAnalysis(libraries(target, all, seen)).use { by ->
                    val there = by.analyseMentions(listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + all, mentions, at = offset, within = uses::get)
                    val asSeen = if (exact) KotlinUsages.symbolsAt(there, 0, offset, ownOnly = true) else KotlinUsages.targets(there, 0, offset)
                    for ((i, found) in KotlinUsages.usages(there, asSeen, conventions).filter { uses[it.file] }.groupBy { it.file }) {
                        byFile[seenPaths[i - 1]] = found.map { it.start until it.end }
                        texts[seenPaths[i - 1]] = all[i - 1].text
                    }
                    for (own in KotlinUsages.declared(there, asSeen)) if (uses[own.file]) declared.getOrPut(seenPaths[own.file - 1]) { HashSet() } += own.start
                }
            }
            // The name, from a use by it: an operator's sign is not.
            val byName = found.filter { !it.convention }.ifEmpty { return@ahead null }
            val at = byName.firstOrNull { it.file == 0 && offset in it.start..it.end } ?: byName.first()
            val name = module[at.file]!!.file.text.substring(at.start, at.end)
            texts[target] = text
            for ((i, path) in paths.withIndex()) if (path in byFile) texts[path] = others[i].text
            Uses(name, byFile, declared, texts)
        }

    /**
     * The uses across the project's Kotlin files of the Java declaration ([packageName], [className], [member], [arity]),
     * starting from [file]; null where no Kotlin file uses it.
     */
    suspend fun javaUses(
        file: Path, packageName: String, className: String, member: String?, arity: Int, sourceDirectory: Path?, open: Map<Path, String>,
    ): Uses? = ahead {
        val target = file.toAbsolutePath().normalize()
        val simple = if (member == null || member == "<init>") className.substringAfterLast('.') else member
        val words = javaCandidateWords(simple, member, arity)
        if (words.isEmpty()) return@ahead null
        fun mentionsTarget(text: String): Boolean = words.any { it in text }

        val model = ditto.ide.gradle.GradleBuilds.modelOf(target)
        val set = model?.let { m ->
            m.sourceSetOf(target) ?: m.sourceSets.firstOrNull { s -> javaBeside(s).any { target.startsWith(it) } }
        }
        val byFile = LinkedHashMap<Path, MutableList<IntRange>>()
        val texts = LinkedHashMap<Path, String>()

        if (set != null) {
            val sets = (listOf(set) + dependentsOf(set, model!!)).filter { it.platform.jvm }
            // Find one Kotlin file per candidate set (starting with the first mentioning the symbol) to analyse its module.
            val matching = LinkedHashMap<ditto.ide.gradle.GradleModel.SourceSet, MutableList<Path>>()
            for (s in sets) {
                for (root in s.roots) for (kt in sourceFiles(Path.of(root))) {
                    val normal = kt.toAbsolutePath().normalize()
                    if (normal.extension != "kt" || !s.holds(normal)) continue
                    val content = open[normal] ?: fileText(normal) ?: continue
                    if (mentionsTarget(content)) matching.getOrPut(s) { ArrayList() }.add(normal)
                }
            }
            if (matching.isEmpty()) return@ahead null
            val seenFiles = HashSet<Path>()
            for ((s, ktFiles) in matching) {
                val anchor = ktFiles.first()
                val anchorText = open[anchor] ?: fileText(anchor) ?: continue
                val (others, otherPaths) = moduleSources(anchor, sourceDirectory, open, withKotlin = true, set = s)
                val analysis = analysisFor(libraries(anchor, others, s))
                val all = listOf(KotlinAnalysis.Source(anchor.fileName.toString(), anchorText)) + others
                val allPaths = listOf(anchor) + otherPaths
                val resolved = analysis.analyseModule(all)
                analysis.releaseDependents()
                for (usage in KotlinUsages.javaUsages(resolved, packageName, className, member, arity)) {
                    val path = allPaths[usage.file]
                    if (seenFiles.add(path) || path in byFile) {
                        val range = usage.start until usage.end
                        val list = byFile.getOrPut(path) { ArrayList() }
                        if (range !in list) list += range
                        texts.putIfAbsent(path, all[usage.file].text)
                    }
                }
            }
        } else {
            val javaRoot = javaPackageRoot(target, packageName, sourceDirectory)
            val searchDirs = listOfNotNull(sourceDirectory?.toAbsolutePath()?.normalize(), javaRoot).distinct()
            val ktPaths = searchDirs.flatMap { sourceFiles(it) }.map { it.toAbsolutePath().normalize() }.filter { it.extension == "kt" }.distinct()
            val ktTexts = ktPaths.mapNotNull { path -> (open[path] ?: fileText(path))?.let { path to it } }
            if (ktTexts.none { (_, text) -> mentionsTarget(text) }) return@ahead null
            val all = ktTexts.map { (path, text) -> KotlinAnalysis.Source(path.fileName.toString(), text) }
            val javaDirs = listOfNotNull(javaRoot?.toFile()?.takeIf { it.isDirectory }, sourceDirectory?.toAbsolutePath()?.normalize()?.toFile()?.takeIf { it.isDirectory }).distinct()
            val env = libraries(ktTexts.first().first, all, set = null).let {
                Environment(it.classpath, it.gradleScripts, it.multiplatform, (it.javaSources + javaDirs).distinct(), it.compilerPlugins, it.moduleClasspath, it.platform, it.optIns, it.arguments, it.made, it.scripts)
            }
            val analysis = analysisFor(env)
            val resolved = analysis.analyseModule(all)
            for (usage in KotlinUsages.javaUsages(resolved, packageName, className, member, arity)) {
                val (path, text) = ktTexts[usage.file]
                val range = usage.start until usage.end
                val list = byFile.getOrPut(path) { ArrayList() }
                if (range !in list) list += range
                texts.putIfAbsent(path, text)
            }
        }

        if (byFile.isEmpty()) null else Uses(simple, byFile.mapValues { (_, list) -> list.sortedBy { it.first } }, emptyMap(), texts)
    }

    private fun javaCandidateWords(simple: String, member: String?, arity: Int): Set<String> {
        val out = LinkedHashSet<String>()
        if (simple.isNotEmpty()) out += simple
        if (member != null && member != "<init>") {
            if (member.startsWith("get") && member.length > 3 && member[3].isUpperCase() && (arity < 0 || arity == 0)) {
                out += member[3].lowercaseChar() + member.substring(4)
            } else if (member.startsWith("is") && member.length > 2 && member[2].isUpperCase() && (arity < 0 || arity == 0)) {
                out += member
                out += member[2].lowercaseChar() + member.substring(3)
            } else if (member.startsWith("set") && member.length > 3 && member[3].isUpperCase() && (arity < 0 || arity == 1)) {
                out += member[3].lowercaseChar() + member.substring(4)
            }
        }
        return out
    }

    private fun javaPackageRoot(file: Path, packageName: String, sourceDirectory: Path?): Path? {
        var root: Path? = file.parent
        if (packageName.isNotEmpty()) {
            for (segment in packageName.split('.').asReversed()) {
                root = root?.takeIf { it.fileName?.toString() == segment }?.parent
            }
        }
        return root ?: sourceDirectory?.toAbsolutePath()?.normalize()
    }

    private fun javaBeside(set: ditto.ide.gradle.GradleModel.SourceSet): List<Path> {
        val name = set.id.substringAfterLast(':')
        val java = Path.of(set.directory, "src", name, "java")
        return if (set.multiplatform && java.isDirectory()) listOf(java) else emptyList()
    }

    /**
     * What the call round [offset] of [file] holding [text] can be given ([KotlinParameterInfo]), the file analysed with
     * its module's sources; null where the offset is in no call.
     */
    suspend fun parameterInfo(file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): ditto.ide.ParameterInfo? =
        ahead {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false, checks = false, passing = true, at = offset, incremental = true) ?: return@ahead null
            KotlinParameterInfo.of(resolved, offset)
        }

    /**
     * The implementations across the module of what the name at [offset] of [file] holding [text] stands for, as Go to
     * Implementation lists them ([KotlinUsages.implementations]): each one's own name, as [Uses] (none of them declared,
     * so the list shows each); null where it is nothing that can be implemented, or nothing implements it.
     */
    suspend fun implementations(file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): Uses? =
        ahead {
            val target = file.toAbsolutePath().normalize()
            val (others, paths) = moduleSources(target, sourceDirectory, open, withKotlin = true)
            val module = analysisFor(target, others).analyseModule(listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + others, bodies = { it == 0 })
            var on = offset
            val found = atName(text, offset) { on = it; KotlinUsages.implementations(module, 0, it).ifEmpty { null } } ?: return@ahead null
            val allPaths = listOf(target) + paths
            val leaf = module[0].file.findElementAt(on)
            val name = (leaf?.text?.takeIf { leaf.node.elementType == org.jetbrains.kotlin.lexer.KtTokens.IDENTIFIER } ?: "").removeSurrounding("`")
            val texts = HashMap<Path, String>()
            texts[target] = text
            for ((i, path) in paths.withIndex()) texts[path] = others[i].text
            Uses(name, found.groupBy({ allPaths[it.file] }, { it.start until it.end }), texts = found.map { allPaths[it.file] }.distinct().associateWith { texts.getValue(it) })
        }

    /**
     * The declarations of [file] holding [text] that IntelliJ counts the usages of, each with its count across the
     * module, as Find Usages of it alone ([uses] with exact) lists them ([KotlinUsages.counts]). Only the module's bodies
     * that mention one of them are resolved ([KotlinMentions]), as IntelliJ's word index finds where a name may be used.
     * With [within], only of those named there, and of those that code outside the file cannot use, which need nothing
     * more: what the window shows, before the rest of a large file.
     * It gives way to colouring: null where a colouring came to wait for the analysis' thread, or it was cancelled,
     * before it was done; and while the build's model is awaited, without which neither the code that can use the file nor
     * its libraries are known: a count then would be wrong. To any other question ([ahead]) it gives way too, and goes on
     * once that is answered, with the modules and bodies resolved so far.
     */
    suspend fun usageCounts(file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>, within: IntRange? = null, quick: Boolean = false): List<KotlinUsageCount>? {
        val counting = Counting()
        try {
            while (true) {
                val counted = usageCounts(file, text, sourceDirectory, open, within, quick, counting) ?: continue
                return counted.orElse(null)
            }
        } finally {
            counting.elsewhere.values.forEach { it.ended = true }
        }
    }

    /** 32-byte SHA-256 digest of a sequence of source texts, so usage caches do not pin full module sources in memory. */
    private class TextsDigest(private val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean = other is TextsDigest && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
    }

    private fun digestOf(vararg groups: List<String>): TextsDigest {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val header = ByteArray(4)
        fun feedInt(value: Int) {
            header[0] = (value ushr 24).toByte()
            header[1] = (value ushr 16).toByte()
            header[2] = (value ushr 8).toByte()
            header[3] = value.toByte()
            digest.update(header)
        }
        val chunk = ByteArray(4096)
        for (group in groups) {
            feedInt(group.size)
            for (text in group) {
                feedInt(text.length)
                var i = 0
                while (i < text.length) {
                    val count = minOf(chunk.size / 2, text.length - i)
                    for (j in 0 until count) {
                        val c = text[i + j].code
                        chunk[j * 2] = (c ushr 8).toByte()
                        chunk[j * 2 + 1] = c.toByte()
                    }
                    digest.update(chunk, 0, count * 2)
                    i += count
                }
            }
        }
        return TextsDigest(digest.digest())
    }

    /** What a count that gave way to a question goes on with. */
    private class Counting {
        /** Digest of the texts it counts in, of the file and its module; the rest is of these. */
        var texts: TextsDigest? = null

        /** The uses in the file's own source set, once counted. */
        var own: List<KotlinUsageCount>? = null

        /** What the texts declare ([KotlinAnalysis.declaredText]), once read. */
        var declared: List<String>? = null

        /** The counts being made in other platforms' code. */
        val elsewhere = HashMap<ditto.ide.gradle.GradleModel.Platform, Elsewhere>()
    }

    /**
     * A count in another platform's code, whose uses are [from] these texts: by a compiler of its own, on a thread of its
     * own ([elsewhereThread]), beside the analysis' thread and without a hold on it. Once [ended] it stops, its count of no use.
     */
    private class Elsewhere(val from: TextsDigest, count: (stop: () -> Boolean) -> List<KotlinUsageCount>) {
        @Volatile
        var ended = false

        private val counted = java.util.concurrent.CompletableFuture.supplyAsync({ count { ended } }, elsewhereThread)

        /** Its counts, waited for until [stop]. */
        fun await(stop: () -> Boolean): List<KotlinUsageCount> {
            while (true) {
                if (stop()) throw java.util.concurrent.CancellationException("the count was stopped")
                try {
                    return counted.get(WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: java.util.concurrent.TimeoutException) {
                } catch (failed: java.util.concurrent.ExecutionException) {
                    throw failed.cause ?: failed
                }
            }
        }
    }

    /** How long a wait for another platform's count goes on before it looks whether to stop. */
    private const val WAIT_MILLIS = 20L

    /** The thread other platforms' code is counted on, one platform after the other: each has a compiler's libraries in memory. Ended once idle. */
    private val elsewhereThread = java.util.concurrent.ThreadPoolExecutor(1, 1, 10, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(), analysisThreads)
        .apply { allowCoreThreadTimeOut(true) }

    /** Whether few of [sources] hold the name of [declaration], and nothing else calls it: the code that may use it is soon resolved. */
    private fun isQuick(declaration: org.jetbrains.kotlin.psi.KtNamedDeclaration, sources: List<KotlinAnalysis.Source>): Boolean {
        val name = declaration.name!!
        var left = QUICK_FILES
        return !KotlinMentions.isConvention(name) && sources.none { name in it.text && --left < 0 }
    }

    /** How many files at most hold a name whose uses are counted before the others'. */
    private const val QUICK_FILES = 64

    /**
     * Uses of a file's counted declarations in other files of its own source set (and what it depends on), each
     * declaration's in order, null for one not counted yet, and [from] what they were counted (keyed by the target's
     * declared text + peer texts so in-block body edits reuse peer counts without re-analysing peers).
     */
    private class OwnCounted(val from: TextsDigest, val counts: Array<Int?>)

    // Peer-file counts in the own source set (excluding file 0), by target file. On the analysis' thread.
    private val ownPeerCounts = object : LinkedHashMap<Path, OwnCounted>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Path, OwnCounted>): Boolean = size > MOST_COUNTED
    }

    /** The counts of [usageCounts], empty where it gives none, null where it gave way to a question, to go on with [counting]. */
    private suspend fun usageCounts(
        file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>, within: IntRange?, quick: Boolean, counting: Counting,
    ): java.util.Optional<List<KotlinUsageCount>>? =
        withContext(dispatcher) {
            val job = coroutineContext[kotlinx.coroutines.Job]
            val target = file.toAbsolutePath().normalize()
            if (awaitsModel(target)) return@withContext java.util.Optional.empty()
            val (others, _) = moduleSources(target, sourceDirectory, open, withKotlin = true)
            val analysis = analysisFor(target, others)
            val source = KotlinAnalysis.Source(target.fileName.toString(), text)
            val parsed = analysis.parsed(source)
            val declarations = KotlinUsages.counted(parsed).ifEmpty { return@withContext java.util.Optional.of(emptyList()) }
            val outside = BooleanArray(declarations.size) { KotlinUsages.isSeenOutside(declarations[it]) }
            val asked = BooleanArray(declarations.size) { outside[it] && (within == null || declarations[it].nameIdentifier!!.textRange.startOffset in within) }
            if (quick) for (i in asked.indices) if (asked[i] && !isQuick(declarations[i], others)) asked[i] = false
            val stop = { job?.isActive == false || colouringWaits.get() > 0 || questions.get() > 0 }
            try {
                // Only the module's own code, and the multiplatform code it gives the `actual`s of, can use its declarations:
                // the projects it uses and its friends cannot, so their bodies are not resolved.
                // Split peer counts (i > 0, depending only on declaredText(source) + peer texts) from file 0's own uses,
                // so in-block edits recount only file 0 from the warm incremental Resolved without invalidating lastOwn.
                val sources = listOf(source) + others
                val ownSources = sources.filter { it.module?.use != KotlinAnalysis.Module.Use.DEPENDENT }
                val peerFrom = digestOf(listOf(analysis.declaredText(source)) + ownSources.drop(1).map { it.text })
                val keptPeers = ownPeerCounts[target]?.takeIf { it.from == peerFrom && it.counts.size == declarations.size }
                    ?: OwnCounted(peerFrom, arrayOfNulls(declarations.size)).also { ownPeerCounts[target] = it }
                val texts = digestOf(sources.map { it.text })
                if (texts != counting.texts) { counting.texts = texts; counting.own = null; counting.declared = null }

                val missingOutside = BooleanArray(declarations.size) { asked[it] && keptPeers.counts[it] == null }
                val cached0 = analysis.cachedResolved(source, others)
                val inFileCounts: List<KotlinUsageCount>
                if (true in missingOutside) {
                    val ownMentions = KotlinUsages.countedMentions(parsed, missingOutside::get)
                    val needFile0 = cached0 == null
                    val ownWithin: (Int) -> Boolean = if (ownMentions == null) { i -> needFile0 && i == 0 }
                    else { i -> (needFile0 && i == 0) || (i > 0 && sources[i].module.let { it == null || it.use == KotlinAnalysis.Module.Use.DEPENDS_ON }) }
                    val module = analysis.analyseMentions(sources, ownMentions, within = ownWithin, stop = stop)
                    inFileCounts = if (cached0 != null) KotlinUsages.counts(listOf(cached0), 0)
                    else KotlinUsages.counts(module, 0) { it == 0 }
                    val peerComputed = if (ownMentions == null) null else KotlinUsages.counts(module, 0) { it > 0 }
                    for (i in declarations.indices) {
                        if (missingOutside[i]) keptPeers.counts[i] = peerComputed?.get(i)?.count ?: 0
                    }
                    freeOthers(analysis)
                } else if (cached0 != null) {
                    inFileCounts = KotlinUsages.counts(listOf(cached0), 0)
                } else {
                    val module = analysis.analyseMentions(sources, null, within = { it == 0 }, stop = stop)
                    inFileCounts = KotlinUsages.counts(module, 0) { it == 0 }
                    freeOthers(analysis)
                }

                val mentions = KotlinUsages.countedMentions(parsed, asked::get)
                val beyond = if (mentions == null) null else countedBeyond(target, source, parsed, outside, asked, sources, analysis, counting, sourceDirectory, open, stop)
                val counts = declarations.indices.filter { asked[it] || !outside[it] }.map { i ->
                    val decl = declarations[i]
                    val start = generateSequence(decl.firstChild) { it.nextSibling }
                        .firstOrNull { it !is org.jetbrains.kotlin.com.intellij.psi.PsiComment && it !is org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace }
                        ?.textRange?.startOffset ?: decl.textRange.startOffset
                    val ownTotal = inFileCounts[i].count + (if (outside[i]) keptPeers.counts[i] ?: 0 else 0)
                    KotlinUsageCount(start, decl.nameIdentifier!!.textRange.startOffset, ownTotal + (beyond?.get(i) ?: 0))
                }
                if (within == null) {
                    analysis.releaseDependents()
                    if (!awaitsModel(target)) runCatching { keep(target, text) { kept -> kept?.let { KotlinStored(it.lines, it.hints, counts) } } }
                }
                java.util.Optional.of(counts)
            } catch (stopped: java.util.concurrent.CancellationException) {
                if (job?.isActive == false) {
                    analysis.releaseDependents()
                    throw stopped
                }
                if (colouringWaits.get() > 0) {
                    analysis.releaseDependents()
                    java.util.Optional.empty()
                } else null
            } catch (failure: Throwable) {
                // Counted again without the compiler plugin it failed in.
                if (analysis.leaveOutFailed(failure)) null else throw failure
            }
        }

    /**
     * Uses of a file's counted declarations in the source sets of a platform that use its own, each declaration's in
     * order, null for one not counted yet, and [from] what they were counted.
     */
    private class Beyond(val from: TextsDigest, val counts: Array<Int?>)

    // Those of the files last counted, by platform. On the analysis' thread.
    private val beyond = object : LinkedHashMap<Pair<Path, ditto.ide.gradle.GradleModel.Platform>, Beyond>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Path, ditto.ide.gradle.GradleModel.Platform>, Beyond>): Boolean = size > MOST_COUNTED
    }

    /** How many files' uses beyond their source sets are kept: a number for each declaration. */
    private const val MOST_COUNTED = 64

    /**
     * How often each of [source]'s counted declarations that is [asked] for ([target]'s, parsed as [parsed], analysed with
     * [sources] by [analysis]) is used in the source sets that use its own: those of its platform, then a common set's of
     * each other. Counted again only where their code changed, or what the set's files declare did: resolving the code of
     * every project that uses a file's takes many times what its own takes, and an edit in a function's body, as most are,
     * changes none of it.
     */
    private fun countedBeyond(
        target: Path, source: KotlinAnalysis.Source, parsed: org.jetbrains.kotlin.psi.KtFile, outside: BooleanArray, asked: BooleanArray, sources: List<KotlinAnalysis.Source>, analysis: KotlinAnalysis,
        counting: Counting, sourceDirectory: Path?, open: Map<Path, String>, stop: () -> Boolean,
    ): IntArray? {
        val set = sourceSetOf(target) ?: return null
        val model = ditto.ide.gradle.GradleBuilds.modelOf(target) ?: return null
        // The code that can use any of them, whichever are asked for: what a count is kept with is the same for all.
        val all = KotlinUsages.countedMentions(parsed) ?: return null
        val declared = counting.declared ?: sources.map { if (it.module == null) analysis.declaredText(it) else it.text }.also { counting.declared = it }
        val elsewhere = counting.elsewhere
        val sum = IntArray(asked.size)
        // Those of the other platforms are begun first, and go on beside the count on this thread.
        val counted = ArrayList<() -> Beyond>()
        for (seen in seenBy(set, model) + set) {
            if (stop()) throw java.util.concurrent.CancellationException("the count was stopped")
            val (others, paths) = moduleSources(target, sourceDirectory, open, withKotlin = true, usedIn = all::mayBeIn, set = seen)
            val uses = usesOwn(others, paths, seen)
            if (true !in uses) continue
            val with = listOf(source) + others
            val from = digestOf(declared, with.filterIndexed { i, _ -> uses[i] }.map { it.text })
            val kept = beyond[target to seen.platform]?.takeIf { it.from == from } ?: Beyond(from, arrayOfNulls<Int>(asked.size)).also { beyond[target to seen.platform] = it }
            fun left(of: BooleanArray) = asked.indices.filterTo(HashSet()) { of[it] && kept.counts[it] == null }
            fun count(by: KotlinAnalysis, mentions: KotlinMentions, stop: () -> Boolean) = KotlinUsages.counts(by.analyseMentions(with, mentions, within = uses::get, stop = stop), 0, uses::get)
            val of = left(asked)
            val mentions = KotlinUsages.countedMentions(parsed, of::contains)
            if (mentions == null) { for (i in of) kept.counts[i] = 0; counted += { kept }; continue }
            if (seen === set) {
                val counts = count(analysis, mentions, stop)
                for (i in of) kept.counts[i] = counts[i].count
                counted += { kept }
                continue
            }
            // Another platform's compiler is made for the count alone, where its code may use them, and then counts all
            // the file's: making it is most of the work. The file's own analysis stays as it is, with what it keeps.
            val begun = elsewhere[seen.platform]?.takeIf { it.from == from } ?: if (!analysis.mayMention(with, mentions, uses::get)) null else {
                elsewhere[seen.platform]?.ended = true
                val every = KotlinUsages.countedMentions(parsed, left(outside)::contains)!!
                val environment = libraries(target, others, seen)
                Elsewhere(from) { ended ->
                    if (ended()) throw java.util.concurrent.CancellationException("the count was stopped")
                    newAnalysis(environment).use { count(it, every, ended) }
                }.also { elsewhere[seen.platform] = it }
            }
            if (begun == null) { for (i in of) kept.counts[i] = 0; counted += { kept }; continue }
            counted += {
                val counts = begun.await(stop)
                for (i in left(outside)) kept.counts[i] = counts[i].count
                elsewhere.remove(seen.platform, begun)
                kept
            }
        }
        for (one in counted) one().let { kept -> for (i in asked.indices) sum[i] += kept.counts[i] ?: 0 }
        return sum
    }

    /**
     * Which of a target and the [sources] it is read with ([paths]) are of sets that use its own, [seen], and of that platform:
     * a common set's, read for other platforms too, are looked in once, for its own.
     */
    private fun usesOwn(sources: List<KotlinAnalysis.Source>, paths: List<Path>, seen: ditto.ide.gradle.GradleModel.SourceSet): BooleanArray =
        BooleanArray(sources.size + 1) { i -> i > 0 && sources[i - 1].module?.use == KotlinAnalysis.Module.Use.DEPENDENT && sourceSetOf(paths[i - 1])?.platform == seen.platform }

    /**
     * [set], code several platforms' sets are over (`commonMain`), as those of each other platform are compiled with it:
     * with the libraries and the projects of the first over it of that platform.
     */
    private fun seenBy(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel): List<ditto.ide.gradle.GradleModel.SourceSet> =
        over(set, model).filter { it.platform != set.platform }.distinctBy { it.platform }.map { by ->
            ditto.ide.gradle.GradleModel.SourceSet(
                set.id, set.module, set.multiplatform, set.roots, set.resources, by.classpath, by.friendsClasspath, set.friends, by.sees, set.dependsOn,
                set.filters, set.directory, by.compilerPlugins, by.platform, set.optIns, set.test, set.makes, by.arguments, pluginClasspath = by.pluginClasspath,
            )
        }

    /** The sets of [model]'s build that depend on [set], each naming only those it depends on itself. */
    private fun over(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel): List<ditto.ide.gradle.GradleModel.SourceSet> {
        val found = LinkedHashMap<String, ditto.ide.gradle.GradleModel.SourceSet>()
        do {
            val before = found.size
            for (each in model.sourceSets) if (each.dependsOn.any { it == set.id || it in found }) found.putIfAbsent(each.id, each)
        } while (found.size != before)
        return found.values.toList()
    }

    /**
     * The module's other sources, and their paths, besides [target]: open texts first, else as on disk. A `.kt` file is
     * built with the module's Kotlin and its files of dialects of declarations ([KotlinDialect]), whose classes are on
     * its classpath; a dialect's file is built with the module's other files of it alone, as its compiler compiles them
     * before the Kotlin, unless [withKotlin] (its uses, which the Kotlin has too). With [usedIn], the source sets that can
     * use the target's too ([dependentsOf]), those one of whose files' texts it takes (told whether it sees the target's `internal` declarations), with what they are compiled with. [set]
     * is the target's, or that as another platform's sets are compiled with it ([seenBy]).
     */
    private fun moduleSources(target: Path, sourceDirectory: Path?, open: Map<Path, String>, withKotlin: Boolean = false, usedIn: ((name: String, text: String, internals: Boolean) -> Boolean)? = null, set: ditto.ide.gradle.GradleModel.SourceSet? = sourceSetOf(target)): Pair<List<KotlinAnalysis.Source>, List<Path>> {
        val sources = ArrayList<KotlinAnalysis.Source>()
        val paths = ArrayList<Path>()
        // A file of a dialect of declarations is built with the module's other files of that dialect alone, as its
        // compiler compiles them before the Kotlin.
        val dialect = KotlinDialects.of(target.fileName.toString())?.takeIf { !it.script }
        val alone = dialect != null && !withKotlin
        // A Gradle source set's code, with the code compiled with it as its own (main's, for test) and, as modules of
        // their own, the projects it depends on; else the directory the host names.
        // A Gradle build script is compiled alone, as Gradle compiles each: no other file is its module's. A script
        // that is a plugin (`src/main/kotlin/library.gradle.kts`) is its source set's code: compiled with the set's
        // Kotlin, which Gradle's accessors for it are generated among.
        if (set == null && target.fileName.toString().endsWith(".gradle.kts")) return sources to paths
        val model = set?.let { ditto.ide.gradle.GradleBuilds.modelOf(target) }
        val textsRead = HashMap<Path, String?>()
        fun textOf(path: Path) = open[path] ?: textsRead.getOrPut(path) { fileText(path) }
        val walked = HashMap<Path, List<Path>>()
        fun filesUnder(root: Path) = walked.getOrPut(root) { sourceFiles(root) }
        val dependents = if (usedIn == null || set == null || model == null) emptyList() else {
            val over = over(set, model).mapTo(HashSet()) { it.id }
            dependentsOf(set, model).filter { of ->
                val internals = of.id in over || set.id in of.friends || of.friends.any(over::contains)
                of.roots.any { root -> filesUnder(Path.of(root)).any { file -> file.toAbsolutePath().normalize().let { of.holds(it) && textOf(it)?.let { text -> usedIn(it.fileName.toString(), text, internals) } == true } } }
            }
        }
        val roots = if (set != null) gradleModules(set, model, dependents)
        else directoriesOf(target, sourceDirectory).map { Triple(it, null, null) }
        if (roots.isNotEmpty()) {
            val seen = HashSet<Path>()
            for ((root, of, module) in roots) for (path in filesUnder(root)) {
                val normal = path.toAbsolutePath().normalize()
                // Kotlin the set's patterns leave out is not its code (one file of another project's directory, compiled with it).
                if (of != null && normal.extension == "kt" && !of.holds(normal)) continue
                if (!seen.add(normal)) continue
                if (normal == target || (alone && KotlinDialects.of(normal.fileName.toString()) !== dialect)) continue
                val content = textOf(normal) ?: continue
                sources += KotlinAnalysis.Source(normal.fileName.toString(), content, module)
                paths.add(normal)
            }
            read.keys.retainAll(seen)
        } else if (dialect != null) {
            for (path in dialect.loneModule(target)) {
                val normal = path.toAbsolutePath().normalize()
                if (normal == target) continue
                val content = open[normal] ?: fileText(normal) ?: continue
                sources += KotlinAnalysis.Source(normal.fileName.toString(), content)
                paths.add(normal)
            }
        }
        return sources to paths
    }

    /**
     * The problems the IDE shows in each of [files] (Kotlin and build scripts, as on disk), without an editor: each file
     * analysed with what [colour] analyses it with (its module's sources and libraries, a Gradle source set's or a build
     * script's, else those of the directory [sourceDirectory] names), a module's files checked together, as the compiler
     * does. [checked] is told of each module as it is done, with its files and how long it took. For checks of a whole
     * project; on the analysis' thread, which it holds until done.
     */
    fun problemsOf(files: List<Path>, sourceDirectory: Path?, checked: (Map<Path, List<Problem>>, Long) -> Unit = { _, _ -> }): Map<Path, List<Problem>> = executor.submit<Map<Path, List<Problem>>> {
        val result = LinkedHashMap<Path, List<Problem>>()
        fun problems(diagnostics: List<KotlinAnalysis.Diagnostic>) = diagnostics.filter { it.severity != org.jetbrains.kotlin.diagnostics.Severity.INFO }.flatMap { diagnostic ->
            diagnostic.ranges.ifEmpty { listOf(org.jetbrains.kotlin.com.intellij.openapi.util.TextRange(0, 0)) }.map { Problem(it.startOffset, it.endOffset, diagnostic.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR, diagnostic.message, KotlinColours.diagnosticKey(diagnostic), diagnostic.name) }
        }
        // A script alone (a build script, or one of a definition); a source set's code by its source set; else by the
        // directory its module is read from.
        val modules = files.map { it.toAbsolutePath().normalize() }.distinct().groupBy { file ->
            if (file.fileName.toString().endsWith(".kts")) return@groupBy file
            ditto.ide.gradle.GradleBuilds.sourceSetOf(file) ?: sourceDirectory?.takeIf { file.startsWith(it.toAbsolutePath().normalize()) } ?: file
        }
        try {
            for ((key, members) in modules) {
                val started = System.nanoTime()
                val target = members.first()
                val text = fileText(target) ?: continue
                fun check() {
                    val (sources, paths) = moduleSources(target, sourceDirectory, emptyMap())
                    val analysis = analysisFor(target, sources)
                    try {
                        if (key == target && members.size == 1) {
                            val resolved = analysis.analyse(KotlinAnalysis.Source(target.fileName.toString(), text), sources, checkDialects = false)
                            result[target] = problems(resolved?.diagnostics.orEmpty())
                        } else {
                            val all = listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + sources
                            val wanted = members.toHashSet()
                            analysis.checkModule(all).zip(listOf(target) + paths).forEach { (diagnostics, path) -> if (path in wanted) result[path] = problems(diagnostics) }
                            // Each module is checked once: its trees would be held beside the next one's.
                            analysis.releaseModules(own = true)
                        }
                    } catch (failure: Throwable) {
                        // Checked again without the compiler plugin it failed in.
                        if (analysis.leaveOutFailed(failure)) check() else throw failure
                    }
                }
                // A module the compiler fails on is counted as failing, each of its files with the failure; the rest go on.
                try {
                    check()
                } catch (failure: Exception) {
                    // With where it failed, as a check's report is read to find why.
                    val cause = generateSequence(failure as Throwable) { it.cause }.last()
                    val where = cause.stackTrace.take(FAILURE_FRAMES).joinToString("") { "\n        at $it" }
                    val problem = Problem(0, 0, true, "the analysis failed: ${failure.cause ?: failure}$where", name = KotlinAnalysis.FAILED)
                    for (member in members) result[member] = listOf(problem)
                }
                checked(members.associateWith { result[it].orEmpty() }, (System.nanoTime() - started) / 1_000_000)
            }
        } finally {
            releaseAll()
        }
        result
    }.get()

    /**
     * The code directories [set]'s code is analysed with, each with the module it is code of (null: the set's own), as the
     * compiler compiles the set: its own directories; those of the source sets it depends on (a multiplatform `commonMain`,
     * for `jvmMain`), each a module of its own whose `expect`s its `actual`s match; its friends' (main's, for a test),
     * whose `internal` declarations it sees, each a module of its own, so a test's class may have the name of one of
     * main's; and the source sets of the projects it uses, each a module of its own over those it depends on, their
     * libraries on the analysis' classpath. Then the [dependents], each a module of its own over the set's and what else
     * it is compiled with.
     */
    private fun gradleModules(
        set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?, dependents: List<ditto.ide.gradle.GradleModel.SourceSet> = emptyList(),
    ): List<Triple<Path, ditto.ide.gradle.GradleModel.SourceSet, KotlinAnalysis.Module?>> {
        // Sets by id: the build's own by their ids, those of the builds whose code it compiles against ([producedElsewhere])
        // by their build's root and id, so an included build's `:core:jvmMain` is none of this build's.
        val byId = model?.sourceSets?.associateByTo(HashMap()) { it.id } ?: HashMap()
        val modelOf = model?.sourceSets?.associateTo(HashMap<String, ditto.ide.gradle.GradleModel>()) { it.id to model } ?: HashMap()
        // The sets of other builds that make files [of] is compiled against, whose code it is read with in place of them.
        fun elsewhere(of: ditto.ide.gradle.GradleModel.SourceSet): List<String> = producedElsewhere(of, modelOf[of.id] ?: model).values.distinctBy { it.second }.map { (other, produced) ->
            if (other === model) return@map produced.id
            val id = "${other.root}|${produced.id}"
            if (id !in byId) for (each in other.sourceSets) {
                byId["${other.root}|${each.id}"] = each.inBuild(other.root)
                modelOf["${other.root}|${each.id}"] = other
            }
            id
        }
        val modules = LinkedHashMap<String, KotlinAnalysis.Module>()
        // What the set's own code sees: the sets of its classpath, and those they are compiled with.
        val seen = HashSet<String>()
        fun see(id: String) { if (seen.add(id)) byId[id]?.dependsOn?.forEach(::see) }
        (set.sees + (listOf(set) + set.friends.mapNotNull(byId::get)).flatMap(::elsewhere)).forEach(::see)
        // A source set's own libraries where it is read for the platform it is analysed for itself; else, as a set of
        // several targets (`commonMain`) read for [set]'s, the libraries [set] is compiled with, which are that platform's.
        // Without the files other builds make, which are read from their sources.
        fun classpathOf(of: ditto.ide.gradle.GradleModel.SourceSet) = of.classpath.takeIf { of.platform.compilesAs(set.platform) }?.let { it - producedElsewhere(of, modelOf[of.id] ?: model).keys }
        // The sets of other projects a source set sees: where it is read for another platform than its own, the sets of
        // the same projects that [set] sees, which are that platform's (a JVM `commonMain`'s `jvmMain`s are not).
        fun seesOf(of: ditto.ide.gradle.GradleModel.SourceSet): List<String> {
            if (of.platform.compilesAs(set.platform)) return of.sees + elsewhere(of)
            val projects = of.sees.mapNotNullTo(HashSet()) { byId[it]?.module }
            return set.sees.filter { byId[it]?.module in projects } + elsewhere(set)
        }
        // A source set's module, over those of the sets it depends on, the projects it uses and its friends, its own
        // libraries on the analysis' classpath. One of [set]'s friends is its friend however it is first met: through a
        // project its tests use that uses its main code (a test library over main), it is still main, internals seen.
        fun module(id: String, met: KotlinAnalysis.Module.Use, path: Set<String> = emptySet()): KotlinAnalysis.Module = modules[id] ?: run {
            val use = if (id in set.friends) KotlinAnalysis.Module.Use.FRIEND else met
            val of = byId[id]
            fun modules(ids: List<String>?, relation: KotlinAnalysis.Module.Use) = ids.orEmpty().filter { it !in path && it != id && it != set.id }.map { module(it, relation, path + id) }
            // Code [set] depends on (`commonTest`, for `nativeTest`) is compiled in [set]'s compilation: it sees what [set]
            // sees, not what the compilation its own model names (a JVM one, for a set of several targets) does.
            val compiledWith = if (use == KotlinAnalysis.Module.Use.DEPENDS_ON) set else of
            KotlinAnalysis.Module(
                id, use, modules(of?.dependsOn, use), modules(compiledWith?.let(::seesOf), KotlinAnalysis.Module.Use.DEPENDENCY),
                modules(compiledWith?.friends, KotlinAnalysis.Module.Use.FRIEND), of?.let(::classpathOf)?.map(::File),
                seen = use != KotlinAnalysis.Module.Use.DEPENDENCY || id in seen,
                compilerPlugins = if (use == KotlinAnalysis.Module.Use.DEPENDS_ON) null else of?.let(CompilerPlugins::of),
            ).also { modules[id] = it }
        }
        val roots = ArrayList<Triple<Path, ditto.ide.gradle.GradleModel.SourceSet, KotlinAnalysis.Module?>>()
        fun add(of: ditto.ide.gradle.GradleModel.SourceSet, module: KotlinAnalysis.Module?) = of.roots.forEach { roots += Triple(Path.of(it), of, module) }
        add(set, null)
        set.dependsOn.forEach { module(it, KotlinAnalysis.Module.Use.DEPENDS_ON) }
        val friends = set.friends.mapNotNull(byId::get)
        friends.forEach { module(it.id, KotlinAnalysis.Module.Use.FRIEND) }
        set.sees.filter { it != set.id && it !in set.friends && it in byId }.forEach { module(it, KotlinAnalysis.Module.Use.DEPENDENCY) }
        // Another build's code it compiles against as built (an included build's classes), read from that build's
        // sources, each set a module of its own over those it depends on and sees, its libraries on the analysis' classpath.
        for (of in listOf(set) + friends) for (id in elsewhere(of)) module(id, KotlinAnalysis.Module.Use.DEPENDENCY)
        for ((id, module) in modules) byId[id]?.let { add(it, module) }
        // What uses the set, and what else that is compiled with: as [module], but over the set's own module.
        val using = LinkedHashMap<String, KotlinAnalysis.Module>()
        fun using(id: String, compiledWith: ditto.ide.gradle.GradleModel.SourceSet?, path: Set<String>): KotlinAnalysis.Module = if (id == set.id) KotlinAnalysis.Module.OWN else modules[id] ?: using[id] ?: run {
            val of = byId[id]
            val with = compiledWith ?: of
            fun modules(ids: List<String>?, with: ditto.ide.gradle.GradleModel.SourceSet?) = ids.orEmpty().filter { it !in path && it != id }.map { using(it, with, path + id) }.distinct()
            KotlinAnalysis.Module(
                id, KotlinAnalysis.Module.Use.DEPENDENT, modules(of?.dependsOn, with), modules(with?.let(::seesOf), null), modules(with?.friends, null), of?.let(::classpathOf)?.map(::File),
                compilerPlugins = with?.let(CompilerPlugins::of),
            ).also { using[id] = it }
        }
        for (dependent in dependents) using(dependent.id, dependent, emptySet())
        for ((id, module) in using) byId[id]?.let { add(it, module) }
        return roots
    }

    /**
     * The source sets of [model]'s build whose code can use [set]'s, of its platform: those that see it as another project's,
     * are its friends (main's tests) or give the `actual`s of it.
     */
    private fun dependentsOf(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): List<ditto.ide.gradle.GradleModel.SourceSet> {
        val over = model?.let { over(set, it) }.orEmpty().mapTo(HashSet()) { it.id }
        return model?.sourceSets.orEmpty().filter { it.id != set.id && it.platform.compilesAs(set.platform) && (set.id in it.sees || set.id in it.friends || it.id in over) }
    }

    /**
     * [set]'s classpath files another build makes, of [set]'s platform ([ditto.ide.gradle.GradleBuilds.producerOf]),
     * each with the set that makes it and its build's model: an included build's code, read from its sources in place of
     * those files, which may not be built yet.
     */
    private fun producedElsewhere(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): Map<String, Pair<ditto.ide.gradle.GradleModel, ditto.ide.gradle.GradleModel.SourceSet>> =
        set.classpath.mapNotNull { file -> ditto.ide.gradle.GradleBuilds.producerOf(file, model, set.platform)?.takeIf { it.first !== model }?.let { file to it } }.toMap()

    /**
     * The directories whose code [target]'s is analysed with where no source set says. Outside a Gradle build, [sourceDirectory],
     * the host's. In a Gradle build whose model does not name the file's source set (not read yet, or Gradle could not read
     * it), the code of the file's own project as Gradle's layout lays it out: each `src/<set>/<language>` directory of the
     * project holding the file's `src`, else the file's own directory. Never the whole build: a large build's code as one
     * module does not fit in the IDE's memory, and its first analysis would not end.
     */
    private fun directoriesOf(target: Path, sourceDirectory: Path?): List<Path> {
        val directory = sourceDirectory?.toAbsolutePath()?.normalize()?.takeIf(target::startsWith) ?: return emptyList()
        ditto.ide.gradle.GradleBuilds.buildOf(target) ?: return listOf(directory)
        return projectSourceRoots(target) ?: listOfNotNull(target.parent)
    }

    /**
     * The source roots of the Gradle project [file] is in by Gradle's layout: `<project>/src/<set>/<language>` for each set
     * and language there, where [file] is under one; null where it is under none.
     */
    private fun projectSourceRoots(file: Path): List<Path>? {
        var at: Path? = file.parent
        while (at != null) {
            val set = at.parent
            val src = set?.parent
            if (src != null && src.fileName?.toString() == "src" && at.fileName.toString() in SOURCE_LANGUAGES) {
                val sets = runCatching { Files.list(src).use { list -> list.filter { it.isDirectory() }.sorted().toList() } }.getOrDefault(emptyList())
                return sets.flatMap { each -> SOURCE_LANGUAGES.map(each::resolve).filter { it.isDirectory() } }
            }
            at = at.parent
        }
        return null
    }

    /** The language directories of a Gradle source set whose code a Kotlin file is analysed with. */
    private val SOURCE_LANGUAGES = listOf("kotlin", "java")

    /**
     * The directories of Java code [set]'s Kotlin is compiled with: its own and its friends' (in a Gradle build, Kotlin and
     * Java of one source set are compiled together), and the projects' it uses, whose classes it compiles against: the
     * code directories of each that exist, of which the compiler reads the Java alone.
     */
    private fun javaSources(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): List<java.io.File> {
        val sets = listOf(set) + (set.friends + set.sees).mapNotNull { id -> model?.sourceSets?.firstOrNull { it.id == id } }
        return (sets.flatMap { it.roots }.map(::File) + sets.flatMap(::javaBeside).map(Path::toFile)).distinct().filter { it.isDirectory }
    }

    /** Whether multiplatform code is among what [set]'s code is analysed with: its own, its friends' or its projects'. */
    private fun multiplatform(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): Boolean =
        set.multiplatform || model?.sourceSets.orEmpty().any { it.multiplatform && (it.id in set.sees || it.id in set.friends) }

    /**
     * The module's sources under [root]: its Kotlin and dialects' files, but those in directories under it that tools make (`build`,
     * `.gradle`, ...), which hold copies and outputs, not the module's code; a source set's root may itself be one
     * (generated sources).
     */
    private fun sourceFiles(root: Path): List<Path> {
        if (!root.isDirectory()) return emptyList()
        val found = ArrayList<Path>()
        Files.walkFileTree(root, object : java.nio.file.SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: java.nio.file.attribute.BasicFileAttributes) =
                if (dir != root && ditto.ide.gradle.BuildFiles.isMade(dir.fileName.toString())) java.nio.file.FileVisitResult.SKIP_SUBTREE else java.nio.file.FileVisitResult.CONTINUE
            override fun visitFile(file: Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                if (attrs.isRegularFile && colours(file)) found.add(file)
                return java.nio.file.FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: java.io.IOException) = java.nio.file.FileVisitResult.CONTINUE
        })
        return found
    }

    /** How many of a failed analysis' frames [problemsOf] gives. */
    private const val FAILURE_FRAMES = 16

    /** Whether [file] is one of the sources it colours: a module's Kotlin or a file of a dialect of declarations. */
    fun colours(file: Path): Boolean = file.extension.lowercase().let { it == "kt" || it in KotlinDialects.declarationExtensions }

    /**
     * Whether [file]'s Gradle build has no model yet and Gradle is to read it: it was analysed without the build's
     * libraries, so each name it takes from them reads as unresolved, which is no problem of its code. Its problems
     * wait for the model, with which it is analysed again. Where Gradle could not read the build, the code is analysed
     * as without one, its problems shown (the build's failure is shown beside them, IdeLayer). Its problems wait too
     * while Gradle makes files a task of its build makes that its code is compiled against.
     */
    private fun awaitsModel(file: Path): Boolean {
        if (!ditto.ide.gradle.GradleBuilds.reads) return false
        // Compiled against files its build's tasks are making (generated classes, a cinterop's klib): it waits for them.
        if (ditto.ide.gradle.GradleBuilds.madeFor(file)?.first == true) return true
        val build = ditto.ide.gradle.GradleBuilds.unreadBuildOf(file) ?: return false
        return build.failure == null
    }

    /** The marks and problems for [file] holding [text]. Runs on the analysis thread. */
    private fun colour(document: Long, file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>, stop: () -> Boolean = { false }): Colouring {
        val started = System.nanoTime()
        release?.cancel(false)
        val target = file.toAbsolutePath().normalize()
        val read = ditto.ide.gradle.GradleBuilds.readOf(target)
        // Before the analysis asks for them: a change in between is noticed as one.
        val arguments = hostArgumentsOf(target)
        val given = givenTo(target)
        val pluginsLeftOut = CompilerPlugins.leftOutCount
        val (sources, sourcePaths) = moduleSources(target, sourceDirectory, open)
        val environment = libraries(target, sources)
        val analysis = analysisFor(environment)
        // A library's source, read only, is none of the module's: its dialects' code is not checked.
        val resolved = try {
            analysis.analyse(KotlinAnalysis.Source(target.fileName.toString(), text), sources, checkDialects = !LibrarySources.isLibrarySource(target), incremental = true, stop = stop)
        } catch (failure: Throwable) {
            if (!analysis.leaveOutFailed(failure)) throw failure
            return colour(document, file, text, sourceDirectory, open, stop)
        } ?: error("the compiler gave no tree for ${target.fileName}")
        // Of a build known by its text alone, what no library can make right is said; all is, of a file the host itself compiles.
        val unread = ditto.ide.gradle.GradleBuilds.unreadOf(target)?.takeIf { arguments.isEmpty() }?.also { KotlinUnread.leaveOut(resolved, it) }
        val awaits = awaitsModel(target)
        val waits = awaits && unread == null
        // Nor is a library's source the person's to change.
        val unused = if (waits || LibrarySources.isLibrarySource(target)) emptyList() else resolved.unusedImports
        val lines = KotlinColours.byLine(text, KotlinColours.marks(resolved, unused = unused, problems = { !waits }))
        val problems = if (waits) emptyList() else resolved.diagnostics.filter { it.severity != org.jetbrains.kotlin.diagnostics.Severity.INFO }.flatMap { diagnostic ->
            diagnostic.ranges.map { Problem(it.startOffset, it.endOffset, diagnostic.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR, diagnostic.message, KotlinColours.diagnosticKey(diagnostic)) }
        } + unused.map { Problem(it.textRange.startOffset, it.textRange.endOffset, false, KotlinUnusedImports.MESSAGE, KotlinColours.UNUSED_IMPORT) }
        kept[document] = Kept(text, resolved, resolved.others.zip(sourcePaths).toMap(), analysis)
        latest[target] = analysis
        freeLeft()
        lastMillis = (System.nanoTime() - started) / 1_000_000
        // Read here, off the interface's thread, with the rest of the analysis, so drawing only draws.
        val hints = KotlinParameterHints.all(resolved)
        // In the analysis, which a closing IDE may not wait past. Not while its build's model is awaited or text is unsaved:
        // check disk match before computing calm error-free marks so unsaved keystrokes skip the extra full-file mark pass.
        if (!awaits && fileText(target) == text) runCatching {
            val errors = resolved.diagnostics.any { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }
            val calm = if (!errors) lines else KotlinColours.byLine(text, KotlinColours.marks(resolved, unused = unused, problems = { it.severity != org.jetbrains.kotlin.diagnostics.Severity.ERROR }))
            keep(target, text) { kept -> KotlinStored(KotlinLines(calm), hints.map { KotlinHint(it.offset, it.text) }, kept?.counts) }
        }
        return Colouring(lines, problems, hints, read, arguments, given, pluginsLeftOut)
    }

    /** What is kept of [target] as [text]; null where nothing is of that text. On any thread. */
    internal fun storedNow(target: Path, text: String): KotlinStored? = storeOf(target, text)?.let { (at, key) -> StoredMarks.read(at, key) }

    /**
     * Keeps what [target]'s [text] was analysed as beside its project ([StoredMarks]), as [change] makes it of what is kept
     * of the same text already: only where the text is what its file holds, as a file opened again is read from it.
     */
    private fun keep(target: Path, text: String, change: (KotlinStored?) -> KotlinStored?) {
        if (fileText(target) != text) return
        val (at, key) = storeOf(target, text) ?: return
        val kept = StoredMarks.read(at, key)
        val now = change(kept) ?: return
        if (kept == null || !same(kept, now)) StoredMarks.write(at, key, now)
        keptIn(target)?.let { StoredMarks.lastIs(it, target) }
    }

    private fun same(a: KotlinStored, b: KotlinStored): Boolean {
        fun lines(of: KotlinStored) = of.lines.lines.map { it?.asList() }
        fun hints(of: KotlinStored) = of.hints.map { it.offset to it.text }
        fun counts(of: KotlinStored) = of.counts?.map { Triple(it.start, it.name, it.count) }
        return counts(a) == counts(b) && hints(a) == hints(b) && lines(a) == lines(b)
    }

    /**
     * Where what is kept of [target] is, in its project ([keptIn]), and its key for [text]; null for a file of no project,
     * which gets no directory made beside it, or a carried library's source.
     */
    private fun storeOf(target: Path, text: String): Pair<Path, ByteArray>? {
        if (LibrarySources.isLibrarySource(target)) return null
        val root = keptIn(target) ?: return null
        return StoredMarks.fileOf(root, target) to StoredMarks.key(target, text)
    }

    /**
     * The directory of the project a file is in, beside which its marks are kept ([StoredMarks]): its Gradle build's root.
     * Null for a file of none (one opened alone, from a downloads directory), whose marks are not kept.
     */
    @Volatile
    internal var keptIn: (Path) -> Path? = { ditto.ide.gradle.GradleBuilds.rootOf(it) }

    /** What the file at [path] holds, or the source a program gives there ([ditto.ide.GivenSources]); null where neither is. */
    private fun fileText(path: Path): String? {
        if (ditto.ide.GivenSources.any) ditto.ide.GivenSources.text(path.filePath)?.let { return it }
        val modified = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrNull() ?: return null
        read[path]?.let { (stamp, text) -> if (stamp == modified) return text }
        // As an open document reads it: in its own encoding, without a byte order mark, with `\n` line ends.
        val text = runCatching { ditto.ide.CodeDocuments.decode(Files.readAllBytes(path))?.text?.let(ditto.ide.CodeDocuments::lines) }.getOrNull() ?: return null
        read[path] = modified to text
        return text
    }
}
