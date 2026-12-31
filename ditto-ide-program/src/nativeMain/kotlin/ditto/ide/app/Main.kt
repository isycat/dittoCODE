package ditto.ide.app

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.isycat.editormodule.Log
import com.isycat.editormodule.frame.HostScreen
import com.isycat.editormodule.frame.runEditor
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.NativeHost
import ditto.ide.Disk
import ditto.ide.code.CodeThemes
import ditto.ide.code.Language
import ditto.ide.code.Themes
import ditto.ide.module.IdeModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import toolkit.files.FilePath
import toolkit.files.Product
import toolkit.files.programDirectory
import toolkit.files.systemFiles
import toolkit.ui.EditorTheme
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** dittoCODE as a native program on the host's frame ([runEditor]): `ditto-ide [--timed] [--quit-after <seconds>] [file ...]`. */
fun main(args: Array<String>) {
    Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
    EditorPlugins.configure()
    installDittoCodeLanguages()
    if (args.firstOrNull() == "--smoke") {
        require(args.size >= 3) { "--smoke needs the directory to open and the PNG file to write" }
        smokeNative(FilePath.of(args[1]), FilePath.of(args[2]))
        return
    }
    // Before the offer to open files looks at what is registered.
    leaveAppDataHere()
    // Warm the chosen code theme and the opened file's (or directory README's) language off the UI thread while the window opens.
    CodeThemes.ensureLoaded(openingLanguages(args))
    // Pre-warm the native Kotlin analysis library (never Java) in parallel with window startup when opening Kotlin or a Gradle build.
    if (opensKotlinOrGradle(args)) ditto.ide.warmEditorAnalysis()
    // A person started this: what it opens for them outside itself, their browser for a link, it may; a test never does.
    toolkit.shell.Outside.forPerson = true
    val windowIcon = com.isycat.editormodule.frame.iconBeside("dittocode.png")
    val titleBarMark = com.isycat.editormodule.frame.iconBeside("dittocode-mark.png")
    // What the shipped program's smoke test reads: a program that finds neither starts all the same, without its logo.
    if ("--timed" in args) println(if (windowIcon != null && titleBarMark != null) "its icon and its mark are beside it" else "no icon or mark beside it")
    val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline, (titleBarMark ?: windowIcon)?.let { mark -> { mark } }, { Wordmark() }, generalPages(offer = IdeFileTypesChoice), DittoCodeBrand.updates)
    val fileTypes = ideFileTypesOffer(
        toolkit.appshell.nativeFileTypesSystem(),
        toolkit.appshell.nativeLauncherFile(),
        DittoCodeBrand.NAME,
    )
    var documents: HostDocuments? = null
    // The person's keys and settings where the JVM program keeps them, and its documents: a file opened works in its directory.
    runEditor(
        program, args, listOf(IdeModule(), ditto.ide.images.ImagesModule(), EditorPlugins),
        icon = windowIcon,
        titleBarIcon = titleBarMark ?: windowIcon,
        fileTypes = fileTypes,
        settings = ideSettings(program, toolkit.files.Preferences.shared()),
        makeDocuments = { session -> ideDocuments(session).also { reportAs(DittoCodeBrand.ID, DittoCodeBrand.NAME, "native", it) }.also { documents = it } },
        files = ideFiles { documents?.workspace },
    )
}

/**
 * Native packaged smoke test (`ditto-ide --smoke <directory> <png>`): loads bundled fonts and themes, opens [dir] and
 * its first Kotlin file, verifies Rust folds through the linked native library, renders the window off-screen to [picture],
 * and checks the rendered image is non-empty.
 */
private fun smokeNative(dir: FilePath, picture: FilePath) {
    val home = checkNotNull(programDirectory()) { "cannot find program directory" }
    fun readBeside(relative: String) = checkNotNull(Disk.bytes(home.resolve(relative))) { "$relative is not beside $home" }
    toolkit.ui.useSymbolFont(readBeside("fonts/toolkit-symbols.ttf"))
    toolkit.ui.useDittoFonts { readBeside("ditto-fonts/$it") }

    CodeThemes.ensureLoaded()
    val started = TimeSource.Monotonic.markNow()
    while (CodeThemes.current.name == Themes.DITTO_DARK.name) {
        check(started.elapsedNow() < 30.seconds) { "code theme did not load in 30 s" }
        runBlocking { delay(5.milliseconds) }
    }

    val files = ArrayList<FilePath>()
    fun walk(path: FilePath) {
        for (entry in Disk.list(path)) {
            if (Disk.isDirectory(entry)) walk(entry) else files += entry
        }
    }
    walk(dir)
    val kotlin = files.firstOrNull { it.name.endsWith(".kt") }
    val rust = files.firstOrNull { it.name.endsWith(".rs") }
    val rustFolds = rust?.let { file ->
        val text = checkNotNull(Disk.text(file)) { "could not read $file" }.replace("\r\n", "\n")
        Language.forFile(file.name).folding?.regions(text).orEmpty()
    }.orEmpty()
    if (rust != null) check(rustFolds.isNotEmpty()) { "${rust.name} had no folds from native library" }

    val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }
    val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline)
    val documents = HostDocuments(
        DittoCodeBrand.NAME, HostExtensions.of(listOf(IdeModule(), ditto.ide.images.ImagesModule())), Log(), dialogs,
        CoroutineScope(Dispatchers.Unconfined), platform = NativeHost(Dispatchers.Unconfined),
    )
    documents.openDirectory(dir)
    kotlin?.let { documents.open(it) }

    val scene = ImageComposeScene(1400, 900, Density(1f), Dispatchers.Unconfined) {
        EditorTheme { HostScreen(documents, program, null, onSearch = {}) }
    }
    try {
        var frame = 0L
        var image = scene.render(0L)
        repeat(40) {
            runBlocking { delay(10.milliseconds) }
            image.close()
            image = scene.render(++frame * 16_666_667L)
        }
        val pixels = Bitmap.makeFromImage(image).let { bitmap ->
            try {
                checkNotNull(bitmap.readPixels()) { "could not read pixels" }
            } finally {
                bitmap.close()
            }
        }
        check(pixels.asList().chunked(4).distinct().size > 1) { "smoke picture is blank" }
        val bytes = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)?.bytes) { "could not encode PNG" }
        image.close()
        picture.parent?.let(Disk::createDirectories)
        runBlocking { systemFiles.write(picture, bytes) }
        println("ditto-ide native smoke: ${documents.documents.size} open, ${rustFolds.size} folds in ${rust?.name}, picture ${picture.text} (${bytes.size} bytes)")
    } finally {
        scene.close()
        documents.documentContext.close()
    }
}
