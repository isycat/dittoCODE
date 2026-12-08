package ditto.code.gradle

import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * The pinned Slang compiler, downloaded once per machine into the Gradle user home and verified by SHA-256.
 *
 * Bumping Slang means changing [VERSION] and every digest together; the old version's directory is removed on
 * first use of a new one, so the cache never holds more than one Slang.
 */
object SlangToolchain {
    const val VERSION = "2026.19"

    private class Release(val asset: String, val sha256: String)

    private val releases = mapOf(
        "windows-x86_64" to Release("slang-$VERSION-windows-x86_64.zip", "fc922f214b5d115f663932e59e80e0f6b6cc6fae140979cf307da6459b6f8f33"),
        "linux-x86_64" to Release("slang-$VERSION-linux-x86_64-glibc-2.28.zip", "7104ec8c2804a59a8efda4f2e0676a3ff37fe1dc2163c59c51d2681c78557655"),
        "macos-aarch64" to Release("slang-$VERSION-macos-aarch64.zip", "f77d89b91ec63698a7a8e5aa4316ce08b70d3211a236640ee4551f55be85d9ed"),
        "macos-x86_64" to Release("slang-$VERSION-macos-x86_64.zip", "c5e18233c0b90cc651c792ec4c4e4a467a9a101ffb6301643aab89c016b48e42"),
    )


    /**
     * Returns the `slangc` executable, installing it under [gradleUserHome] if needed. Safe across concurrent tasks and
     * builds: tasks in this class loader install one at a time, and every install unpacks into a directory of its own that
     * is moved into place whole, so a second install (another build, or this plugin loaded twice) finds it there and
     * stops. No file lock: a JVM may hold only one lock on a file, so two tasks locking it at once fail.
     */
    @Synchronized
    fun slangc(gradleUserHome: File): File {
        val platform = platform()
        val release = releases[platform] ?: error("no pinned Slang release for $platform")
        val root = File(gradleUserHome, "caches/dittocode/slang")
        val home = File(root, "$VERSION/$platform")
        val exe = File(home, if (platform.startsWith("windows")) "bin/slangc.exe" else "bin/slangc")
        if (exe.isFile) return exe
        root.listFiles { f -> f.isDirectory && f.name != VERSION }?.forEach { it.deleteRecursively() }
        install(release, home, exe.relativeTo(home).path, executable = !platform.startsWith("windows"))
        check(exe.isFile) { "Slang $VERSION installed without ${exe.name}" }
        return exe
    }

    private fun install(release: Release, home: File, exe: String, executable: Boolean) {
        val url = "https://github.com/shader-slang/slang/releases/download/v$VERSION/${release.asset}"
        home.parentFile.mkdirs()
        val zip = File.createTempFile("slang-", ".zip")
        val staging = Files.createTempDirectory(home.parentFile.toPath(), "${home.name}.partial-").toFile()
        try {
            URI(url).toURL().openStream().use { input -> Files.copy(input, zip.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            val digest = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == release.sha256) { "Slang download $url has SHA-256 $digest, expected ${release.sha256}" }
            ZipFile(zip).use { archive ->
                for (entry in archive.entries()) {
                    val target = File(staging, entry.name).canonicalFile
                    check(target.toPath().startsWith(staging.canonicalFile.toPath())) { "Slang archive entry escapes: ${entry.name}" }
                    if (entry.isDirectory) target.mkdirs() else {
                        target.parentFile.mkdirs()
                        archive.getInputStream(entry).use { Files.copy(it, target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
                    }
                }
            }
            if (executable) File(staging, exe).setExecutable(true)
            try {
                Files.move(staging.toPath(), home.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: IOException) {
                // Another install moved its copy in first: that one is used.
                if (!File(home, exe).isFile) throw e
            }
        } finally {
            zip.delete()
            staging.deleteRecursively()
        }
    }

    private fun platform(): String {
        val os = System.getProperty("os.name").lowercase()
        val arch = when (val a = System.getProperty("os.arch").lowercase()) {
            "amd64", "x86_64" -> "x86_64"
            "aarch64", "arm64" -> "aarch64"
            else -> a
        }
        val family = when {
            os.startsWith("windows") -> "windows"
            os.startsWith("mac") -> "macos"
            else -> "linux"
        }
        return "$family-$arch"
    }
}

/**
 * The pinned Slang compiler, as the system property a test JVM reads it by (ditto.ide.code.languages.SlangFormat): its
 * tests check shaders with slangc and its tools. Holding files alone, so the configuration cache keeps the task.
 */
class SlangCompilerProperties(private val gradleUserHome: java.io.File) : org.gradle.process.CommandLineArgumentProvider {
    override fun asArguments(): List<String> = listOf(
        "-Dditto.ide.slangc=${SlangToolchain.slangc(gradleUserHome).absolutePath}",
        "-Dditto.ide.slang.version=${SlangToolchain.VERSION}",
    )
}
