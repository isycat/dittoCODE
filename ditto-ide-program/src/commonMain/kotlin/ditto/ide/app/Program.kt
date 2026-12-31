package ditto.ide.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import com.isycat.compose.ditto.RecentDocument
import com.isycat.compose.ditto.StartAction
import com.isycat.editormodule.Command
import com.isycat.editormodule.frame.HostStart
import com.isycat.editormodule.frame.recentMenu
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.ProgramAbout
import ditto.ide.LanguageModule
import ditto.ide.code.CodeThemes
import ditto.ide.displayPath
import ditto.ide.kotl.KotlModule
import ditto.ide.module.DittoLanguages
import ditto.ide.module.IdeCode
import toolkit.appshell.PreferencesPage
import toolkit.text.loc
import toolkit.ui.Icons
import toolkit.ui.MenuItem
import toolkit.ui.Theme
import toolkit.ui.keyCaps
import toolkit.updates.UpdaterConfig

/** Gives the editor every language module dittoCODE ships with, including its optional in-process kotl support. */
fun installDittoCodeLanguages() = LanguageModule.install(DittoLanguages.modules + KotlModule)

private fun openingPaths(args: Array<String>): List<toolkit.files.FilePath> {
    val paths = ArrayList<toolkit.files.FilePath>(2)
    var skipNext = false
    for (arg in args) {
        if (skipNext) {
            skipNext = false
            continue
        }
        if (arg == "--quit-after") {
            skipNext = true
            continue
        }
        if (arg.startsWith("--")) continue
        val path = toolkit.files.FilePath.of(arg)
        if (ditto.ide.Disk.exists(path)) paths += path
    }
    return paths
}

/** Languages of the file(s) [args] open (or the opened directory's README), to warm beside window start. */
internal fun openingLanguages(args: Array<String>): List<ditto.ide.code.Language> {
    val paths = openingPaths(args)
    val given = paths.firstOrNull() ?: return emptyList()
    val file = given.takeIf { ditto.ide.Disk.isFile(it) }
    val dir = if (ditto.ide.Disk.isDirectory(given)) given else null
    val then = paths.getOrNull(1)?.takeIf { file == null && ditto.ide.Disk.isFile(it) }
    val target = file ?: then ?: dir?.let { ditto.ide.module.IdeDirectory.readmeOf(it) } ?: return emptyList()
    return listOf(ditto.ide.code.Language.forFile(target.name))
}

/** Whether [args] opens a Kotlin file or a Gradle directory, so native Kotlin analysis can pre-warm beside window startup. */
internal fun opensKotlinOrGradle(args: Array<String>): Boolean {
    val paths = openingPaths(args)
    val given = paths.firstOrNull() ?: return false
    val file = given.takeIf { ditto.ide.Disk.isFile(it) }
    val dir = if (ditto.ide.Disk.isDirectory(given)) given else null
    val then = paths.getOrNull(1)?.takeIf { file == null && ditto.ide.Disk.isFile(it) }
    val targetFile = file ?: then
    if (targetFile != null && (targetFile.name.endsWith(".kt", ignoreCase = true) || targetFile.name.endsWith(".kts", ignoreCase = true))) return true
    if (dir != null) {
        for (marker in GRADLE_MARKERS) if (ditto.ide.Disk.isFile(dir.resolve(marker))) return true
    }
    return false
}

private val GRADLE_MARKERS = arrayOf("settings.gradle.kts", "build.gradle.kts", "settings.gradle", "build.gradle")

/**
 * The standalone IDE as a program on the editor-module host, the same on the JVM and natively: [name], working in a
 * directory (its files at the left, from the IDE module), Find in Files in its menu, [pages] in Preferences, and with no
 * directory open the host's start page, with [mark] (its icon where null), [name], as [wordmark] writes it, and [tagline];
 * in the host's colours, the ditto design's. It updates itself from [updates], from nowhere where null.
 */
fun ideProgram(
    name: String,
    tagline: () -> String,
    mark: (@Composable () -> Painter)? = null,
    wordmark: (@Composable () -> Unit)? = null,
    pages: (HostDocuments) -> List<PreferencesPage> = { emptyList() },
    updates: UpdaterConfig? = null,
): EditorProgram {
    IdeCode.findInMenu = true
    lateinit var program: EditorProgram
    program = EditorProgram(
        id = "ide",
        name = name,
        directories = true,
        showsWarnings = true,
        splits = true,
        // No tab for the start: with a directory open the middle is bare, and with none open the start page is the window.
        startTab = false,
        // Files open from the tree and from search, so no plus stands after the tabs.
        newTab = false,
        // Its first start asks which keys the person wants: dittoCODE's, or IntelliJ IDEA's or VS Code's as they ship.
        keyPresets = ditto.ide.keys.KeyPresets.forThisSystem,
        menu = { state -> listOf(MenuItem("Find in files…".loc, state.settings.keymap.label(ditto.ide.IdeKeys.of(ditto.ide.CODE_KEYS, ditto.ide.code.CodeEditor.FIND_IN_FILES)), Icons.Search, enabled = state.workspace != null) { IdeCode.of(state.documentContext).projectFind.open(null) }) },
        pages = pages,
        titleBar = { state -> IdeTitleBar.titleBarText(state.workspace?.name, IdeTitleBar.showProductName, Theme.colors.textMuted, Theme.colors.accent) },
        // No view of the IDE's fits a selection in.
        without = setOf(Command.FRAME),
        about = ProgramAbout(tagline(), DITTO_CODE_VERSION, mark, wordmark),
        updates = updates,
        start = { state -> if (state.workspace == null) Start(state, program) else Empty() },
    )
    return program
}

/** A directory open with no file in front: the middle stays bare, in an empty code editor's colour, with no line saying how to open a file (F12); the files are at its left. */
@Composable
private fun Empty() {
    Box(Modifier.fillMaxSize().background(CodeThemes.current.palette.background))
}

/** With no directory open: open one, or one opened lately. */
@Composable
private fun Start(state: HostDocuments, program: EditorProgram) = HostStart(
    state, program,
    actions = listOf(
        StartAction("Open a directory…".loc, "", Icons.Directory, onClick = state::chooseDirectory),
        StartAction("New file".loc, "", Icons.Plus, keyCaps(state.settings.keymap.label(Command.NEW)), onClick = state::newDocument),
    ),
    recent = state.recentDirectoriesKept.map { kept ->
        val directory = kept.file
        val shown = displayPath(directory)
        RecentDocument(
            if (shown == "~") shown else directory.name.ifEmpty { shown },
            shown,
            kept.missing,
            { state.findRecentDirectory(directory) },
            { state.forgetRecentDirectory(directory) },
            menu = { recentMenu(state, directory, kept.missing) },
            onOpen = { state.openDirectory(directory) },
            icon = Icons.Directory,
        )
    },
    recentName = "Opened lately".loc,
)
