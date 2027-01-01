package ditto.ide.gradle

import kotlinx.coroutines.flow.update
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.isRegularFile

/**
 * The Gradle builds the IDE's files belong to, and their [GradleModel]s, which say what each file is analysed with.
 * Asking never waits: a build's model is what it last was, read from where it was kept (the build's `build` directory) the first time the build is
 * asked for (milliseconds) and from Gradle ([GradleSync]) only where none is kept or the build's files changed since it
 * was ([BuildFiles]). All of that is done on a thread of its own, and Gradle itself runs in its daemon, out of the IDE's
 * process; until a model is there, a file is analysed as it was without one. A build's files are looked at every
 * [CHECK_SECONDS] by their sizes and times, so an edit to a build script, saved, is read in the background, as IntelliJ
 * reads it only when asked to (Load Gradle Changes). [revision] counts the models given, for what shows them.
 *
 * Where the build is found: the nearest directory above a file holding a settings script (`settings.gradle.kts` or
 * `settings.gradle`), as Gradle finds a build's root, or a build's `buildSrc`, a build of its own.
 */
object GradleBuilds {
    /**
     * Whether Gradle is asked for models: off (`-Dditto.ide.gradle.read=false`, as the IDE's own tests run), only
     * the models already kept are used, and no Gradle runs.
     */
    @Volatile
    var reads: Boolean = System.getProperty("ditto.ide.gradle.read") != "false"

    /**
     * Gradle's reads begin once this is done ([readAfter]); the kept models are read at once. A read is a Gradle daemon
     * configuring the build, seconds of processor time, which slowed the IDE's start by 1.6 to 3.4 s on 4 cores: the IDE
     * holds them until its start is shown, which shows the build as it was kept, then as Gradle reads it.
     */
    @Volatile
    private var readsFrom: CompletableFuture<*> = CompletableFuture.completedFuture(Unit)

    /** Holds Gradle's reads until [after] is done. Called before any build is asked for. */
    fun readAfter(after: CompletableFuture<*>) {
        readsFrom = after
    }

    /** What runs Gradle; given before any build is asked for where it is not this Java. */
    @Volatile
    var runs: GradleRuns = GradleTooling

    /** Begins the checks made every [CHECK_SECONDS], as this object made does, where no build is followed: they free what Gradle's runs hold. */
    internal fun follow() = Unit

    /** Counts the models given (on any thread), which what reads them follows to read them again. */
    val revision: Long get() = given.value

    /**
     * What revisions count from. The Java beside a native analysis is told to count from above all that one did, so that
     * what waits for the next has it at once where that Java takes over ([ditto.ide.library.NeedsJava]).
     */
    internal val FIRST = java.lang.Long.getLong("ditto.ide.revisions", 0L)
    private val given = kotlinx.coroutines.flow.MutableStateFlow(FIRST)

    /** [revision] followed. */
    val revisions: kotlinx.coroutines.flow.StateFlow<Long> = given

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /** Has [changed] run after each change of [revision], on the thread that made it. */
    fun listen(changed: () -> Unit) {
        listeners += changed
    }

    /** Counts one more: a model given, or anything else the open files are analysed again for. On any thread. */
    fun changed() {
        given.update { it + 1 }
        listeners.forEach { it() }
    }

    /**
     * What went wrong reading the build [dir] is in, in a line; else what the build could not resolve, read with the rest of
     * it, or a compiler plugin of it that does not run here: its code is analysed without it.
     */
    fun failureOf(dir: Path): String? {
        val build = buildOf(dir)
        return build?.failure?.let {
            val why = if (build.madeInPart) "Gradle could not make all the files the code is compiled against" else "Gradle could not read the build, so its files are analysed as it last was"
            "$why: ${it.lineSequence().first()}"
        }
            ?: build?.model?.failures?.firstOrNull()?.let { "Gradle could not resolve all of ${it.lineSequence().first()}" }
            ?: build?.model?.let(ditto.ide.code.kotlin.CompilerPlugins::leftOutOf)
    }

    /** What is known of one build: its model, whether Gradle is reading it, and why the last read failed. */
    class Build internal constructor(val root: Path) {
        // The root as Gradle names it (its real path), which the model's paths are under, and the root it was found
        // at (a link's, a `subst` drive's) the IDE names files by: a file is looked up with one put for the other.
        private val real: Path = runCatching { root.toRealPath() }.getOrDefault(root)

        /** [file] as the model names it. */
        internal fun inModel(file: Path): Path = if (real == root || !file.startsWith(root)) file else real.resolve(root.relativize(file))

        /** A path of the model as the IDE names it. */
        internal fun inIde(path: Path): Path = if (real == root || !path.startsWith(real)) path else root.resolve(real.relativize(path))

        /** The model's code roots as the IDE names them, each with whether it holds tests. */
        @Volatile internal var codeRoots: Map<Path, Boolean> = emptyMap()

        /** Gradle's model of it; null until it is read. */
        @Volatile var model: GradleModel? = null
            internal set
        /** What its files say of it ([GradleText]) while there is no [model]: not read yet, or Gradle failed, or none runs here. */
        @Volatile internal var asText: GradleModel? = null
        /** The best known of it: Gradle's [model], else [asText]. */
        internal val known: GradleModel? get() = model ?: asText
        /** Whether it is no longer followed ([forget]). */
        @Volatile internal var forgotten = false
        @Volatile var syncing = false
            internal set
        @Volatile var failure: String? = null
            internal set
        /** Whether [failure] is of the tasks run after the build was read ([GradleModel.made]), its model being the newest. */
        @Volatile var madeInPart = false
            internal set
        /** Whether Gradle is making (or is to make) the files its model names as made by its tasks ([GradleModel.made]). */
        val making: Boolean get() = makes.get() > 0
        // The makes asked for and not yet done.
        internal val makes = java.util.concurrent.atomic.AtomicInteger()
        /** How many times those files were made since the IDE started: code compiled against them is analysed again after each. */
        @Volatile var made = 0L
            internal set
        /**
         * Where Gradle could not read the build, the classpath of each script Gradle gave all the same
         * ([GradleRunFailure.scripts]): what a script the model before does not name (every script, where none was
         * read) is analysed with until a read succeeds.
         */
        @Volatile var failedScripts: List<GradleModel.Script> = emptyList()
            internal set
        // The build files' stamp when last fingerprinted (BuildFiles.stamp); touched on the builds' thread only.
        internal var stamp = 0L
        /** How many times Gradle was asked for its model, for measures: [GradleBuilds.syncs] counts every build's. */
        @Volatile internal var syncs = 0
        // When Gradle's run for it was first put off for an analysis ([putOff]), in nanoseconds; null where none is.
        @Volatile internal var putOffAt: Long? = null
        // When a file it is read from was last shown and no daemon was started for it yet ([warm]), in nanoseconds.
        @Volatile internal var shownAt: Long? = null
        // Open once the kept model has been read (or found missing): milliseconds after the build is first asked for.
        internal val kept = java.util.concurrent.CountDownLatch(1)
    }

    /** The build [file] (a file or directory) belongs to, or null outside every Gradle build. Never waits on Gradle. */
    fun buildOf(file: Path): Build? = rootOf(file)?.let { build(ownerOf(it)) }

    /**
     * The root of the build [root]'s code is built by: a directory with settings of its own that a build around it
     * includes as one of its projects (ktox's `ktox-core`) is that build's project, as a terminal in the outer build's
     * directory builds it; else its own. Only a build around it that is read already (its directory opened, or checked
     * first) is looked at: a build opened alone is never the reason another is read.
     */
    private fun ownerOf(root: Path): Path {
        // A `buildSrc` is never a project of the build around it.
        if (isBuildSrc(root)) return root
        val outer = root.parent?.let(::rootOf) ?: return root
        val owner = ownerOf(outer)
        val build = builds[owner] ?: return root
        val model = build.known ?: return root
        return if (model.hasProject(build.inModel(root))) owner else root
    }

    /** What is read of [file]'s build now: its model and why its last read failed; null outside a build. */
    fun readOf(file: Path): Pair<GradleModel?, String?>? = buildOf(file)?.let { it.known to it.failure }

    /** The model of the build [file] belongs to, as it is now: Gradle's, else as its files say (null until either is read, or outside a build). */
    fun modelOf(file: Path): GradleModel? = buildOf(file)?.known

    /**
     * The model of the build [file] belongs to, once the model kept for it has been read: what an analysis is made with,
     * so the first one after a start is made with the build's classpath, not made again once it is read. Waits at most
     * [KEPT_MILLIS] (the read takes milliseconds), never for Gradle. Off the interface's thread.
     */
    fun keptModelOf(file: Path): GradleModel? = keptBuildOf(file)?.model

    private fun keptBuildOf(file: Path): Build? {
        val build = buildOf(file) ?: return null
        build.kept.await(KEPT_MILLIS, TimeUnit.MILLISECONDS)
        return build
    }

    /**
     * The build [file] is in where it has no model yet ([keptModelOf]): its code's libraries are not known, so what it
     * names from them cannot be told from what it names wrongly. Null outside a build, or where its model is there.
     */
    fun unreadBuildOf(file: Path): Build? = keptBuildOf(file)?.takeIf { it.model == null }

    /** The source set [file] is code of, where its build says ([keptModelOf]). */
    fun sourceSetOf(file: Path): GradleModel.SourceSet? = keptBuildOf(file)?.let { build -> build.known?.sourceSetOf(build.inModel(file.toAbsolutePath().normalize())) }

    /**
     * What [file]'s code may use that is not known, where its build has no model of Gradle's and is known by its text
     * ([GradleText]); null where Gradle read it, or could say what the script [file] is compiled with, or outside a build.
     */
    internal fun unreadOf(file: Path): GradleModel.Unread? {
        val build = keptBuildOf(file) ?: return null
        if (build.model != null || build.asText == null || scriptOf(file) != null) return null
        return sourceSetOf(file)?.unread ?: GradleModel.Unread.ALL
    }

    /** The source set the Kotlin script [file] is analysed with, where no set's code holds it ([GradleModel.scriptSetOf]). */
    fun scriptSetOf(file: Path, carries: (GradleModel.SourceSet) -> Boolean): GradleModel.SourceSet? =
        keptBuildOf(file)?.let { build -> build.known?.scriptSetOf(build.inModel(file.toAbsolutePath().normalize()), carries) }

    /**
     * Where [file]'s code is compiled with what a task of its build makes ([GradleModel.made]: a library's file, a compiler plugin's, or a
     * directory of generated code of its own source sets or those it sees): whether Gradle is
     * making them now, and how many times it made them. Null where it is compiled against none.
     */
    fun madeFor(file: Path): Pair<Boolean, Long>? {
        val build = keptBuildOf(file) ?: return null
        val model = build.model ?: return null
        if (model.made.isEmpty()) return null
        val set = model.sourceSetOf(build.inModel(file.toAbsolutePath().normalize())) ?: return null
        val made = model.made.mapTo(HashSet()) { it.file }
        val with = (listOf(set.id) + set.dependsOn + set.friends + set.sees).toSet()
        val code = model.sourceSets.asSequence().filter { it.id in with }.flatMap { it.roots }
        if (set.classpath.none { it in made } && set.friendsClasspath.none { it in made } && set.pluginClasspath.none { it in made } && code.none { it in made }) return null
        return build.making to build.made
    }

    /** What Gradle compiles the build script [file] with, where it is one ([keptModelOf]). */
    fun scriptOf(file: Path): GradleModel.Script? =
        if (!file.fileName.toString().endsWith(".gradle.kts")) null
        else keptBuildOf(file)?.let { build ->
            val script = build.inModel(file.toAbsolutePath().normalize())
            build.model?.scriptOf(script) ?: build.failedScripts.firstOrNull { Path.of(it.file) == script }
        }

    /** Whether [directory] is a code root of the build it is in: one of its source sets' code directories. Never waits. */
    fun isCodeRoot(directory: Path): Boolean = codeRootOf(directory) != null

    /** What [directory] is as a code root of the build it is in: [CodeRoot.SOURCE], [CodeRoot.TEST], or null where it is none. Never waits. */
    fun codeRootOf(directory: Path): CodeRoot? =
        buildOf(directory)?.codeRoots?.get(directory.toAbsolutePath().normalize())?.let { if (it) CodeRoot.TEST else CodeRoot.SOURCE }

    /** Whether [file] is under a code root of a build read, or in no build. Never waits. */
    fun isCodeRootAbove(file: Path): Boolean = builds.isEmpty() || !inBuild(file) || codeRoots().keys.any(file::startsWith)

    // A directory's build root, found once: what is under a directory belongs to the build its directory does.
    private val roots = ConcurrentHashMap<Path, Optional<Path>>()

    /** Whether [file] is in a Gradle build, as Gradle finds one (a settings script at or above it), without reading it. */
    fun inBuild(file: Path): Boolean = rootOf(file) != null

    /** The root of the build [file] is in, as Gradle finds it, without reading the build. */
    internal fun rootOf(file: Path): Path? {
        val start = file.toAbsolutePath().normalize().let { if (Files.isDirectory(it)) it else it.parent } ?: return null
        roots[start]?.let { return it.orElse(null) }
        // Gradle 9 runs no build without a settings file: a build script alone above is no build.
        var at: Path? = start
        var root: Path? = null
        while (at != null && root == null) {
            if (SETTINGS.any { at.resolve(it).isRegularFile() } || isBuildSrc(at)) root = at
            at = at.parent
        }
        roots[start] = Optional.ofNullable(root)
        return root
    }

    /**
     * Whether [dir] is a build's `buildSrc`: a build of its own, which Gradle builds before the build around it (with
     * that build's Gradle), whose code its scripts compile against. It needs no settings script.
     */
    internal fun isBuildSrc(dir: Path): Boolean =
        dir.fileName?.toString() == "buildSrc" && dir.parent?.let { outer -> SETTINGS.any { outer.resolve(it).isRegularFile() } } == true

    private val builds = ConcurrentHashMap<Path, Build>()

    /** The source roots of every build read, as the IDE names them: true for a test set's. */
    internal fun codeRoots(): Map<Path, Boolean> = builds.values.fold(emptyMap()) { all, build -> all + build.codeRoots }

    /** Read once it is held: where there is one thread its read is done here, and holds the builds it includes. */
    private fun build(root: Path): Build = builds[root] ?: Build(root).let { made -> builds.putIfAbsent(root, made) ?: made.also { keptReader.execute { load(it) } } }

    /** Reads the models kept on disk, apart from [executor], so a build's kept model never waits on another's Gradle run. */
    internal val keptReader = Executors.newSingleThreadExecutor { task ->
        Thread(task, "ditto Gradle models kept").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    /** The builds' thread: fingerprinting and Gradle's reads run here, one at a time. */
    private val executor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "ditto Gradle builds").apply {
            isDaemon = true
            // Normal, as every thread of the IDE's: a thread below it held safepoints up (KotlinColouring.analysisThreads).
            priority = Thread.NORM_PRIORITY
        }
    }

    init {
        ditto.ide.HeapRest.start()
        executor.scheduleWithFixedDelay(::checkAll, CHECK_SECONDS, CHECK_SECONDS, TimeUnit.SECONDS)
    }

    /**
     * Stops the Gradle daemons the IDE's reads started, so none outlives it. They are of a kind of their own, which no
     * terminal's or other program's build is given, and those builds' daemons keep running. It is done as the last
     * [ditto.ide.CodeDocuments] closes; a program that reads builds without any calls it as it ends (with [reads] off
     * first, so no read starts after). A read after starts a daemon again.
     */
    fun stopDaemons() = runs.stopDaemons()

    private val documents = java.util.concurrent.atomic.AtomicInteger()

    /** A host's documents opened: their builds are read until [documentsClosed]. */
    fun documentsOpened() {
        documents.incrementAndGet()
    }

    /**
     * A host's documents closed. With the last, as a program ends or closes its project, the builds are no longer
     * followed and the daemons that read them stop: what opens after has its builds' kept models read again.
     */
    fun documentsClosed() {
        if (documents.decrementAndGet() > 0 || !reads) return
        forget()
        stopDaemons()
    }

    /** Reads [build] by its files' text, where Gradle gave no model of it, and by the paths Gradle would name. */
    private fun readText(build: Build) {
        val read = runCatching { GradleText.read(build.inModel(build.root)) }.getOrNull() ?: return
        build.asText = read
        build.codeRoots = read.codeRoots.mapKeys { build.inIde(it.key) }
        changed()
    }

    /** The kept model, else what its files say, then Gradle's where the build's files changed since or none is kept. */
    private fun load(build: Build) {
        try {
            readCache(build.root)?.let { publish(build, it) } ?: readText(build)
        } finally {
            build.kept.countDown()
        }
        readsFrom.whenComplete { _, _ -> executor.execute { runCatching { check(build, force = true) } } }
    }

    /**
     * Runs the check made every [CHECK_SECONDS] now, on the builds' thread, after what is queued there, and returns
     * once it is done: for tests, which follow it instead of the clock.
     */
    internal fun checkNow() = executor.submit(::checkAll).get()

    /** A person has [file], one its build is read from, open in front ([ProjectBuilds.buildFileShown]). */
    fun shown(file: Path) {
        runs.edited()
        val build = buildOf(file) ?: return
        build.shownAt = System.nanoTime()
        executor.execute { runCatching { warm(build) } }
    }

    /**
     * Where a file of [build] was shown and no daemon waits for its next read, starts one and has it read the build, which
     * is what makes it quick: the classes a read runs are then loaded and compiled. What it read is let go of, the build
     * being as it was. An analysis at work goes first, as before any run of Gradle's ([putOff]).
     */
    private fun warm(build: Build) {
        val since = build.shownAt ?: return
        // Its kept model is being read, where the file is the first of the build to open: looked at again at the next check.
        if (build.kept.count > 0) return
        if (analysing() && System.nanoTime() - since < TimeUnit.SECONDS.toNanos(PUT_OFF_SECONDS)) return
        // Gradle is at work making files, on a thread of its own: a run beside it starts a second daemon. Looked at again
        // once they are made ([make]).
        if (builds.values.any { it.making }) return
        build.shownAt = null
        // One never read is being read, or cannot be.
        if (!reads || build.forgotten || build.model == null || runs.waits(build.root)) return
        try {
            runs.read(build.root) { reads && !build.forgotten }
        } catch (_: Exception) {
            // Said as the build is read for a change.
        }
    }

    /** Looks at every build's files, reading a build again whose files changed. */
    private fun checkAll() {
        if (!readsFrom.isDone) return
        runs.freeIdle()
        for (build in builds.values) runCatching { check(build, force = false); warm(build) }
    }

    /**
     * Reads [build] from Gradle where its files' fingerprint is not the model's. Without [force], only where their stamp
     * (sizes and times) moved since last looked at, which costs a few file attributes. With [force] (a build first asked
     * for), also where Gradle could not resolve all of a configuration: what it could not find (a library not yet
     * published, a repository then out of reach) may be there now, as no build file says.
     */
    private fun check(build: Build, force: Boolean) {
        // While its kept model is being read it is not known to need Gradle: looked at once it is ([load]).
        if (build.forgotten || build.kept.count > 0) return
        // One put off is looked at again as it was first asked for.
        val force = force || build.putOffAt != null
        // A build whose directory is gone (deleted, or moved) is forgotten, never read: a Gradle run of nothing.
        if (!Files.isDirectory(build.root)) {
            builds.remove(build.root, build)
            roots.values.removeIf { it.orElse(null) == build.root }
            return
        }
        val model = build.model
        val stamp = stampOf(build)
        if (!force && stamp == build.stamp) return
        build.stamp = stamp
        if (model != null && BuildFiles.fingerprint(model.buildFiles, model.buildCode) == model.fingerprint && !(force && model.failures.isNotEmpty())) {
            // A build first asked for whose model is current: what its tasks make, where any of it is missing (a checkout
            // not built yet, a build directory cleaned).
            if (force && model.made.any { !Files.exists(Path.of(it.file)) }) {
                if (putOff(build)) return
                // Read first where one of its files is open: its next change then never meets a Gradle that only makes files.
                warm(build)
                make(build, model)
            }
            build.putOffAt = null
            return
        }
        // Looked at before, and other files now.
        if (model != null && !force) runs.edited()
        if (model != null && putOff(build)) return
        build.putOffAt = null
        sync(build)
    }

    /**
     * Whether Gradle's run for [build], whose kept model the code is analysed with meanwhile, waits for the analysis at
     * work now: the first one after the start takes every core for seconds, and Gradle beside it held its colours and
     * hints back by 5 s on 4 cores. Asked again at each check, for [PUT_OFF_SECONDS] at most, so typing never holds it up for good.
     */
    private fun putOff(build: Build): Boolean {
        if (!analysing()) return false
        val since = build.putOffAt ?: System.nanoTime().also { build.putOffAt = it }
        return System.nanoTime() - since < TimeUnit.SECONDS.toNanos(PUT_OFF_SECONDS)
    }

    /** Whether an open file's analysis is at work or waits to be. */
    @Volatile
    internal var analysing: () -> Boolean = { false }

    /** How many times Gradle was asked for a model, for measures. */
    val syncs = java.util.concurrent.atomic.AtomicInteger()

    private fun sync(build: Build) {
        if (!reads) return
        syncs.incrementAndGet()
        build.syncs++
        build.syncing = true
        // What the files were as Gradle started: a file changed while it read the build is read again after.
        val before = build.model?.let { BuildFiles.fingerprint(it.buildFiles, it.buildCode) }
        val stampBefore = stampOf(build)
        try {
            val read = runs.read(build.root) { reads && !build.forgotten }
            val model = if (before != null && read.buildFiles == build.model?.buildFiles && read.buildCode == build.model?.buildCode) read.withFingerprint(before) else read
            build.failure = null
            build.madeInPart = false
            build.failedScripts = emptyList()
            writeCache(build.root, model)
            publish(build, model)
            // What its tasks make, made again after each read, as a terminal's build makes it before compiling: up to
            // date where nothing it is made of changed.
            make(build, model)
        } catch (failure: Exception) {
            // The model before stays: a build broken while edited is analysed as it last built.
            build.madeInPart = false
            if (build.model == null) readText(build)
            build.failure = failure.message ?: failure.toString()
            build.failedScripts = (failure as? GradleRunFailure)?.scripts.orEmpty()
            changed()
        } finally {
            build.syncing = false
            build.stamp = stampBefore
        }
    }

    /**
     * Has Gradle make what [model]'s tasks make ([GradleModel.made]), on a thread of its own, after the reads begin, so
     * no read of another build waits for it: the code compiled against it waits meanwhile ([madeFor]), then is analysed
     * again with it. Where Gradle fails, why is shown as a read's failure is.
     */
    private fun make(build: Build, model: GradleModel) {
        val tasks = model.made.map { it.task }.distinct()
        if (tasks.isEmpty() || !reads) return
        build.makes.incrementAndGet()
        changed()
        maker.execute {
            try {
                val precompiledRoots = precompiledMadeRoots(model)
                val beforeGenerated = if (precompiledRoots.isEmpty()) emptyMap() else generatedSnapshot(precompiledRoots)
                runs.make(build.root, tasks) { reads && !build.forgotten }
                if (precompiledRoots.isNotEmpty() && beforeGenerated != generatedSnapshot(precompiledRoots)) {
                    // Precompiled script plugins' Kotlin DSL accessor imports are only present in Gradle's script model
                    // once their generator tasks have populated those source roots (CODE-54).
                    val before = BuildFiles.fingerprint(model.buildFiles, model.buildCode)
                    val refreshed = runs.read(build.root) { reads && !build.forgotten }
                    val updated = if (refreshed.buildFiles == model.buildFiles && refreshed.buildCode == model.buildCode) refreshed.withFingerprint(before) else refreshed
                    if (build.model === model) {
                        writeCache(build.root, updated)
                        publish(build, updated)
                    }
                }
                keepMade(build)
                build.failure = null
                build.madeInPart = false
            } catch (failure: Exception) {
                build.madeInPart = true
                build.failure = failure.message ?: failure.toString()
            } finally {
                build.made++
                build.makes.decrementAndGet()
                // The same model given again, so what was analysed without the files is analysed with them.
                build.model?.let { publish(build, it.withFingerprint(it.fingerprint)) } ?: changed()
                executor.execute { for (shown in builds.values) runCatching { warm(shown) } }
            }
        }
    }

    /** Generated source roots made by tasks of [model] for source sets that hold precompiled `.gradle.kts` scripts. */
    private fun precompiledMadeRoots(model: GradleModel): List<Path> {
        if (model.scripts.isEmpty() || model.made.isEmpty()) return emptyList()
        val madeFiles = model.made.mapTo(HashSet()) { it.file }
        val roots = LinkedHashSet<Path>()
        for (script in model.scripts) {
            val set = model.sourceSetOf(Path.of(script.file)) ?: continue
            for (root in set.roots) if (root in madeFiles) roots.add(Path.of(root))
        }
        return roots.toList()
    }

    /** File paths and timestamps under [roots], to tell whether generator tasks created or updated generated sources. */
    private fun generatedSnapshot(roots: List<Path>): Map<Path, Long> {
        val snapshot = HashMap<Path, Long>()
        for (root in roots) {
            if (!Files.isDirectory(root)) continue
            runCatching {
                Files.walk(root).use { stream ->
                    stream.filter { Files.isRegularFile(it) }.forEach { file ->
                        snapshot[file] = runCatching { Files.getLastModifiedTime(file).toMillis() }.getOrDefault(0L)
                    }
                }
            }
        }
        return snapshot
    }

    /**
     * Its tasks having run, [build]'s model no longer names the files they left out: a cinterop of a system this one can't
     * build for (macOS' elsewhere) is never made, and its absence had Gradle run at every start. The next read names them again.
     */
    private fun keepMade(build: Build) {
        val model = build.model ?: return
        val made = model.made.filter { Files.exists(Path.of(it.file)) }
        if (made.size == model.made.size) return
        val kept = model.withMade(made)
        writeCache(build.root, kept)
        publish(build, kept)
    }

    private val maker = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto Gradle make").apply { isDaemon = true } }

    /** The stamp of what [build]'s model depends on: its build files, and the files of its build's own code. */
    private fun stampOf(build: Build): Long {
        val model = build.known
        return BuildFiles.stamp(model?.buildFiles ?: defaultBuildFiles(build.root), model?.buildCode ?: emptyList())
    }

    private fun publish(build: Build, model: GradleModel) {
        build.codeRoots = model.codeRoots.mapKeys { build.inIde(it.key) }
        build.model = model
        build.asText = null
        // The builds it includes (and its buildSrc) are read too: its code compiles against theirs (producerOf).
        for (dir in model.buildCode) Path.of(dir).takeIf { rootOf(it) == it }?.let(::build)
        changed()
    }

    /**
     * The source set of a build read, and its model, whose compilation makes [file] (its classes' directory, its jar),
     * where [file] is on another build's classpath as built, compiled for [platform]: an included build's code, which
     * that build's compilations take as files Gradle builds first, is read from its sources, as a project of the same
     * build is. A build may make its files elsewhere where another includes it than by itself (a build directory for each
     * build including it): then by the project the including build's model, [from], says makes it. Null where no build
     * read makes it.
     */
    fun producerOf(file: String, from: GradleModel?, platform: GradleModel.Platform): Pair<GradleModel, GradleModel.SourceSet>? {
        // Of the sets a compilation is made of (jvmMain and the commonMain it depends on), the one no other depends
        // on: its module is read over those it depends on.
        fun last(makers: List<GradleModel.SourceSet>) = makers.firstOrNull { set -> makers.none { set.id in it.dependsOn } }
        for (build in builds.values) {
            val model = build.model ?: continue
            last(model.makers[file].orEmpty().filter { it.platform.compilesAs(platform) })?.let { return model to it }
        }
        val included = from?.included?.firstOrNull { it.file == file } ?: return null
        val model = builds.values.firstNotNullOfOrNull { build -> build.model?.takeIf { it.root == included.root } } ?: return null
        val main = model.sourceSets.filter { it.module == included.project && it.platform.compilesAs(platform) && it.id.substringAfterLast(':').endsWith("main", ignoreCase = true) }
        return last(main)?.let { model to it }
    }

    /** The files a build without a model is watched by: its settings and root build scripts. */
    private fun defaultBuildFiles(root: Path): List<String> = (SETTINGS + BUILDS + listOf("gradle.properties")).map { root.resolve(it).toString() }

    // Kept with what the build makes, in its build directory, which its builds make and ignore: nothing kept in the person's
    // directories grows with the projects opened, and a build cleaned is read again.
    private fun cacheFile(root: Path): Path = root.resolve("build").resolve("ditto").resolve("ide-gradle.model")

    private fun readCache(root: Path): GradleModel? = runCatching {
        val file = cacheFile(root)
        if (!file.isRegularFile()) return null
        DataInputStream(Files.newInputStream(file).buffered()).use(GradleModel::read)?.takeIf { it.root == root.toString() }
    }.getOrNull()

    private fun writeCache(root: Path, model: GradleModel) {
        runCatching {
            val file = cacheFile(root)
            Files.createDirectories(file.parent)
            val written = file.resolveSibling(file.fileName.toString() + ".new")
            DataOutputStream(Files.newOutputStream(written).buffered()).use(model::write)
            Files.move(written, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    /** Forgets every build, each read again as it is next asked for: what is still queued for one is not run. */
    fun forget() {
        builds.values.forEach { it.forgotten = true }
        builds.clear()
        roots.clear()
    }

    /** Waits until no build is being read or made, at most [millis], for tests and measures. True where none is. */
    fun awaitIdle(millis: Long): Boolean {
        val until = System.currentTimeMillis() + millis
        runCatching { keptReader.submit {}.get(millis, TimeUnit.MILLISECONDS) }
        while (System.currentTimeMillis() < until) {
            val done = java.util.concurrent.CompletableFuture<Unit>()
            executor.execute { done.complete(Unit) }
            runCatching { done.get(until - System.currentTimeMillis(), TimeUnit.MILLISECONDS) }
            if (done.isDone && builds.values.none { it.syncing || it.making || it.putOffAt != null }) return true
        }
        return false
    }

    /** The longest an analysis waits for a build's kept model to be read, in milliseconds. */
    private const val KEPT_MILLIS = 2_000L

    /** The longest Gradle's run for a build waits for the analyses at work, in seconds. */
    private const val PUT_OFF_SECONDS = 30L

    /** How often a build's files are looked at for changes, in seconds. */
    const val CHECK_SECONDS = 3L

    private val SETTINGS = GRADLE_SETTINGS
    private val BUILDS = listOf("build.gradle.kts", "build.gradle")
}
