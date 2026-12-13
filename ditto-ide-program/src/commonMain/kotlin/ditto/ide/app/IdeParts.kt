package ditto.ide.app

import com.isycat.editormodule.Command
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.EditorSession
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostSettings
import toolkit.files.FilePath
import toolkit.files.Preferences

/**
 * The person's keys and interface settings, in the preferences every program of the product shares ([shared]), with
 * Alt+1 for the files docked at the left: the same on the JVM and natively.
 */
fun ideSettings(program: EditorProgram, shared: Preferences?): HostSettings<Command> =
    HostSettings(shared, Command.STANDARD + Command.LEFT_PANELS, program.keyScopes, program.mainView, program.keyPresets)

/** The directory a file opened on its own is worked in: its project's root, else its own directory. */
fun ideDirectoryOf(file: FilePath): FilePath? = ditto.ide.module.ProjectRoot.of(file) ?: file.parent

/**
 * The IDE's documents of [session]: New makes a document, and a file opened works in its directory ([ideDirectoryOf]),
 * as the JVM program's do.
 */
fun ideDocuments(session: EditorSession): HostDocuments = with(session) {
    HostDocuments(
        program.name, extensions, log, dialogs, scope, home.preferences, settings, onQuit, platform, home.recovery,
        newMakesDocument = true, worksWhereOpened = true, directoryOf = ::ideDirectoryOf,
    )
}
