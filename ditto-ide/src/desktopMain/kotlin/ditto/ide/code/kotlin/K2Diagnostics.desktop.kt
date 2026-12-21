package ditto.ide.code.kotlin

import ditto.ide.Disk
import ditto.ide.code.Programs
import ditto.ide.ioDispatcher
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import kotlin.random.Random

/** JetBrains' GraalVM kotlinc image. The JDK supplies API definitions, no JVM is launched. */
actual fun standaloneK2(): K2Diagnostics? {
    val home = Disk.environment("DITTO_K2_HOME")?.let(FilePath::of) ?: return null
    val java = Disk.environment("JAVA_HOME")?.let(FilePath::of) ?: return null
    val cache = Disk.environment("DITTO_K2_CACHE")?.let(FilePath::of) ?: return null
    return nativeK2(home, java, cache)
}

/** The caller supplies a private, writable cache directory and trusted toolchain paths. */
fun nativeK2(home: FilePath, java: FilePath, cache: FilePath, classpath: List<FilePath> = emptyList()): K2Diagnostics {
    require(home.isAbsolute && java.isAbsolute && cache.isAbsolute && classpath.all { it.isAbsolute })
    val program = home.resolve("bin/kotlinc-native-image" + if (Disk.windows) ".exe" else "")
    val arguments = buildList {
        add(program.text)
        add("-Djava.home=$java")
        add("-Dkotlin.home=$home")
        add("-Xrender-internal-diagnostic-names")
        if (classpath.isNotEmpty()) {
            add("-classpath")
            add(classpath.joinToString(Disk.pathSeparator.toString()))
        }
        add("-d")
        add("out")
    }
    return K2Diagnostics { files ->
        withContext(ioDispatcher) {
            val dir = cache.resolve("k2-" + Random.nextLong().toULong().toString(16))
            check(!Disk.exists(dir))
            Disk.makeDirectories(dir)
            try {
                val names = files.mapIndexed { i, file ->
                    val name = "Buffer$i.kt"
                    Disk.write(dir.resolve(name), file.text)
                    name
                }
                val run = Programs.run(arguments + names, dir) ?: error("Unable to run $program")
                parseK2Diagnostics(run.exit, run.err, files)
            } finally {
                Disk.deleteTree(dir)
            }
        }
    }
}

private val header = Regex("""(?:.*[/\\])?Buffer(\d+)\.kt:(\d+):(\d+): (error|warning): (?:\[([A-Z_0-9]+)] )?(.*)""")

internal fun parseK2Diagnostics(exit: Int, stderr: String, files: List<K2Source>): List<K2Diagnostic> {
    val lines = stderr.lines()
    val starts = mutableMapOf<Int, List<Int>>()
    val result = mutableListOf<K2Diagnostic>()
    for ((i, line) in lines.withIndex()) {
        val fields = header.matchEntire(line)?.groupValues ?: continue
        val file = fields[1].toInt()
        val text = files[file].text
        val offsets = starts.getOrPut(file) {
            buildList {
                add(0)
                text.forEachIndexed { index, c -> if (c == '\n') add(index + 1) }
            }
        }
        val start = offsets[fields[2].toInt() - 1] + fields[3].toInt() - 1
        val underline = lines.getOrNull(i + 2)?.trimStart().orEmpty()
        val width = underline.takeWhile { it == '^' }.length.coerceAtLeast(1)
        result.add(K2Diagnostic(file, fields[5], fields[4] == "error", start, minOf(text.length, start + width), fields[6]))
    }
    check(exit == 0 || (exit == 1 && result.any { it.error })) { "K2 exited with $exit: ${stderr.take(512)}" }
    return result
}
