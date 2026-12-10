package ditto.ide

import toolkit.files.FilePath
import toolkit.files.Preferences

/**
 * Where the code editors keep the person's choices now: [store] (the program's preferences or dittoCODE's) and [home],
 * the directory their files are kept in (imported themes). On the JVM, [IdeSettings]' choice; natively the program is
 * dittoCODE, so dittoCODE's own (`~/.dittocode`).
 */
internal expect object EditorSettings {
    val store: Preferences?

    val home: FilePath
}
