package ditto.ide.code.kotlin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.future.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeEditor
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import toolkit.text.loc

/**
 * Makes the analysis' thread, at normal priority, as every Java thread must be: a safepoint or handshake waits for each
 * thread, and one at the lowest priority, passed over while the machine was busy as it started, held the interface
 * for 2.5 s as a code view opened. Set, not taken from the thread that starts it.
 */
internal val analysisThreads = java.util.concurrent.ThreadFactory { task ->
    Thread(task, "ditto Kotlin analysis").apply {
        isDaemon = true
        priority = Thread.NORM_PRIORITY
    }
}

/**
 * IntelliJ's Kotlin colours for open files, worked out off the interface's thread: after typing pauses for [PAUSE_MILLIS]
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
        System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib(-jdk\d+)?-\d.*\.jar""")) }
    }

    /**
     * Whether a Gradle source set's code is analysed against [classpath] too, ahead of what its build gives: on in the
     * editor, which compiles game code against the engine's runtime itself. Off, the build's classpath alone, as Gradle
     * compiles it.
     */
    @Volatile
    var hostUnderBuild = false

    /** What a file is analysed against: its libraries, and for a Gradle build script, the Kotlin DSL's imports. */
    private data class Environment(
        val classpath: List<java.io.File>, val gradleScripts: List<String>? = null, val multiplatform: Boolean = false, val javaSources: List<java.io.File> = emptyList(),
        val compilerPlugins: List<String> = emptyList(),
        /** What the analysed code compiles against, where [classpath] also holds its modules' own libraries. */
        val moduleClasspath: List<java.io.File>? = null,
        /** What the code is compiled for: the JVM, else a Kotlin/Native target or wasm, whose [classpath] is klibs. */
        val platform: ditto.ide.gradle.GradleModel.Platform = ditto.ide.gradle.GradleModel.Platform.JVM,
        /** The opt-in requirements the code is compiled with. */
        val optIns: List<String> = emptyList(),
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
     * [KotlinDialect]'s library where its files are among them, or its project uses it.
     */
    private fun libraries(file: Path, sources: List<KotlinAnalysis.Source>): Environment {
        ditto.ide.gradle.GradleBuilds.scriptOf(file)?.let { script -> return Environment(script.classpath.map { java.io.File(it) }, script.imports) }
        val set = sourceSetOf(file)
        val model = set?.let { ditto.ide.gradle.GradleBuilds.modelOf(file) }
        val platform = set?.platform ?: ditto.ide.gradle.GradleModel.Platform.JVM
        // The editor's own classes are JVM classes: klib code is not read against them.
        val host = if ((set == null || hostUnderBuild) && platform.jvm) classpath().map { it.toAbsolutePath().normalize().toFile() } else emptyList()
        // Friends' code read as the set's own is read with what it is compiled against too (main's `compileOnly` libraries).
        val friends = if (set != null && mergesFriends(set, model)) set.friendsClasspath else emptyList()
        // Files another build makes (an included build's classes) are read from its sources (gradleModules), not as built.
        val elsewhere = set?.let { producedElsewhere(it, model).keys }.orEmpty()
        val built = host + (set?.classpath.orEmpty().filter { it !in elsewhere } + friends).map { java.io.File(it) }
        // A dialect's library where the project uses it, or has its files; a carried library's source is read against its library.
        val dialects = if (!platform.jvm) emptyList() else KotlinDialects.all.filter { dialect ->
            KotlinDialects.of(file.fileName.toString()) === dialect || sources.any { KotlinDialects.of(it.name) === dialect } ||
                LibrarySources.isLibrarySource(file) || dialect.usedBy(file)
        }
        val own = (built + dialects.flatMap { dialect -> dialect.library.map { it.absoluteFile.normalize() } }).distinct()
        // The projects it uses are read with their libraries too, which its own code does not see (KotlinAnalysis.Module.classpath).
        val modules = sources.mapNotNull { it.module?.classpath }.flatten().map { it.absoluteFile.normalize() }.distinct()
        val all = (own + modules).distinct()
        return Environment(all, moduleClasspath = own.takeIf { all.size > it.size }, multiplatform = set != null && multiplatform(set, model), javaSources = set?.let { javaSources(it, model) }.orEmpty(), compilerPlugins = set?.compilerPlugins.orEmpty(), platform = platform, optIns = set?.optIns.orEmpty(), made = ditto.ide.gradle.GradleBuilds.madeFor(file)?.second ?: 0, scripts = platform.jvm && ScriptTemplates.isScript(file.fileName.toString()))
    }

    /**
     * Makes ready, on the analysis' thread, what [file] is analysed with: the compiler's environment and its libraries'
     * sessions, which take two seconds of a cold start (docs/ide-performance.md), made as the window opens rather than
     * after it has drawn the file. Where no editor comes to follow a file, released as [follow] releases what it used:
     * a follow starting after it cancels that, as its first task on the analysis' thread comes after this one's. On the
     * interface's thread, as [follow] counts what it follows there.
     */
    fun prepare(file: Path, sourceDirectory: Path?) {
        val alone = following == 0
        // Its kept marks, looked up beside the compiler's making, so its editor has them for its first frame.
        val prepared = file.toAbsolutePath().normalize()
        early = prepared to java.util.concurrent.CompletableFuture.supplyAsync({
            runCatching { fromDisk(prepared)?.let { text -> Early(text, sourceDirectory, storedMarks(prepared, text, sourceDirectory, emptyMap())) } }.getOrNull()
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

    /** Frees the compiler's environments and what was kept of their analyses. On the analysis thread. */
    private fun releaseAll() {
        kept.clear()
        KotlinOccurrences.forget()
        analyses.values.forEach(KotlinAnalysis::close)
        analyses.clear()
        stamps.clear()
        read.clear()
    }

    /** The analysis over what [file] is analysed against, made the first time one is needed. */
    private fun analysisFor(file: Path, sources: List<KotlinAnalysis.Source>): KotlinAnalysis = analysisFor(libraries(file, sources))

    /** The analysis over [environment], made the first time one is needed. */
    private fun analysisFor(environment: Environment): KotlinAnalysis = environment.let { environment ->
        analyses.getOrPut(environment) {
            // What it reads its libraries and Java from as it is made, which its marks are kept under ([StoredMarks]).
            stamps[environment] = stampsOf(environment)
            // A multiplatform source set's code is compiled as part of a multiplatform project: `expect` and `actual` are its.
            val features = if (environment.multiplatform) setOf(org.jetbrains.kotlin.config.LanguageFeature.MultiPlatformProjects) else emptySet()
            KotlinAnalysis(environment.classpath, features, environment.gradleScripts, environment.javaSources, environment.compilerPlugins, environment.moduleClasspath, environment.platform, environment.optIns, environment.scripts)
        }.also { used ->
            // The modules the others keep are freed: those of one source set's projects can be hundreds of megabytes.
            for (analysis in analyses.values) if (analysis !== used) analysis.releaseModules()
        }
    }

    /** How long typing pauses before an analysis, in milliseconds (IntelliJ's `AUTOREPARSE_DELAY`). */
    const val PAUSE_MILLIS = 300L

    /** How long the environment is kept once no Kotlin file is open, in seconds. */
    const val RELEASE_SECONDS = 60L

    private val executor = Executors.newSingleThreadScheduledExecutor(analysisThreads)
    private val dispatcher = executor.asCoroutineDispatcher()

    // Made on the analysis thread the first time it is needed, and freed there once no file follows it for a while.
    // One for each classpath files are analysed against (with a dialect's library and without, each Gradle source set's
    // and build scripts'), the [MOST_ENVIRONMENTS] last used: the one used longest ago is freed with what was kept of it.
    private val analyses = object : LinkedHashMap<Environment, KotlinAnalysis>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Environment, KotlinAnalysis>): Boolean {
            if (size <= MOST_ENVIRONMENTS) return false
            val freed = eldest.value
            stamps.remove(eldest.key)
            kept.values.removeIf { it.analysis === freed }
            KotlinOccurrences.forget()
                freed.close()
            return true
        }
    }

    /** How many compiler environments are kept at once: each holds its libraries' sessions, tens of megabytes. */
    private const val MOST_ENVIRONMENTS = 4

    /**
     * Where [symbol], a declaration of a library [current] was analysed against, is in its source: a carried library's,
     * or a jar's as IntelliJ attaches it ([JarSources]), fetched from the build's repositories only where [fetch].
     */
    private fun libraryDeclaration(current: Kept, symbol: org.jetbrains.kotlin.fir.symbols.FirBasedSymbol<*>, fetch: Boolean): Pair<Path, org.jetbrains.kotlin.psi.KtDeclaration>? =
        current.analysis.librarySources.declaration(symbol, fetch)
    private var release: ScheduledFuture<*>? = null

    // How many open editors are coloured (touched on the interface's thread only).
    private var following = 0

    // The module's files read from disk, by path, with when they were read, so unchanged files are not read again.
    // Read off the analysis thread too, by the stored marks' look-up ([storedMarks]).
    private val read = java.util.concurrent.ConcurrentHashMap<Path, Pair<Long, String>>()

    /** A file's kept marks ([StoredMarks]) looked up as it is made ready ([prepare]), for [text] as its file held it. */
    private class Early(val text: String, val sourceDirectory: Path?, val lines: List<IntArray?>?)

    // The file made ready last and its kept marks' look-up, taken by the first editor to follow it with nothing else open.
    @Volatile
    private var early: Pair<Path, java.util.concurrent.CompletableFuture<Early?>>? = null

    // The stamps of what each analysis in [analyses] read its libraries and Java from as it was made ([StoredMarks.stamps]).
    // On the analysis thread.
    private val stamps = HashMap<Environment, ByteArray>()

    // The key each file's marks were last kept under ([StoredMarks]), so marks kept already are not written again.
    // On the analysis thread.
    private val keptKeys = HashMap<Path, ByteArray>()

    /** Counts edits to any open Kotlin file, so every open one is analysed again after an edit to one. */
    private var edits by mutableLongStateOf(0)

    /** Each followed editor's last analysis: the text it read, the analysis, and the path of each other source's tree. */
    private class Kept(val text: String, val resolved: KotlinAnalysis.Resolved, val paths: Map<org.jetbrains.kotlin.psi.KtFile, Path>, val analysis: KotlinAnalysis)

    // Touched on the analysis thread only.
    private val kept = java.util.WeakHashMap<CodeEditor, Kept>()

    /** A compiler's error or warning: from [start] to [end] of the text analysed, painted with [key] where coloured by keys. */
    class Problem(val start: Int, val end: Int, val error: Boolean, val message: String, val key: ditto.ide.code.HighlightKey? = null, val name: String = "")

    /** A parameter's name to draw before the argument at [offset] of the text analysed. */
    class ParameterHint(val offset: Int, val text: String)

    /** What an analysis gives an editor: its marks by line, and its problems. */
    private class Colouring(
        val lines: List<IntArray?>, val problems: List<Problem>, val hints: List<KotlinParameterHints.Hint> = emptyList(),
        /** What was read of the file's build as it was analysed ([ditto.ide.gradle.GradleBuilds.readOf]). */
        val read: Pair<ditto.ide.gradle.GradleModel?, String?>? = null,
    )

    /** For each file an editor follows, what was read of its build as its last given analysis was made. */
    private val givenReads = java.util.concurrent.ConcurrentHashMap<Path, java.util.Optional<Pair<ditto.ide.gradle.GradleModel?, String?>>>()

    /**
     * Whether the analysis last given to [file]'s editor was made with what is read of its build now: its model, or its
     * failure. False before any is given. For checks that look at a file once its build is read, as the smoke test does.
     */
    fun givenWithBuildAsRead(file: Path): Boolean {
        val target = file.toAbsolutePath().normalize()
        return givenReads[target] == java.util.Optional.ofNullable(ditto.ide.gradle.GradleBuilds.readOf(target))
    }

    /** Where a declaration is: its file and its offset there. */
    class Location(val file: Path, val offset: Int)

    /** How many colourings wait for the analysis' thread: usages being counted stop for them. */
    private val colouringWaits = java.util.concurrent.atomic.AtomicInteger()

    /** Counts the analyses whose marks were given, so what reads the last analysis knows to look again. */
    var analysed by mutableLongStateOf(0)
        private set

    /** Counts the analyses that ended, whether their marks were given or they threw. */
    var ended by mutableLongStateOf(0)
        private set

    /** Counts the stored marks given ([StoredMarks]) ahead of an analysis, for measures. */
    var storedGiven by mutableLongStateOf(0)
        private set

    /** How long the last analysis took, in milliseconds, for measures. */
    @Volatile
    var lastMillis = 0L
        private set

    /**
     * Colours [editor]'s text, the file [file] among the Kotlin sources under [sourceDirectory], until cancelled.
     * [open] gives the texts of the module's files open in editors, which stand for what their files hold. [failed] is
     * told, on the caller's thread, of an analysis that threw, which leaves the colours as they were.
     */
    suspend fun follow(
        editor: CodeEditor, file: Path, sourceDirectory: Path?, open: () -> Map<Path, String>, failed: (Throwable) -> Unit,
        problems: (List<Problem>) -> Unit = {},
        /** Told of the parameter-name hints, as offsets of the text analysed, with each analysis. */
        hints: (List<ParameterHint>) -> Unit = {},
    ) {
        following++
        executor.execute { release?.cancel(false) }
        var seenRevision = editor.revision
        val openedEdits = edits
        // The last analysis' marks given, and the text's revision they are of.
        var givenLines: List<IntArray?>? = null
        var givenRevision = -1L
        try { kotlinx.coroutines.coroutineScope {
            // The marks kept of this text with these inputs ([StoredMarks]), shown until the analysis below gives its own:
            // read off the analysis thread, which a start spends seconds on that analysis. Looked up already where the
            // file was made ready with nothing else open, they are given before this returns, for the view's first frame.
            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                val revision = editor.revision
                val text = editor.text
                val opened = open()
                val target = file.toAbsolutePath().normalize()
                val prepared = early?.takeIf { (path, _) -> path == target && opened.keys.all { it.toAbsolutePath().normalize() == target } }?.second
                if (prepared != null) early = null
                val looked = prepared?.await()?.takeIf { it.text == text && it.sourceDirectory == sourceDirectory }
                val stored = if (looked != null) looked.lines
                else withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { storedMarks(file, text, sourceDirectory, opened) }.getOrNull() }
                if (stored != null && givenLines == null && editor.revision == revision) {
                    givenLines = stored
                    givenRevision = revision
                    editor.mark(stored)
                    storedGiven++
                }
            }
            // A change of theme alone analyses nothing: where the text is now coloured by keys, the last analysis' marks
            // are given again (an analysis is the same under every theme; only its marks show or not).
            launch {
                snapshotFlow {
                    // Read for colouredByKeys, which is not state itself: it changes only with the style.
                    editor.styleRevision
                    editor.colouredByKeys
                }.collect { byKeys ->
                    val lines = givenLines
                    if (byKeys && lines != null && givenRevision == editor.revision) editor.mark(lines)
                }
            }
            // GradleBuilds made, with its state, before the flow takes its first snapshot: made first by the analysis
            // thread after that snapshot was taken, its state was newer than the snapshot, which then failed to read it
            // (TEST-27).
            val gradle = ditto.ide.gradle.GradleBuilds
            snapshotFlow { editor.revision to gradle.revision }
                // Its own build's model read anew, or its read failing, may change what the file is analysed with;
                // another build's does not. Found off the interface's thread, as finding a build's root reads directories.
                .map { (revision, _) -> revision to withContext(kotlinx.coroutines.Dispatchers.IO) { gradle.readOf(file) } }
                .distinctUntilChanged()
                .collectLatest { (revision, _) ->
                    if (revision != seenRevision) {
                        seenRevision = revision
                        edits++
                    }
                    // Analysed under every theme, for its problems; the marks show only where the text is coloured by keys.
                    // After an edit, once typing pauses; a file just opened, at once, as IntelliJ's daemon starts on it.
                    if (edits != openedEdits) delay(PAUSE_MILLIS)
                    val text = editor.text
                    val opened = open()
                    // Usages being counted give way to it ([usageCounts]).
                    colouringWaits.incrementAndGet()
                    var started = false
                    val result = try {
                        withContext(dispatcher) {
                            started = true
                            colouringWaits.decrementAndGet()
                            // Stopped where its text or build changed meanwhile: the next analysis waits for none.
                            runCatching { colour(editor, file, text, sourceDirectory, opened, stop = { !isActive }) }
                        }
                    } finally {
                        // Cancelled before it ran, it waits no longer.
                        if (!started) colouringWaits.decrementAndGet()
                    }
                    ended++
                    result.onFailure(failed)
                    val colouring = result.getOrNull() ?: return@collectLatest
                    if (editor.revision == revision) {
                        givenLines = colouring.lines
                        givenRevision = revision
                        editor.mark(colouring.lines)
                        problems(colouring.problems)
                        hints(colouring.hints.map { ParameterHint(it.offset, it.text) })
                        givenReads[file.toAbsolutePath().normalize()] = java.util.Optional.ofNullable(colouring.read)
                        analysed++
                    }
                }
        } } finally {
            if (--following == 0) executor.execute {
                release = executor.schedule(::releaseAll, RELEASE_SECONDS, TimeUnit.SECONDS)
            }
        }
    }

    /**
     * Where the name at [offset] of [editor]'s text, [text], was declared, analysing the text again where it changed
     * since: in the module's sources, or a carried library's ([LibrarySources]); where a [KotlinDialect] says the name
     * goes beyond Kotlin (a binding to code in another language), where it says. Null where it refers to nothing found.
     */
    suspend fun definition(editor: CodeEditor, file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): Location? =
        withContext(dispatcher) {
            val current = kept[editor]?.takeIf { it.text == text } ?: run {
                colour(editor, file, text, sourceDirectory, open)
                kept[editor]
            } ?: return@withContext null
            definitionIn(current, file, offset, fetch = true)
        }

    /**
     * Whether the name at [offset] of [editor]'s text, [text], has a definition to go to, from the last analysis of that
     * text alone (none is made for it): false where that analysis was of other text. For the link Ctrl shows.
     */
    suspend fun hasDefinition(editor: CodeEditor, file: Path, text: String, offset: Int): Boolean = withContext(dispatcher) {
        val current = kept[editor]?.takeIf { it.text == text } ?: return@withContext false
        runCatching { definitionIn(current, file, offset, fetch = false) }.getOrNull() != null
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
     * The documentation of what the name at [offset] of [editor]'s text, [text], stands for, from the last analysis of
     * that text ([KotlinDocumentation]); null where that analysis was of other text, or the name has no declaration
     * in the module's sources or a carried library's.
     */
    suspend fun documentation(editor: CodeEditor, text: String, offset: Int): String? = withContext(dispatcher) {
        val current = kept[editor]?.takeIf { it.text == text } ?: return@withContext null
        val symbol = KotlinColours.symbolAt(current.resolved, offset) ?: return@withContext null
        val own = (symbol.source as? org.jetbrains.kotlin.KtPsiSourceElement)?.psi as? org.jetbrains.kotlin.psi.KtDeclaration
        // A module source's tree is named as its file is.
        val (name, declaration) = if (own != null) own.containingFile.name to own else {
            val (path, found) = libraryDeclaration(current, symbol, fetch = false) ?: return@withContext null
            path.fileName.toString() to found
        }
        KotlinDocumentation.of(declaration, symbol, name, (declaration.containingFile as? org.jetbrains.kotlin.psi.KtFile)?.packageFqName?.asString().orEmpty())
    }

    /**
     * The completion offers for the word typed before [offset] of [text] ([prefix], from [wordStart]): the text is
     * analysed with [KotlinCompletions.PLACEHOLDER] in the word's place, as IntelliJ completes.
     */
    suspend fun complete(file: Path, text: String, wordStart: Int, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): List<KotlinCompletions.Offer> =
        withContext(dispatcher) {
            val placed = text.substring(0, wordStart) + KotlinCompletions.PLACEHOLDER + text.substring(offset)
            val target = file.toAbsolutePath().normalize()
            val sources = moduleSources(target, sourceDirectory, open).first
            // Resolved only: what is offered comes from the resolution, and no diagnostic of the placeholder's text shows.
            val resolved = analysisFor(target, sources).analyse(KotlinAnalysis.Source(target.fileName.toString(), placed), sources, checks = false)
                ?: return@withContext emptyList()
            KotlinCompletions.at(resolved, wordStart, text.substring(wordStart, offset))
        }

    /**
     * The uses in [editor]'s text, [text], of what the name at [offset] stands for, from the last analysis: null where
     * that analysis was not of this text, or the caret is on no such name.
     */
    suspend fun occurrences(editor: CodeEditor, text: String, offset: Int): List<KotlinOccurrences.Occurrence>? =
        withContext(dispatcher) { kept[editor]?.takeIf { it.text == text }?.let { KotlinOccurrences.at(it.resolved, offset) } }

    /**
     * The Alt+Enter actions for the caret at [offset] of [editor]'s text, [text], from the last analysis; where that was
     * of other text and [file] is given, the text is analysed first (with the module's sources under [sourceDirectory],
     * [open] standing for the files open in editors). Null where there is no analysis of the text.
     */
    suspend fun intentions(
        editor: CodeEditor, text: String, offset: Int, file: Path? = null, sourceDirectory: Path? = null, open: Map<Path, String> = emptyMap(),
    ): List<KotlinIntentions.Action>? = withContext(dispatcher) {
        val current = kept[editor]?.takeIf { it.text == text } ?: if (file != null) {
            colour(editor, file, text, sourceDirectory, open)
            kept[editor]
        } else null
        current?.let { KotlinIntentions.at(it.resolved, offset) }
    }

    /** [action]'s edits, worked out on the analysis' thread, as its tree is read there. */
    suspend fun change(action: KotlinIntentions.Action): KotlinIntentions.Change = withContext(dispatcher) { action.change() }

    /** What making a component came to: the [written] edits to make, or [why] it cannot be made of that. */
    class Extracted(val written: InterfaceEdits.Written?, val why: String?)

    /**
     * Makes a component named [name] of the call written as the [length] characters from [start] of [file]'s
     * [text] ([InterfaceExtract]), analysed with the module's sources under [sourceDirectory], [open] standing for
     * the files open in editors. The text the edits make is analysed too: where it has an error the text had not,
     * as when the call reads what only its surroundings can, nothing is to be written and the error says why.
     */
    suspend fun extractComponent(file: Path, text: String, start: Int, length: Int, name: String, sourceDirectory: Path?, open: Map<Path, String>): Extracted =
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val analysis = analysisFor(target, others)
            val source = target.fileName.toString()
            val before = analysis.analyse(KotlinAnalysis.Source(source, text), others, checkDialects = false) ?: return@withContext Extracted(null, "the code could not be read")
            val written = InterfaceExtract.extract(before, start, length, name) ?: return@withContext Extracted(null, "no call is written there")
            val after = analysis.analyse(KotlinAnalysis.Source(source, KotlinIntentions.apply(text, written.change)), others, checkDialects = false)
                ?: return@withContext Extracted(null, "the code it makes could not be read")
            InterfaceExtract.broken(before, after)?.let { Extracted(null, it) } ?: Extracted(written, null)
        }

    /** A place a variable can be declared in: the code it [ranges] over, named by its first line ([label]), the [occurrences] there, and the names a destructuring declaration would take, where one can. */
    class IntroduceScope(val ranges: IntRange, val label: String, val occurrences: List<IntRange>, val destructuring: List<String>?)

    /** An expression that can be introduced as a variable: its [range], its text shortened to one line ([label]), where it can be declared, innermost first. */
    class IntroduceCandidate(val range: IntRange, val label: String, val scopes: List<IntroduceScope>)

    /** What can be introduced at a selection: the expressions, innermost first (one where something was selected), or [why] nothing can. */
    class IntroduceCandidates(val candidates: List<IntroduceCandidate>, val why: String?)

    /**
     * What can be introduced as a variable from [start] to [end] of [file] holding [text] ([KotlinIntroduceVariable]),
     * or, where they are one, each expression round the caret there, innermost first; analysed with the module's
     * sources as [extractComponent] is. Only ranges and text come back: the analysis stays on its thread.
     */
    suspend fun introduceCandidates(file: Path, text: String, start: Int, end: Int, sourceDirectory: Path?, open: Map<Path, String>): IntroduceCandidates =
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false)
                ?: return@withContext IntroduceCandidates(emptyList(), "the code could not be read")
            val ranges = if (start == end) KotlinExtractFunction.atCaret(resolved, start) else listOf(start until end)
            var why: String? = if (ranges.isEmpty()) KotlinIntroduceVariable.NO_EXPRESSION else null
            val candidates = ranges.mapNotNull { range ->
                val found = KotlinIntroduceVariable.find(resolved, range.first, range.last + 1)
                val chosen = found.target ?: run { why = why ?: found.why; return@mapNotNull null }
                IntroduceCandidate(chosen.range, shortText(text, chosen.range), chosen.scopes.map { scope ->
                    IntroduceScope(scope.container, scopeLabel(text, scope.container, target), scope.occurrences, scope.destructuring)
                })
            }
            IntroduceCandidates(candidates, if (candidates.isEmpty()) why ?: KotlinIntroduceVariable.NO_EXPRESSION else null)
        }

    /** The variable [introduced], or [why] it could not be; [caret] is where the change leaves the caret, as line and column of the text it makes. */
    class IntroducedVariable(val introduced: KotlinIntroduceVariable.Introduced?, val why: String?, val caret: ditto.ide.code.Place? = null)

    /**
     * Introduces the expression at [range] of [file] holding [text] as a variable declared in its [scope]th place
     * ([introduceCandidates]), as [options] say; the text it makes is analysed too, for the types it needs written
     * ([KotlinIntroduceVariable.completed]) and for errors: where it has one the text had not, nothing is introduced
     * and the error says why.
     */
    suspend fun introduceVariable(
        file: Path, text: String, range: IntRange, scope: Int, options: KotlinIntroduceVariable.Options, sourceDirectory: Path?, open: Map<Path, String>,
    ): IntroducedVariable = withContext(dispatcher) {
        when (val made = made(file, text, range, scope, options, null, sourceDirectory, open, check = true)) {
            is Made.Not -> IntroducedVariable(null, made.why)
            is Made.Done -> IntroducedVariable(made.introduced, null, placeIn(made.text, made.introduced.caret))
        }
    }

    /**
     * The declaration's type written out, or taken away (IntelliJ's "Specify type explicitly" while the name is typed):
     * the edit [before] the declared name (the imports the type needs) and the one [after] it (`: Type`, and the type
     * arguments a call no longer needs or needs again), each as it changes the text as it now is, the [after] one at
     * offsets from the name's end; [back] undoes it. [written] says whether the text as it now is has the type.
     */
    class TypeWriting(val written: Boolean, val before: Shift?, val after: Shift?, val back: TypeWriting?)

    /** Text from [start] to [end] that reads [old], put as [text]. */
    class Shift(val start: Int, val end: Int, val old: String, val text: String)

    /**
     * How the variable [introduced] (by [introduceVariable], making [made]) is written with its type the other way
     * round from [options]': null where that changes nothing, or where the type must stay written (the value's would not
     * be inferred alone). Worked out off the interface's thread.
     */
    suspend fun introducedTypeWriting(
        file: Path, text: String, range: IntRange, scope: Int, options: KotlinIntroduceVariable.Options, introduced: KotlinIntroduceVariable.Introduced,
        sourceDirectory: Path?, open: Map<Path, String>,
    ): TypeWriting? = withContext(dispatcher) {
        if (introduced.names.size != 1 || introduced.declared.isEmpty()) return@withContext null
        val name = introduced.names.single()
        val madeText = KotlinIntentions.apply(text, introduced.change)
        val flipped = KotlinIntroduceVariable.Options(options.all, options.isVar, !options.explicitType, options.destructure)
        val other = made(file, text, range, scope, flipped, name, sourceDirectory, open, check = false) as? Made.Done ?: return@withContext null
        val without = if (options.explicitType) other else Made.Done(introduced, madeText)
        // Where the type must be written, it is in both.
        if (without.text.startsWith(":", without.introduced.declared.last + 1)) return@withContext null
        fun firstUse(made: KotlinIntroduceVariable.Introduced) = made.uses.minOfOrNull { it.first } ?: Int.MAX_VALUE
        fun shifts(from: String, fromMade: KotlinIntroduceVariable.Introduced, to: String, toMade: KotlinIntroduceVariable.Introduced): Pair<Shift?, Shift?>? {
            val before = difference(from, 0, fromMade.declared.first, to, 0, toMade.declared.first, 0)
            val nameEnd = fromMade.declared.last + 1
            val after = difference(from, nameEnd, from.length, to, toMade.declared.last + 1, to.length, nameEnd)
            // The uses, whose name is typed, stay as they are.
            if (after != null && nameEnd + after.end > firstUse(fromMade)) return null
            return before to after
        }
        val there = shifts(madeText, introduced, other.text, other.introduced) ?: return@withContext null
        val back = shifts(other.text, other.introduced, madeText, introduced) ?: return@withContext null
        if (there.first == null && there.second == null) return@withContext null
        TypeWriting(options.explicitType, there.first, there.second, TypeWriting(!options.explicitType, back.first, back.second, null))
    }

    /** The one edit that makes [from]'s [fromStart] to [fromEnd] read as [to]'s [toStart] to [toEnd], at offsets less [base]; null where they read alike. */
    private fun difference(from: String, fromStart: Int, fromEnd: Int, to: String, toStart: Int, toEnd: Int, base: Int): Shift? {
        var head = 0
        val most = minOf(fromEnd - fromStart, toEnd - toStart)
        while (head < most && from[fromStart + head] == to[toStart + head]) head++
        var tail = 0
        while (tail < most - head && from[fromEnd - 1 - tail] == to[toEnd - 1 - tail]) tail++
        if (head == fromEnd - fromStart && head == toEnd - toStart) return null
        val start = fromStart + head
        val end = fromEnd - tail
        return Shift(start - base, end - base, from.substring(start, end), to.substring(toStart + head, toEnd - tail))
    }

    private sealed interface Made {
        class Done(val introduced: KotlinIntroduceVariable.Introduced, val text: String) : Made
        class Not(val why: String?) : Made
    }

    /** The variable introduced and the text it makes, its types completed; [check]ed for errors the text had not. */
    private fun made(
        file: Path, text: String, range: IntRange, scope: Int, options: KotlinIntroduceVariable.Options, name: String?, sourceDirectory: Path?, open: Map<Path, String>,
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
        val madeText = KotlinIntentions.apply(text, made.change)
        // Written out, the type needs nothing completed.
        if (options.explicitType && !check) return Made.Done(made, madeText)
        val after = analysis.analyse(KotlinAnalysis.Source(source, madeText), others, checkDialects = false) ?: return Made.Not("the code it makes could not be read")
        val completed = KotlinIntroduceVariable.completed(before, chosen, made, after, options)
        val completedText = if (completed === made) madeText else KotlinIntentions.apply(text, completed.change)
        if (!check) return Made.Done(completed, completedText)
        // The types completing it adds are checked as they stand.
        val checked = if (completed === made) after else analysis.analyse(KotlinAnalysis.Source(source, completedText), others, checkDialects = false)
            ?: return Made.Not("the code it makes could not be read")
        return InterfaceExtract.broken(before, checked)?.let { Made.Not(it) } ?: Made.Done(completed, completedText)
    }

    /** Code that can be extracted as a function: its [range], its text on one line ([label]), and where the function can go ([targets]), innermost first. */
    class ExtractCandidate(val range: IntRange, val label: String, val targets: List<String>)

    /** What can be extracted at a selection: the code, innermost first (one where something was selected), or [why] nothing can. */
    class ExtractCandidates(val candidates: List<ExtractCandidate>, val why: String?)

    /**
     * What can be extracted as a function from [start] to [end] of [file] holding [text] ([KotlinExtractFunction]),
     * or, where they are one, what the caret there offers ([KotlinExtractFunction.atCaret]); analysed as [introduceCandidates] is.
     */
    suspend fun extractCandidates(file: Path, text: String, start: Int, end: Int, sourceDirectory: Path?, open: Map<Path, String>): ExtractCandidates =
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false)
                ?: return@withContext ExtractCandidates(emptyList(), "the code could not be read")
            val ranges = if (start == end) KotlinExtractFunction.atCaret(resolved, start) else listOf(start until end)
            var why: String? = if (ranges.isEmpty()) KotlinExtractFunction.NO_EXPRESSION else null
            val candidates = ranges.mapNotNull { range ->
                val found = KotlinExtractFunction.find(resolved, range.first, range.last + 1)
                val selection = found.selection ?: run { why = why ?: found.why; return@mapNotNull null }
                ExtractCandidate(selection.range, shortText(text, selection.range), found.targets)
            }.distinctBy { it.range }
            ExtractCandidates(candidates, if (candidates.isEmpty()) why ?: KotlinExtractFunction.NO_EXPRESSION else null)
        }

    /**
     * The function [extracted], or [why] it could not be; [caret] is where the change leaves the caret, as line and
     * column of the text it makes; [conflicts] what it breaks, which the person sees before it is made.
     */
    class ExtractedFunction(val extracted: KotlinExtractFunction.Extracted?, val why: String?, val conflicts: List<String> = emptyList())

    /**
     * Extracts the code at [range] of [file] holding [text] as a function put in its [target]th place
     * ([extractCandidates]); the text it makes is analysed too: an error it has that the text had not is one of the
     * conflicts, as IntelliJ's are, which the person may extract anyway.
     */
    suspend fun extractFunction(file: Path, text: String, range: IntRange, target: Int, sourceDirectory: Path?, open: Map<Path, String>): ExtractedFunction =
        withContext(dispatcher) {
            val path = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(path, sourceDirectory, open)
            val analysis = analysisFor(path, others)
            val source = path.fileName.toString()
            fun analyse(t: String) = analysis.analyse(KotlinAnalysis.Source(source, t), others, checkDialects = false)
            val before = analyse(text) ?: return@withContext ExtractedFunction(null, "the code could not be read")
            val found = KotlinExtractFunction.find(before, range.first, range.last + 1, target = target)
            val selection = found.selection ?: return@withContext ExtractedFunction(null, found.why)
            val result = KotlinExtractFunction.extract(before, selection, ::analyse)
            val extracted = result.extracted ?: return@withContext ExtractedFunction(null, result.why.joinToString("; ").ifEmpty { "it could not be worked out".loc })
            val after = result.made ?: return@withContext ExtractedFunction(null, "the code it makes could not be read")
            ExtractedFunction(extracted, null, extracted.conflicts + listOfNotNull(InterfaceExtract.broken(before, after)?.takeIf { extracted.conflicts.isEmpty() }?.let { "The code made has an error: $it" }))
        }

    /**
     * What inlining at [offset] of [file] holding [text] would inline ([KotlinInline]): [title] ("Inline Function"),
     * the [choices] IntelliJ's dialog offers (none where it inlines at once), and for each, the ranges of this text it
     * changes; or [why] it cannot. Null where there is nothing there to inline.
     */
    class InlineOffer(val title: String, val choices: List<String>, val marks: List<List<IntRange>>, val why: String?)

    suspend fun inlineOffer(file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): InlineOffer? =
        withContext(dispatcher) {
            val sources = InlineModule(file, text, sourceDirectory, open)
            val module = sources.analysed
            val found = KotlinInline.find(module, 0, offset, sources.analysis::librarySource)
            val target = found.target ?: return@withContext found.why?.let { InlineOffer("Inline".loc, emptyList(), emptyList(), it) }
            val offer = KotlinInline.offer(module, target)
            val here = offer.uses.filter { it.first == 0 }.map { it.second }
            val declared = offer.declared?.takeIf { it.first == 0 }?.second
            val asked = here.filter { use -> offset in use.first..use.last + 1 }.ifEmpty { here.take(1) }
            val marks = if (offer.choices.isEmpty()) listOf(here + listOfNotNull(declared))
            else offer.choices.map { (_, options) -> if (options.only) asked else here + listOfNotNull(declared.takeIf { !options.keep }) }
            InlineOffer(target.title, offer.choices.map { it.first }, marks, null)
        }

    /**
     * What inlining at [offset] of [file] holding [text] as its offer's [choice] makes (the only way where it offers
     * none): each file it changes, with the text it was worked out on and the edits to it; or [why] it cannot. Where
     * the text it makes has an error the text had not, that is a [conflict] the person sees before it is made.
     */
    class Inlined(val title: String, val files: Map<Path, Pair<String, List<KotlinIntentions.Edit>>>, val why: String?, val conflict: String? = null)

    suspend fun inline(file: Path, text: String, offset: Int, choice: Int, sourceDirectory: Path?, open: Map<Path, String>): Inlined =
        withContext(dispatcher) {
            val sources = InlineModule(file, text, sourceDirectory, open)
            val module = sources.analysed
            val found = KotlinInline.find(module, 0, offset, sources.analysis::librarySource)
            val target = found.target ?: return@withContext Inlined("Inline".loc, emptyMap(), found.why ?: "nothing here can be inlined".loc)
            val options = KotlinInline.offer(module, target).choices.getOrNull(choice)?.second ?: KotlinInline.Options()
            val result = KotlinInline.inline(module, target, options, sources::analyse)
            val changes = result.changes ?: return@withContext Inlined(target.title, emptyMap(), result.why ?: "it could not be worked out".loc)
            val files = LinkedHashMap<Path, Pair<String, List<KotlinIntentions.Edit>>>()
            for ((i, change) in changes.withIndex()) if (change != null) files[sources.paths[i]] = sources.texts[i] to change.edits
            // Each file changed checked, before and after, as it is checked open.
            val made = result.texts ?: sources.texts
            val conflict = changes.indices.firstNotNullOfOrNull { i ->
                if (changes[i] == null) return@firstNotNullOfOrNull null
                val before = sources.checked(i, sources.texts) ?: return@firstNotNullOfOrNull null
                val after = sources.checked(i, made) ?: return@firstNotNullOfOrNull "the code made could not be read"
                InterfaceExtract.broken(before, after)
            }
            Inlined(target.title, files, null, conflict?.let { "The code made has an error: $it" })
        }

    /** The module [file] is in, [file] holding [text] first: its files' [paths] and [texts], [analysed] together. */
    private class InlineModule(file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>) {
        private val target = file.toAbsolutePath().normalize()
        private val others = moduleSources(target, sourceDirectory, open)
        val analysis = analysisFor(target, others.first)
        private val names = listOf(target.fileName.toString()) + others.first.map { it.name }
        val paths = listOf(target) + others.second
        val texts = listOf(text) + others.first.map { it.text }

        /** The module with its files holding [texts]. */
        fun analyse(texts: List<String>): List<KotlinAnalysis.Resolved> = analysis.analyseModule(texts.indices.map { KotlinAnalysis.Source(names[it], texts[it]) })

        val analysed = analyse(texts)

        /** The file [index] holding its text of [texts], checked as an editor checks it: its diagnostics found. */
        fun checked(index: Int, texts: List<String>): KotlinAnalysis.Resolved? =
            analysis.analyse(KotlinAnalysis.Source(names[index], texts[index]), texts.indices.filter { it != index }.map { KotlinAnalysis.Source(names[it], texts[it]) }, checkDialects = false)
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
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val analysis = analysisFor(target, others)
            val source = target.fileName.toString()
            val before = analysis.analyse(KotlinAnalysis.Source(source, text), others, checkDialects = false) ?: return@withContext Extracted(null, "the code could not be read")
            val inlined = InterfaceInline.inline(before, start, length)
            val written = inlined.written ?: return@withContext Extracted(null, inlined.why)
            val after = analysis.analyse(KotlinAnalysis.Source(source, KotlinIntentions.apply(text, written.change)), others, checkDialects = false)
                ?: return@withContext Extracted(null, "the code it makes could not be read")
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
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false) ?: return@withContext null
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
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            // A dialect file's uses include the Kotlin's, which builds against it.
            val (others, paths) = moduleSources(target, sourceDirectory, open, withKotlin = true)
            val analysis = analysisFor(target, others)
            val module = analysis.analyseModule(listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + others)
            // Exactly what is declared there, as its usages are counted ([usageCounts]); else with its overrides, as renamed.
            val targets = (if (exact) KotlinUsages.symbolsAt(module, 0, offset, ownOnly = true) else KotlinUsages.targets(module, 0, offset)).ifEmpty { return@withContext null }
            val allPaths = listOf(target) + paths
            val found = KotlinUsages.usages(module, targets, conventions)
            val byFile = found.groupBy({ allPaths[it.file] }, { it.start until it.end })
            // The name, from a use by it: an operator's sign is not.
            val named = found.filter { !it.convention }.ifEmpty { return@withContext null }
            val at = named.firstOrNull { it.file == 0 && offset in it.start..it.end } ?: named.first()
            val name = module[at.file].file.text.substring(at.start, at.end)
            val declared = HashMap<Path, MutableSet<Int>>()
            for (own in KotlinUsages.declared(module, targets)) declared.getOrPut(allPaths[own.file]) { HashSet() } += own.start
            val texts = HashMap<Path, String>()
            texts[target] = text
            for ((i, path) in paths.withIndex()) if (path in byFile) texts[path] = others[i].text
            Uses(name, byFile, declared, texts)
        }

    /**
     * What the call round [offset] of [file] holding [text] can be given ([KotlinParameterInfo]), the file analysed with
     * its module's sources; null where the offset is in no call.
     */
    suspend fun parameterInfo(file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): ditto.ide.ParameterInfo? =
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open)
            val resolved = analysisFor(target, others).analyse(KotlinAnalysis.Source(target.fileName.toString(), text), others, checkDialects = false) ?: return@withContext null
            KotlinParameterInfo.of(resolved, offset)
        }

    /**
     * The implementations across the module of what the name at [offset] of [file] holding [text] stands for, as Go to
     * Implementation lists them ([KotlinUsages.implementations]): each one's own name, as [Uses] (none of them declared,
     * so the list shows each); null where it is nothing that can be implemented, or nothing implements it.
     */
    suspend fun implementations(file: Path, text: String, offset: Int, sourceDirectory: Path?, open: Map<Path, String>): Uses? =
        withContext(dispatcher) {
            val target = file.toAbsolutePath().normalize()
            val (others, paths) = moduleSources(target, sourceDirectory, open, withKotlin = true)
            val module = analysisFor(target, others).analyseModule(listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + others)
            val found = KotlinUsages.implementations(module, 0, offset).ifEmpty { return@withContext null }
            val allPaths = listOf(target) + paths
            val leaf = module[0].file.findElementAt(offset)
            val name = (leaf?.text?.takeIf { leaf.node.elementType == org.jetbrains.kotlin.lexer.KtTokens.IDENTIFIER } ?: "").removeSurrounding("`")
            val texts = HashMap<Path, String>()
            texts[target] = text
            for ((i, path) in paths.withIndex()) texts[path] = others[i].text
            Uses(name, found.groupBy({ allPaths[it.file] }, { it.start until it.end }), texts = found.map { allPaths[it.file] }.distinct().associateWith { texts.getValue(it) })
        }

    /**
     * The declarations of [file] holding [text] that IntelliJ counts the usages of, each with its count across the
     * module, as Find Usages of it alone ([uses] with exact) lists them ([KotlinUsages.counts]). Only the module's sources
     * that hold one of their names as text are resolved in full, as IntelliJ's word index finds where a name may be used.
     * It gives way to colouring: null where a colouring came to wait for the analysis' thread, or it was cancelled,
     * before it was done.
     */
    suspend fun usageCounts(file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>): List<KotlinUsages.Counted>? =
        withContext(dispatcher) {
            val job = coroutineContext[kotlinx.coroutines.Job]
            val target = file.toAbsolutePath().normalize()
            val (others, _) = moduleSources(target, sourceDirectory, open, withKotlin = true)
            val analysis = analysisFor(target, others)
            val source = KotlinAnalysis.Source(target.fileName.toString(), text)
            val parsed = analysis.parse(source.name, text)
            val names = KotlinUsages.countedNames(parsed)
            if (names.isEmpty()) return@withContext emptyList()
            val conventions = KotlinUsages.countsConventions(parsed)
            val sources = listOf(source) + others
            try {
                // Only the module's own code, and the multiplatform code it gives the `actual`s of, can use its declarations:
                // the projects it uses and its friends cannot, so their bodies are not resolved.
                fun mayUse(source: KotlinAnalysis.Source) = source.module.let { it == null || it.use == KotlinAnalysis.Module.Use.DEPENDS_ON }
                val read = BooleanArray(sources.size) { i -> i == 0 || mayUse(sources[i]) && (conventions || names.any { it in sources[i].text }) }
                val module = analysis.analyseModule(sources, bodies = read::get, stop = { job?.isActive == false || colouringWaits.get() > 0 })
                KotlinUsages.counts(module, 0, within = read::get)
            } catch (stopped: java.util.concurrent.CancellationException) {
                if (job?.isActive == false) throw stopped
                null
            }
        }

    /**
     * The module's other sources, and their paths, besides [target]: open texts first, else as on disk. A `.kt` file is
     * built with the module's Kotlin and its files of dialects of declarations ([KotlinDialect]), whose classes are on
     * its classpath; a dialect's file is built with the module's other files of it alone, as its compiler compiles them
     * before the Kotlin, unless [withKotlin] (its uses, which the Kotlin has too).
     */
    private fun moduleSources(target: Path, sourceDirectory: Path?, open: Map<Path, String>, withKotlin: Boolean = false): Pair<List<KotlinAnalysis.Source>, List<Path>> {
        val sources = ArrayList<KotlinAnalysis.Source>()
        val paths = ArrayList<Path>()
        // A file of a dialect of declarations is built with the module's other files of that dialect alone, as its
        // compiler compiles them before the Kotlin.
        val dialect = KotlinDialects.of(target.fileName.toString())?.takeIf { !it.script }
        val alone = dialect != null && !withKotlin
        // A Gradle source set's code, with the code compiled with it as its own (main's, for test) and, as modules of
        // their own, the projects it depends on; else the directory the host names.
        // A Gradle build script is compiled alone, as Gradle compiles each: no other file is its module's.
        if (target.fileName.toString().endsWith(".gradle.kts")) return sources to paths
        val set = sourceSetOf(target)
        val roots = if (set != null) gradleModules(set, ditto.ide.gradle.GradleBuilds.modelOf(target))
        else directoriesOf(target, sourceDirectory).map { Triple(it, null, null) }
        if (roots.isNotEmpty()) {
            val seen = HashSet<Path>()
            for ((root, of, module) in roots) for (path in sourceFiles(root)) {
                val normal = path.toAbsolutePath().normalize()
                // Kotlin the set's patterns leave out is not its code (one file of another project's directory, compiled with it).
                if (of != null && normal.extension == "kt" && !of.holds(normal)) continue
                if (!seen.add(normal)) continue
                if (normal == target || (alone && KotlinDialects.of(normal.fileName.toString()) !== dialect)) continue
                val content = open[normal] ?: fromDisk(normal) ?: continue
                sources += KotlinAnalysis.Source(normal.fileName.toString(), content, module)
                paths.add(normal)
            }
            read.keys.retainAll(seen)
        } else if (dialect != null) {
            for (path in dialect.loneModule(target)) {
                val normal = path.toAbsolutePath().normalize()
                if (normal == target) continue
                val content = open[normal] ?: fromDisk(normal) ?: continue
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
                // A module the compiler fails on is counted as failing, each of its files with the failure; the rest go on.
                try {
                    val text = fromDisk(target) ?: continue
                    val (sources, paths) = moduleSources(target, sourceDirectory, emptyMap())
                    val analysis = analysisFor(target, sources)
                    if (key == target && members.size == 1) {
                        val resolved = analysis.analyse(KotlinAnalysis.Source(target.fileName.toString(), text), sources, checkDialects = false)
                        result[target] = problems(resolved?.diagnostics.orEmpty())
                    } else {
                        val all = listOf(KotlinAnalysis.Source(target.fileName.toString(), text)) + sources
                        val wanted = members.toHashSet()
                        analysis.checkModule(all).zip(listOf(target) + paths).forEach { (diagnostics, path) -> if (path in wanted) result[path] = problems(diagnostics) }
                    }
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
     * whose `internal` declarations it sees, compiled with it where no set involved is multiplatform, else each a
     * module of its own; and the source sets of the projects it uses, together where none is multiplatform, else each a
     * module of its own over those it depends on, their libraries on the analysis' classpath.
     */
    private fun gradleModules(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): List<Triple<Path, ditto.ide.gradle.GradleModel.SourceSet, KotlinAnalysis.Module?>> {
        // Sets by id: the build's own by their ids, those of the builds whose code it compiles against ([builtElsewhere])
        // by their build's root and id, so an included build's `:core:jvmMain` is none of this build's.
        val elsewhere = builtElsewhere(set, model)
        val byId = model?.sourceSets?.associateBy { it.id }.orEmpty() + elsewhere.flatMap { (other, _) -> other.sourceSets.map { "${other.root}|${it.id}" to it.inBuild(other.root) } }
        val modules = LinkedHashMap<String, KotlinAnalysis.Module>()
        // A source set's own libraries where it is read for the platform it is analysed for itself; else, as a set of
        // several targets (`commonMain`) read for [set]'s, the libraries [set] is compiled with, which are that platform's.
        fun classpathOf(of: ditto.ide.gradle.GradleModel.SourceSet) = of.classpath.takeIf { of.platform == set.platform }
        // The sets of other projects a source set sees: where it is read for another platform than its own, the sets of
        // the same projects that [set] sees, which are that platform's (a JVM `commonMain`'s `jvmMain`s are not).
        fun seesOf(of: ditto.ide.gradle.GradleModel.SourceSet): List<String> {
            if (of.platform == set.platform) return of.sees
            val projects = of.sees.mapNotNullTo(HashSet()) { byId[it]?.module }
            return set.sees.filter { byId[it]?.module in projects }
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
            ).also { modules[id] = it }
        }
        val roots = ArrayList<Triple<Path, ditto.ide.gradle.GradleModel.SourceSet, KotlinAnalysis.Module?>>()
        fun add(of: ditto.ide.gradle.GradleModel.SourceSet, module: KotlinAnalysis.Module?) = of.roots.forEach { roots += Triple(Path.of(it), of, module) }
        add(set, null)
        set.dependsOn.forEach { module(it, KotlinAnalysis.Module.Use.DEPENDS_ON) }
        val friends = set.friends.mapNotNull(byId::get)
        if (mergesFriends(set, model)) friends.forEach { add(it, null) }
        else friends.forEach { module(it.id, KotlinAnalysis.Module.Use.FRIEND) }
        val sees = set.sees.mapNotNull(byId::get).filter { it.id != set.id && it.id !in set.friends }
        if (sees.none { it.multiplatform }) {
            // Together, their libraries on the analysis' classpath, which the set's own code does not see.
            val used = KotlinAnalysis.Module(
                "dependencies", KotlinAnalysis.Module.Use.DEPENDENCY,
                classpath = sees.map(::classpathOf).takeIf { all -> all.none { it == null } }?.flatMap { it.orEmpty() }?.distinct()?.map(::File),
            )
            sees.forEach { add(it, used) }
        } else sees.forEach { module(it.id, KotlinAnalysis.Module.Use.DEPENDENCY) }
        for ((id, module) in modules) byId[id]?.let { add(it, module) }
        // Another build's code it compiles against as built (an included build's classes), read from that build's
        // sources, each set a module of its own over those it depends on and sees, its libraries on the analysis' classpath ([builtElsewhere]).
        val before = modules.keys.toSet()
        for ((other, produced) in elsewhere) module("${other.root}|${produced.id}", KotlinAnalysis.Module.Use.DEPENDENCY)
        for ((id, module) in modules) if (id !in before) byId[id]?.let { add(it, module) }
        return roots
    }

    /**
     * The source sets of other builds that make files on [set]'s classpath ([ditto.ide.gradle.GradleBuilds.producerOf]),
     * of [set]'s platform: an included build's code, read from its sources in place of those files, which may not be
     * built yet.
     */
    private fun builtElsewhere(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): List<Pair<ditto.ide.gradle.GradleModel, ditto.ide.gradle.GradleModel.SourceSet>> =
        producedElsewhere(set, model).values.distinctBy { it.second }

    /** [set]'s classpath files another build makes, of [set]'s platform, each with the set that makes it and its build's model. */
    private fun producedElsewhere(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): Map<String, Pair<ditto.ide.gradle.GradleModel, ditto.ide.gradle.GradleModel.SourceSet>> =
        set.classpath.mapNotNull { file -> ditto.ide.gradle.GradleBuilds.producerOf(file)?.takeIf { it.first !== model && it.second.platform == set.platform }?.let { file to it } }.toMap()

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
        return sets.flatMap { it.roots }.distinct().map(::File).filter { it.isDirectory }
    }

    /** Whether [set]'s friends' code is compiled with its own, as one module: where none of the sets is multiplatform. */
    private fun mergesFriends(set: ditto.ide.gradle.GradleModel.SourceSet, model: ditto.ide.gradle.GradleModel?): Boolean =
        !set.multiplatform && set.friends.mapNotNull { id -> model?.sourceSets?.firstOrNull { it.id == id } }.none { it.multiplatform || it.dependsOn.isNotEmpty() }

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
    private fun colour(editor: CodeEditor, file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>, stop: () -> Boolean = { false }): Colouring {
        val started = System.nanoTime()
        release?.cancel(false)
        val target = file.toAbsolutePath().normalize()
        val read = ditto.ide.gradle.GradleBuilds.readOf(target)
        val (sources, sourcePaths) = moduleSources(target, sourceDirectory, open)
        val environment = libraries(target, sources)
        val analysis = analysisFor(environment)
        // A library's source, read only, is none of the module's: its dialects' code is not checked.
        val resolved = analysis.analyse(KotlinAnalysis.Source(target.fileName.toString(), text), sources, checkDialects = !LibrarySources.isLibrarySource(target), stop = stop)
            ?: error("the compiler gave no tree for ${target.fileName}")
        val waits = awaitsModel(target)
        val lines = KotlinColours.byLine(text, KotlinColours.marks(resolved, problems = !waits))
        // In the analysis, which a closing IDE may not wait past; its libraries' and Java's stamps were taken as it was made.
        // Not kept while its build's model is awaited: what is kept is an analysis with the build's libraries.
        if (!waits) runCatching { keep(target, text, sources, environment, lines) }
        val problems = if (waits) emptyList() else resolved.diagnostics.filter { it.severity != org.jetbrains.kotlin.diagnostics.Severity.INFO }.flatMap { diagnostic ->
            diagnostic.ranges.map { Problem(it.startOffset, it.endOffset, diagnostic.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR, diagnostic.message, KotlinColours.diagnosticKey(diagnostic)) }
        }
        kept[editor] = Kept(text, resolved, resolved.others.zip(sourcePaths).toMap(), analysis)
        lastMillis = (System.nanoTime() - started) / 1_000_000
        // Read here, off the interface's thread, with the rest of the analysis, so drawing only draws.
        val hints = (runCatching { KotlinParameterHints.of(resolved) }.getOrDefault(emptyList()) + runCatching { KotlinParameterHints.types(resolved) }.getOrDefault(emptyList())).sortedBy { it.offset }
        return Colouring(lines, problems, hints, read)
    }

    /**
     * The marks kept ([StoredMarks]) of [file] as [text], with the module's sources under [sourceDirectory] ([open]
     * standing for the files open in editors); null where none are kept of these inputs. On any thread.
     */
    internal fun storedMarks(file: Path, text: String, sourceDirectory: Path?, open: Map<Path, String>): List<IntArray?>? {
        val target = file.toAbsolutePath().normalize()
        val sources = moduleSources(target, sourceDirectory, open).first
        val environment = libraries(target, sources)
        val (at, key) = storeOf(target, text, sources, environment, stampsOf(environment)) ?: return null
        return StoredMarks.read(at, key)
    }

    /**
     * Keeps [lines], the marks of [target]'s [text] analysed with [sources] over [environment], beside its project
     * ([StoredMarks]): only where the text is what its file holds, as a file opened again is read from it. Under the
     * stamps its analysis took as it was made, as it reads its libraries then: a library changed since gives other stamps
     * at the next look-up, which finds nothing.
     */
    private fun keep(target: Path, text: String, sources: List<KotlinAnalysis.Source>, environment: Environment, lines: List<IntArray?>) {
        if (fromDisk(target) != text) return
        val (at, key) = storeOf(target, text, sources, environment, stamps[environment] ?: return) ?: return
        if (keptKeys[at]?.contentEquals(key) == true) return
        if (!StoredMarks.holds(at, key)) StoredMarks.write(at, key, lines)
        keptKeys[at] = key
    }

    /**
     * Where [target]'s marks are kept, in its project ([keptIn]), and their key for [text] with [sources] over
     * [environment], whose libraries and Java have [stamped]; null for a file of no project, which gets no directory
     * made beside it, or a carried library's source.
     */
    private fun storeOf(target: Path, text: String, sources: List<KotlinAnalysis.Source>, environment: Environment, stamped: ByteArray): Pair<Path, ByteArray>? {
        if (LibrarySources.isLibrarySource(target)) return null
        val root = keptIn(target) ?: return null
        val described = java.util.IdentityHashMap<KotlinAnalysis.Module, String>()
        fun describe(module: KotlinAnalysis.Module?): String = if (module == null) "own" else described.getOrPut(module) {
            "${module.name} ${module.use} ${module.dependsOn.map(::describe)} ${module.dependencies.map(::describe)} ${module.friends.map(::describe)} ${module.classpath}"
        }
        return StoredMarks.fileOf(root, target) to StoredMarks.key(target, text, sources, ::describe, environment.toString(), stamped)
    }

    /** The stamps of what an analysis over [environment] reads: its libraries, and the Java in its Java directories. */
    private fun stampsOf(environment: Environment): ByteArray = StoredMarks.stamps(environment.classpath, environment.javaSources)

    /**
     * The directory of the project a file is in, beside which its marks are kept ([StoredMarks]): its Gradle build's root.
     * Null for a file of none (one opened alone, from a downloads directory), whose marks are not kept.
     */
    @Volatile
    internal var keptIn: (Path) -> Path? = { ditto.ide.gradle.GradleBuilds.rootOf(it) }

    private fun fromDisk(path: Path): String? {
        val modified = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrNull() ?: return null
        read[path]?.let { (stamp, text) -> if (stamp == modified) return text }
        // As an open document reads it: in its own encoding, without a byte order mark, with `\n` line ends.
        val text = runCatching { ditto.ide.CodeDocuments.decode(Files.readAllBytes(path))?.text?.let(ditto.ide.CodeDocuments::lines) }.getOrNull() ?: return null
        read[path] = modified to text
        return text
    }
}
