package ditto.ide.code

import ditto.ide.LanguageServices
import ditto.ide.awaitFirstPicture
import ditto.ide.filesToRead
import ditto.ide.ioDispatcher
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import toolkit.files.FilePath
import toolkit.ui.spell.ProjectWords
import toolkit.ui.spell.SpellChecking

/** The words of the projects opened in this run, right in their prose. */
internal object ProjectSpelling {
    private val lock = SynchronizedObject()
    private val learnt = HashSet<FilePath>()

    // Its own: a document that closes meanwhile stops nothing.
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /**
     * Teaches the spell checker the words of the project in [root], its names and its libraries' classes, once per project,
     * after the first window has drawn: up to 64 MB are read.
     */
    fun learn(root: FilePath) {
        if (!synchronized(lock) { learnt.add(root) }) return
        scope.launch {
            try {
                awaitFirstPicture()
                installSystemSpelling()
                SpellChecking.addProjectWords(ProjectWords.of(root, LanguageServices.libraries(), filesToRead()))
            } catch (_: Exception) {
                // Not read (the directory went, or can't be listed): read again when it is next asked for.
                synchronized(lock) { learnt.remove(root) }
            }
        }
    }
}
