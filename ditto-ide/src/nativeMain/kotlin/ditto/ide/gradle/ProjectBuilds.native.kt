package ditto.ide.gradle

import ditto.ide.Disk
import ditto.ide.code.SharedState
import ditto.ide.jvmPart
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import toolkit.files.FilePath

/**
 * Builds are read in the JVM the program starts inside itself ([BuildModels]), from the first build opened on: what the
 * file tree asks is answered from what was last read there, and [revision] moves as more is read. A directory in no
 * build starts no JVM.
 */
actual object ProjectBuilds {
    private val models: BuildModels? by lazy { jvmPart.service(BuildModelsCodec, BuildModelsCodec.IMPLEMENTATION) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = SynchronizedObject()
    private val opened = HashSet<FilePath>()

    // What was last read: the source roots by their directories, and why reading the build a directory asked about failed.
    @Volatile
    private var roots: Map<FilePath, CodeRoot> = emptyMap()
    private val failures = HashMap<FilePath, String?>()

    private val read = SharedState(0L)

    // Gradle finds a build's root as a settings script at or above a directory, or a buildSrc beside one: so here, unread.
    actual fun inBuild(dir: FilePath): Boolean = generateSequence(dir) { it.parent }.any { at ->
        GRADLE_SETTINGS.any { Disk.isFile(at.resolve(it)) } || (at.name == "buildSrc" && at.parent?.let { outer -> GRADLE_SETTINGS.any { Disk.isFile(outer.resolve(it)) } } == true)
    }

    actual fun codeRootOf(dir: FilePath): CodeRoot? = roots[dir]

    actual fun opened(dir: FilePath) {
        if (!jvmPart.carried) return
        if (!synchronized(lock) { opened.add(dir) }) return
        scope.launch {
            val service = models ?: return@launch
            service.open(dir.text)
            var revision = 0L
            while (true) {
                taken(service)
                revision = service.next(revision)
            }
        }
    }

    actual fun buildFileShown(file: FilePath) {
        if (!jvmPart.carried) return
        scope.launch { if (inBuild(file)) models?.buildFileShown(file.text) }
    }

    // The model as read now, then the revision that shows it.
    private suspend fun taken(service: BuildModels) {
        roots = service.codeRoots().entries.associate { (dir, test) -> FilePath.of(dir) to if (test) CodeRoot.TEST else CodeRoot.SOURCE }
        for (dir in synchronized(lock) { failures.keys.toList() }) {
            val failure = service.failureOf(dir.text)
            synchronized(lock) { failures[dir] = failure }
        }
        read.update { it + 1 }
    }

    actual val revision: Long get() = read.value

    actual suspend fun javaContext(file: FilePath): String? {
        if (!jvmPart.carried) return null
        return models?.javaContext(file.text)
    }

    actual fun failureOf(dir: FilePath): String? {
        synchronized(lock) {
            if (dir in failures) return failures[dir]
            // Asked for the first time: answered as the model is read, from now on.
            failures[dir] = null
            // No build is opened, so none is read, and the JVM is not started to say so: a build opened later says it ([taken]).
            if (opened.isEmpty()) return null
        }
        scope.launch {
            val service = models ?: return@launch
            val failure = service.failureOf(dir.text)
            synchronized(lock) { failures[dir] = failure }
            read.update { it + 1 }
        }
        return null
    }
}
