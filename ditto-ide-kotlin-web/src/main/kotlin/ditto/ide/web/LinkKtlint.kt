package ditto.ide.web

import ditto.ide.code.kotlin.KtlintLinks
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Run as the image is built: ktlint's jars, given after the jar to make, as one, their classes linked ([KtlintLinks]). */
object LinkKtlint {
    @JvmStatic
    fun main(args: Array<String>) = ZipOutputStream(File(args.first()).outputStream()).use { made ->
        val services = sortedMapOf<String, String>()
        for (jar in args.drop(1)) ZipFile(jar).use { read ->
            for (entry in read.entries()) {
                val bytes = if (entry.isDirectory) continue else read.getInputStream(entry).readBytes()
                val name = entry.name
                when {
                    name.startsWith("META-INF/services/") -> services.merge(name, bytes.decodeToString().trimEnd() + "\n", String::plus)
                    name.endsWith(".class") && !name.startsWith("META-INF/") -> made.put(name, KtlintLinks.linked(bytes))
                    !name.startsWith("META-INF/") -> made.put(name, bytes)
                }
            }
        }
        for ((name, providers) in services) made.put(name, providers.encodeToByteArray())
    }

    private fun ZipOutputStream.put(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name).apply { time = 0 })
        write(bytes)
        closeEntry()
    }
}
