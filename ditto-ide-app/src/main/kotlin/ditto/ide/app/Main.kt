package ditto.ide.app

import ditto.ide.markdown.readAhead
import toolkit.files.filePath
import toolkit.files.path
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import com.isycat.editormodule.Command
import ditto.ide.module.editorExtensions
import ditto.ide.module.sayLeftOut
import ditto.ide.plugins.Plugin
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.EditorSession
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.frame.HostScreen
import com.isycat.editormodule.host.HostSettings
import com.isycat.editormodule.host.SessionHome
import com.isycat.editormodule.host.sessionHome
import com.isycat.editormodule.frame.HostWindows
import com.isycat.editormodule.frame.WindowDialogs
import com.isycat.editormodule.frame.rememberHostWindowState
import ditto.ide.module.IdeDirectory
import toolkit.files.Preferences
import ditto.ide.code.CodeThemes
import toolkit.ui.EditorTheme
import toolkit.ui.InterfaceSetup
import toolkit.ui.OffScreen
import toolkit.ui.OpeningCard
import toolkit.ui.SwingPainting
import java.nio.file.Files
import java.nio.file.Path

private const val STARTING = "Starting"
private const val OPENING = "Opening the window"

/** The file beside the preferences that keeps how long each step of the IDE's last start took, for its opening card. */
private const val OPENING_TIMINGS = "ide-opening-times.txt"

/**
 * The standalone IDE: the code editors on their own, as the program [product] names and draws
 * (`<program> [dir]` opens the directory, a file opens its build's root (ditto.ide.module.ProjectRoot) or else its directory, with it in front; with none, the start page). dittoCODE's
 * main calls this with its product.
 * Its preferences (the code theme, its font, formatting) are the product's, so a choice made in one of its programs holds
 * in the others.
 *
 * `--off-screen` runs it where no screen shows it, as checks do; `--timed` prints how long after the process started
 * each step of its start ended, its card was asked for and its window first drew (and, given a Kotlin file, its first analysis' colours), and, started by its single-file launcher, how long after the person
 * started it the launcher's splash showed and its card was asked for, then ends. `--write-splash <directory>` draws the card the
 * single-file launcher shows as it starts (OpeningCard.writeSplash), as its build does, and ends.
 * `--check-resolution <directory> [file]` analyses every Kotlin file under the directory as the IDE would open it, with no
 * window, prints (to the file, where named) each file's errors and their totals ([ditto.ide.code.kotlin.ResolutionCheck]), and ends: 0 where there
 * are none, 1 where there are. Rust files are counted too, as the editor shows them as typed and after a save, beside
 * `cargo check`'s ([ditto.ide.code.rust.RustResolutionCheck]); `--check-resolution-rust` counts the Rust files alone.
 */
fun runIde(args: Array<String>, product: IdeProduct) {
    toolkit.files.Product.start(product.id, product.company)
    installDittoCodeLanguages()
    /** Prints, for `--timed`, how long after the process started a step of the start ended. */
    fun startStep(step: String) = println("${product.program} step $step: ${sinceStart()} ms")
    val timed = "--timed" in args
    // The toolkit's own steps (the first window's surface and first frame) printed with the IDE's.
    if (timed) toolkit.ui.StartSteps.program = product.program
    if (timed) startStep("main started")
    // Every process it starts (Gradle's daemons, rust-analyzer, slangd, cargo) ends with it, however it ends.
    toolkit.shell.OwnProcesses.contain()
    if (args.firstOrNull() == "--check-resolution" || args.firstOrNull() == "--check-resolution-rust") {
        val rustOnly = args.first() == "--check-resolution-rust"
        require(args.size in 2..3) { "--check-resolution needs the directory to check, and may name the file to write to" }
        val dir = Path.of(args[1]).toAbsolutePath().normalize()
        val out = args.getOrNull(2)?.let { java.io.PrintStream(Files.newOutputStream(Path.of(it)), true, Charsets.UTF_8) } ?: System.out
        val result = if (rustOnly) ditto.ide.code.kotlin.ResolutionCheck.Result(emptyList(), emptyMap())
        else ditto.ide.code.kotlin.ResolutionCheck.check(dir, IdeDirectory.sourceDirectoryOf(dir.filePath).path, out)
        if (!rustOnly) ditto.ide.code.kotlin.ResolutionCheck.report(dir, result, out)
        // The Rust files too: rust-analyzer's problems as the editor shows them, beside `cargo check`'s.
        val rust = ditto.ide.code.rust.RustResolutionCheck.check(dir, out)
        ditto.ide.code.rust.RustResolutionCheck.report(dir, rust, out)
        out.flush()
        ditto.ide.gradle.GradleBuilds.reads = false
        ditto.ide.gradle.GradleBuilds.stopDaemons()
        kotlin.system.exitProcess(if (result.errors == 0 && result.buildFailures.isEmpty() && rust.errors == 0 && rust.failures.isEmpty()) 0 else 1)
    }
    if (args.firstOrNull() == "--write-splash") {
        require(args.size == 2) { "--write-splash needs the directory to write the card's pictures in" }
        return OpeningCard.writeSplash(Path.of(args[1]), product.name, product.splashLogo(256), STARTING, OpeningCard.mark(product.accent, product.wordmark), listOf("--smoke"), "--off-screen")
    }
    // Off the screen on Windows, a private desktop is where it runs: started on the person's, it runs again there.
    if ("--off-screen" in args) toolkit.ui.host.PrivateDesktop.startThere(args)?.let { kotlin.system.exitProcess(it) }
    // First, before any window: the app's taskbar id, so its windows share its pinned icon's button (Windows alone).
    toolkit.shell.AppUserModel.claim()
    // A person started this: what it opens for them outside itself, as their code editor, it may; a test never does.
    toolkit.shell.Outside.forPerson = true
    startCrashReports(args)
    if (timed) startStep("crash reports installed")
    if (args.firstOrNull() == "--smoke") return smoke(product, Path.of(args[1]), Path.of(args[2]))
    if ("--off-screen" in args) System.setProperty("toolkit.offScreen", "true").also { toolkit.ui.OffScreen.install() }
    if (timed) startStep("main entered")
    val program = ideProgram(product)
    val paths = args.filter { !it.startsWith("--") }.mapNotNull { runCatching { Path.of(it).toAbsolutePath().normalize() }.getOrNull() }
    val given = paths.firstOrNull()
    // A file opens with its build's root where its path shows one (ProjectRoot), else with its own directory.
    val dir = given?.let { if (Files.isDirectory(it)) it else ditto.ide.module.ProjectRoot.of(it.filePath)?.path ?: it.parent }
    val file = given?.takeIf { Files.isRegularFile(it) }
    // A directory given with a file after it (`ditto-ide <dir> <file>`, as `code <dir> <file>`): the directory opens as
    // it alone does (its README's preview), and the file once the window has drawn, as the person opening it then.
    val then = paths.getOrNull(1)?.takeIf { file == null && Files.isRegularFile(it) }
    // The chosen code theme made ready while the window opens, the language of the file it opens with (a directory's
    // README) first, so that file shows in it coloured without waiting on every other language's grammar. Before the
    // modules install, as the IDE's module asks for the theme too.
    CodeThemes.ensureLoaded(listOfNotNull((file ?: then ?: dir?.let { IdeDirectory.readmeOf(it.filePath)?.path })?.let { ditto.ide.code.Language.forFile(it.fileName.toString()) }))
    // The person's keys read and the modules on the class path installed while the interface is set up and the card
    // shows: the window's first composition then finds them made.
    val parts = java.util.concurrent.CompletableFuture.supplyAsync { IdeParts.of(program) }
    // A Kotlin file's compiler made ready while the window opens: its first colours come seconds sooner.
    val kotlinFile = (file ?: then)?.takeIf { ditto.ide.code.kotlin.KotlinColouring.colours(it) }
    // Gradle read once the start is shown (its window drawn, and the file it opened with analysed), which its daemon
    // slowed by seconds: until then the build is as it was kept.
    val startShown = java.util.concurrent.CompletableFuture<Unit>()
    ditto.ide.gradle.GradleBuilds.readAfter(startShown)
    kotlinFile?.let { javax.swing.SwingUtilities.invokeLater { ditto.ide.code.kotlin.KotlinColouring.prepare(it, dir?.let { IdeDirectory.sourceDirectoryOf(it.filePath).path }) } }
    // A Markdown file given, else the README a directory shows as it opens (IdeDirectory.previewReadme), read as a
    // document while the window opens: its view's first frame then finds it read.
    (file ?: dir?.let { IdeDirectory.readmeOf(it.filePath)?.path })?.let { ditto.ide.markdown.Markdown.readAhead(it) }
    // As the editor: popups as windows of their own, the interface through OpenGL, AWT without Direct3D or holes cut
    // in the interface's window.
    InterfaceSetup.prepare()
    if (timed) startStep("interface set up")
    // Dark from its first moment, and the card the editor and the apps open with, at once, until its window has drawn.
    javax.swing.SwingUtilities.invokeAndWait(SwingPainting::dark)
    val card = OpeningCard.show(product.name, { product.splashLogo(256) }, listOf(STARTING, OPENING), Preferences.shared().directory.resolve(OPENING_TIMINGS).takeUnless { OffScreen.running }, OpeningCard.mark(product.accent, product.wordmark))
    if (timed) {
        println("${product.program} card asked for: ${sinceStart()} ms")
        toolkit.shell.LauncherSplash.launched?.let { launched ->
            val splash = toolkit.shell.LauncherSplash.shown?.let { java.time.Duration.between(launched, it).toMillis() }
            println("${product.program} after launch: splash shown ${splash ?: "never"} ms, card asked for ${java.time.Duration.between(launched, java.time.Instant.now()).toMillis()} ms")
        }
    }
    javax.swing.SwingUtilities.invokeAndWait(SwingPainting::tiled)
    // What the first picture does not need waits until the window has drawn (toolkit.ui.FirstPicture).
    toolkit.ui.FirstPicture.hold()
    val preferences = if (OffScreen.running) null else idePreferences(program)
    // Its unsaved work kept against a crash and its log, where the native program keeps them; off the screen, nothing.
    // The log's oldest runs go on the IO threads, for as long as the program runs.
    val home = if (OffScreen.running) SessionHome.NOTHING
    else sessionHome(toolkit.files.Product.home().resolve(program.id).filePath, program.id, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO))
    // The keys and modules made before the first composition starts: Compose state made on another thread while that
    // composition's snapshot is open cannot be read in it ("created after the snapshot was taken"), as on a busy machine.
    val made = parts.join()
    // Where a failure of the interface ends it, what is unsaved is kept first, and offered back at the next start.
    var running: HostDocuments? = null
    toolkit.ui.host.runApplication(onFailure = { running?.let(::keepAfterFailure) }) {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val state = androidx.compose.runtime.remember {
            if (timed) startStep("composition started")
            card.step(OPENING)
            ideSession(program, scope, made, home, onQuit = ::exitApplication).documents.also { s ->
                running = s
                reportAs(product.id, product.name, "desktop", s)
                dir?.let { s.openDirectory(it.filePath) }
                file?.let { s.open(it.filePath) }
                if (timed) startStep("directory opened")
            }
        }
        // Started from its own launcher, as it ships, it offers to open .kotl files and be listed under Open with for code; off the screen, nothing.
        val fileTypes = androidx.compose.runtime.remember {
            val launcher = toolkit.shell.Launcher.path?.takeUnless { OffScreen.running }?.let { Path.of(it) }
            val system = toolkit.shell.Associations.of()?.let { associations ->
                object : toolkit.appshell.FileTypesSystem {
                    override fun associated(app: toolkit.shell.FileOpener, launcher: toolkit.files.FilePath) = associations.associated(app, launcher.path)
                    override fun associate(app: toolkit.shell.FileOpener, launcher: toolkit.files.FilePath) = associations.associate(app, launcher.path)
                }
            }
            val openWith = IdeCodeFiles(product.name, IdeFiles.TYPES.filterNot { it.extension.equals("kotl", ignoreCase = true) })
            ideFileTypesOffer(system, launcher?.filePath, product.name, openWith)
        }
        androidx.compose.runtime.LaunchedEffect(fileTypes) {
            fileTypes.look()
            if (!OffScreen.running) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    IdeDocumentIcons.install(KotlFiles(product.name))
                    IdeDocumentIcons.install(IdeFiles(product))
                }
            }
        }
        // Its windows' taskbar wears the rounded-tile logo; the top-left title bar wears the borderless transparent mark.
        val icon = toolkit.ui.drawnIcon(product.logo)
        val titleBarIcon = toolkit.ui.drawnIcon(product.splashLogo)
        val files = androidx.compose.runtime.remember { ideFiles { state.workspace } }
        androidx.compose.runtime.CompositionLocalProvider(toolkit.ui.LocalAppIcon provides titleBarIcon, LocalIdeProduct provides product, toolkit.ui.LocalFilesInWindow provides files) {
            HostWindows(state, program, rememberHostWindowState(preferences), icon, fileTypes) {
                if (timed) androidx.compose.runtime.remember { startStep("window made") }
                // Put away once the window's first frame is drawn.
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    androidx.compose.runtime.withFrameNanos {}
                    card.close()
                    toolkit.ui.FirstPicture.drawn()
                    if (timed) println("${product.program} window drawn: ${sinceStart()} ms")
                    then?.let { state.open(it.filePath) }
                    // Where the file's marks were kept from before ([ditto.ide.code.kotlin.StoredMarks]), when they are drawn.
                    if (timed && kotlinFile != null) {
                        // Given before the first frame, they were drawn in it.
                        if (ditto.ide.code.kotlin.KotlinFollow.storedGiven > 0) println("${product.program} stored colours: with the window")
                        else launch {
                            androidx.compose.runtime.snapshotFlow { ditto.ide.code.kotlin.KotlinFollow.storedGiven }.first { it > 0 }
                            androidx.compose.runtime.withFrameNanos {}
                            println("${product.program} stored colours: ${sinceStart()} ms")
                        }
                    }
                    if (kotlinFile != null) androidx.compose.runtime.snapshotFlow { ditto.ide.code.kotlin.KotlinFollow.ended }.first { it > 0 }
                    // The start shown, the build is read from Gradle; a timed start ends here, so it starts no Gradle.
                    if (!timed) startShown.complete(Unit)
                    else {
                        // A Kotlin file given: once its first analysis' colours are drawn too, as its archive's start
                        // (packageIde) then holds the compiler's classes as well.
                        if (kotlinFile != null) {
                            // However long it takes: what ends a start that never gets there is its runner's limit
                            // on the work it does (packaging's work limit), not the time passing,
                            // which a busy machine stretches.
                            androidx.compose.runtime.snapshotFlow { ditto.ide.code.kotlin.KotlinFollow.analysed }.first { it > 0 }
                            androidx.compose.runtime.withFrameNanos {}
                            println("${product.program} file analysed: ${sinceStart()} ms")
                        }
                        exitApplication()
                    }
                }
            }
        }
    }
    // Ended as Compose's own application ends its process, with every window closed: the run ended well.
    toolkit.crash.Crashes.ended()
    ditto.ide.gradle.GradleBuilds.reads = false
    ditto.ide.gradle.GradleBuilds.stopDaemons()
    kotlin.system.exitProcess(0)
}

/** Keeps what [documents] have unsaved as a failure ends the IDE, for [KEPT_WITHIN_MILLIS] at most. On AWT's event thread, which waits. */
private fun keepAfterFailure(documents: HostDocuments) {
    val kept = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(KEPT_WITHIN_MILLIS) { documents.keepAfterFailure() } }
    if (kept == null) documents.log.warning("the unsaved work was not kept within $KEPT_WITHIN_MILLIS ms")
}

/** How long a failure's end waits for the unsaved work to be written. */
private const val KEPT_WITHIN_MILLIS = 5_000L

/**
 * Whatever ends the IDE is kept in a report, and shown as it next opens. A run off the screen is a check's, never the
 * person's, and keeps nothing of theirs (preferences, opening times): nor its end, which a check that stops it outright
 * (an install's warm run) would show them as their crash. Its failures are its exit code and its output.
 */
internal fun startCrashReports(args: Array<String>) {
    if ("--off-screen" in args) return
    toolkit.crash.Crashes.install("ide")
    // An exception out of its start ends the IDE: kept as its crash report, then said as Java says it.
    Thread.currentThread().uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { thread, failure ->
        toolkit.crash.Crashes.exception(thread, failure)
        thread.threadGroup?.uncaughtException(thread, failure) ?: failure.printStackTrace()
    }
}

/**
 * What the IDE's documents ([ideDocuments]) are made of that takes a while to make: the person's keys and interface
 * settings, in the preferences every program of the product shares ([shared]), with Alt+1 for the files docked at the left;
 * and the IDE module with whatever other modules are on the class path (a distribution's languages), installed.
 */
internal class IdeParts(val settings: HostSettings<Command>, val extensions: HostExtensions) {
    companion object {
        /** [leftOut] is told of each plugin whose editors this program cannot run, and why. */
        fun of(
            program: EditorProgram, shared: Preferences? = if (OffScreen.running) null else Preferences.shared(),
            leftOut: (Plugin, Throwable) -> Unit = ::sayLeftOut,
        ) = IdeParts(ideSettings(program, shared), HostExtensions.of(editorExtensions(leftOut = leftOut)))
    }
}

/**
 * The IDE's run on the host, of [parts]: the session every program on it runs as, natively too, with the documents the IDE
 * has everywhere ([ideDocuments]); what lasts beyond it in [home].
 */
internal fun ideSession(
    program: EditorProgram,
    scope: kotlinx.coroutines.CoroutineScope,
    parts: IdeParts = IdeParts.of(program),
    home: SessionHome = SessionHome.NOTHING,
    dialogs: com.isycat.editormodule.host.HostDialogs = WindowDialogs,
    platform: com.isycat.editormodule.host.HostPlatform = com.isycat.editormodule.host.systemHost,
    onQuit: () -> Unit = {},
): EditorSession = EditorSession(
    program, emptyList(), scope, dialogs, home, onQuit, platform, shared = parts.settings, installed = parts.extensions,
    makeDocuments = { session -> ideDocuments(session) },
)

/**
 * `<program> --smoke <directory> <png>`: the window as it would show [dir], its first shader or else Kotlin file in front, drawn
 * off the screen into [picture] once the Kotlin compiler has analysed it (its colours and problems, shader errors
 * among them, drawn), and that file's folds found, which reads it with the Kotlin compiler, and its first Rust file's,
 * which rust-analyzer reads in the native IDE library; exits 1 where any of it fails. A package is checked with it
 * without opening a window.
 */
private fun smoke(product: IdeProduct, dir: Path, picture: Path) {
    val code = runCatching {
        CodeThemes.ensureLoaded()
        val program = ideProgram(product)
        var state: HostDocuments? = null
        javax.swing.SwingUtilities.invokeAndWait {
            state = ideSession(program, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Swing)).documents.also { it.openDirectory(dir.toAbsolutePath().normalize().filePath) }
        }
        val documents = state!!
        // A dialect's file of declarations first (a shader), which is analysed with its own compiler's checks as well as Kotlin's.
        val kotlin = Files.walk(dir).use { files -> files.filter { ditto.ide.code.kotlin.KotlinDialects.isDeclarations(it.fileName.toString()) }.sorted().findFirst().orElse(null) }
            ?: Files.walk(dir).use { files -> files.filter { it.toString().endsWith(".kt") }.findFirst().orElse(null) }
        kotlin?.let { javax.swing.SwingUtilities.invokeAndWait { documents.open(it.filePath) } }
        val folds = kotlin?.let { ditto.ide.code.kotlin.KotlinFolding.regions(Files.readString(it)) }
        // A Rust file's folds, which rust-analyzer finds in the package's native library.
        val rust = Files.walk(dir).use { files -> files.filter { it.toString().endsWith(".rs") }.findFirst().orElse(null) }
        val rustFolds = rust?.let { ditto.ide.code.languages.RustLanguage.folding?.regions(Files.readString(it).replace("\r\n", "\n")) }
        // Drawn on the interface's thread, its work dispatched there, as the window draws: state other threads change
        // (the code theme made ready, the colouring) is then read on one thread only.
        var scene: androidx.compose.ui.ImageComposeScene? = null
        javax.swing.SwingUtilities.invokeAndWait {
            scene = androidx.compose.ui.ImageComposeScene(1400, 900, androidx.compose.ui.unit.Density(1f), kotlinx.coroutines.Dispatchers.Swing) {
                androidx.compose.runtime.CompositionLocalProvider(LocalIdeProduct provides product) {
                    EditorTheme { HostScreen(documents, program, null, onSearch = {}) }
                }
            }
        }
        try {
            // Frames as the window draws them, a frame's time apart, until the file has opened and the Kotlin file's
            // first analysis has given its colours and problems (the interface's thread is free between frames, as that
            // analysis' results come in on it), then a few more: the picture shows the file as it reads once analysed.
            val analysedBefore = ditto.ide.code.kotlin.KotlinFollow.analysed
            val deadline = System.nanoTime() + SMOKE_ANALYSIS_SECONDS * 1_000_000_000L
            var frame = 0L
            var image: org.jetbrains.skia.Image? = null
            fun render() = javax.swing.SwingUtilities.invokeAndWait { image = scene!!.render(frame++ * 16_666_667L) }
            repeat(30) { render() }
            while (kotlin != null && (documents.documents.isEmpty() || ditto.ide.code.kotlin.KotlinFollow.analysed == analysedBefore) && System.nanoTime() < deadline) {
                Thread.sleep(16)
                render()
            }
            // The file's build read by Gradle, which gives the libraries its code names, and the file analysed with what
            // Gradle read: the picture shows it as the person sees it once the build is read.
            if (kotlin != null) {
                check(ditto.ide.gradle.GradleBuilds.awaitIdle(SMOKE_GRADLE_MINUTES * 60_000)) { "Gradle did not read the build in $SMOKE_GRADLE_MINUTES minutes" }
                ditto.ide.gradle.GradleBuilds.buildOf(kotlin)?.let { build ->
                    check(build.failure == null) { "Gradle could not read ${build.root}: ${build.failure}" }
                    checkNotNull(build.model) { "Gradle gave no model of ${build.root}" }
                }
                val analysedDeadline = System.nanoTime() + SMOKE_ANALYSIS_SECONDS * 1_000_000_000L
                while (!ditto.ide.code.kotlin.KotlinColouring.givenWithBuildAsRead(kotlin) && System.nanoTime() < analysedDeadline) {
                    Thread.sleep(16)
                    render()
                }
                check(ditto.ide.code.kotlin.KotlinColouring.givenWithBuildAsRead(kotlin)) { "${kotlin.fileName} was not analysed with its build's model in $SMOKE_ANALYSIS_SECONDS s (${ditto.ide.code.kotlin.KotlinColouring.buildReadState(kotlin)})" }
            }
            repeat(10) { render() }
            Files.createDirectories(picture.toAbsolutePath().parent)
            Files.write(picture, image!!.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
        } finally {
            javax.swing.SwingUtilities.invokeAndWait { scene?.close() }
        }
        val open = documents.documents.size
        println("${product.program} smoke: $open open, ${folds?.size ?: 0} folds in ${kotlin?.fileName}, ${rustFolds?.size ?: 0} in ${rust?.fileName}, picture $picture")
        // The program its windows belong to and the taskbar id it claimed: a single file's own, and none, where it is one.
        val claimed = toolkit.shell.AppUserModel.claimed()
        println("${product.program} smoke: program ${ProcessHandle.current().info().command().orElse("unknown")}, single file ${toolkit.shell.Launcher.singleFile ?: "none"}, taskbar id ${claimed ?: "none"}")
        // Only Windows has a process id to claim; elsewhere each window carries it (toolkit.ui.host.TaskbarEntry).
        val expected = if (System.getProperty("os.name").startsWith("Windows")) toolkit.shell.AppUserModel.id else null
        check(claimed == expected) { "the taskbar id is $claimed, not $expected" }
        check(kotlin == null || open > 0) { "${kotlin?.fileName} did not open" }
        // Its problems as the IDE finds them with its build's libraries: none, as the code compiles.
        kotlin?.let { file ->
            val errors = ditto.ide.code.kotlin.KotlinColouring.problemsOf(listOf(file.toAbsolutePath().normalize()), IdeDirectory.sourceDirectoryOf(dir.filePath).path)
                .values.flatten().filter { it.error }
            check(errors.isEmpty()) { "${file.fileName} shows ${errors.size} errors, as ${errors.take(5).joinToString("; ") { it.message }}" }
        }
        javax.swing.SwingUtilities.invokeAndWait { documents.documentContext.close() }
        0
    }.getOrElse {
        it.printStackTrace()
        // Last, so a log that keeps a failure's last lines keeps what failed.
        System.err.println("${product.program} smoke failed: ${it.message}")
        1
    }
    ditto.ide.gradle.GradleBuilds.reads = false
    ditto.ide.gradle.GradleBuilds.stopDaemons()
    kotlin.system.exitProcess(code)
}

/** How long the smoke test waits for its Kotlin file's first analysis, in seconds. */
private const val SMOKE_ANALYSIS_SECONDS = 60L

/** How long the smoke test waits for Gradle to read its Kotlin file's build, in minutes. */
private const val SMOKE_GRADLE_MINUTES = 5L

/** Milliseconds since the process started, as the system counts them ([toolkit.shell.ProcessAge]). */
private fun sinceStart(): Long = toolkit.shell.ProcessAge.millis() ?: -1L
