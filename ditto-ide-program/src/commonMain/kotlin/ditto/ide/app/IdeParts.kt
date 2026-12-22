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
fun ideSettings(program: EditorProgram, shared: Preferences?): HostSettings<Command> {
    IdeTitleBar.load(shared)
    return HostSettings(shared, Command.STANDARD + Command.LEFT_PANELS, program.keyScopes, program.mainView, program.keyPresets)
}

/**
 * What the IDE keeps of its own (the directories and files opened lately, its window, its docks): `ide` in the product's
 * directory, on the JVM and natively alike.
 */
fun idePreferences(program: EditorProgram): Preferences = Preferences.ofProgram(program.id)

/** The directory a file opened on its own is worked in: its project's root, else its own directory, only if that directory exists. */
fun ideDirectoryOf(file: FilePath): FilePath? =
    (ditto.ide.module.ProjectRoot.of(file) ?: file.parent)?.takeIf { ditto.ide.Disk.isDirectory(it) }

/**
 * The IDE's documents of [session]: New makes a document, and a file opened works in its directory ([ideDirectoryOf]),
 * on the JVM and natively alike. What the IDE keeps of its own goes in [preferences], or nowhere where the session keeps nothing.
 */
fun ideDocuments(session: EditorSession, preferences: Preferences? = session.home.preferences?.let { idePreferences(session.program) }): HostDocuments = with(session) {
    HostDocuments(
        program.name, extensions, log, dialogs, scope, preferences, settings, onQuit, platform, home.recovery,
        newMakesDocument = true, worksWhereOpened = true, directoryOf = ::ideDirectoryOf,
    )
}
