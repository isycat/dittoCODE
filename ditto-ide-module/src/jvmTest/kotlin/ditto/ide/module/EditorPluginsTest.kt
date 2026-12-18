package ditto.ide.module

import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.host.HostExtensions
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import toolkit.files.filePath

class EditorPluginsTest {
    @Test
    fun anEditorOutsideTheClassPathClaimsItsFilesBeforeText() {
        val root = Files.createTempDirectory("editor-plugins")
        try {
            val bundled = Files.createDirectory(root.resolve("plugins"))
            val plugin = Files.createDirectory(bundled.resolve("pictures"))
            Files.copy(Path.of(System.getProperty("ditto.test.editor")), plugin.resolve("images.jar"))
            JarOutputStream(Files.newOutputStream(plugin.resolve("services.jar"))).use { jar ->
                jar.putNextEntry(JarEntry("META-INF/services/${EditorExtension::class.java.name}"))
                jar.write("ditto.ide.images.ImagesModule\n".encodeToByteArray())
            }
            Files.writeString(plugin.resolve("package.json"), """{"dittocode":{"editorJars":["services.jar","images.jar"]}}""")
            val other = Files.createDirectory(bundled.resolve("broken"))
            Files.writeString(other.resolve("package.json"), """{"dittocode":{"editorJars":["../pictures/images.jar"]}}""")
            assertEquals(emptyList(), bundledEditors("ditto-ide"))
            val plugins = bundledEditors(root.resolve("ditto-ide").toString())
            assertEquals(listOf("broken", "pictures"), plugins.map { it.name })
            val modules = editorExtensions(listOf(IdeModule()), plugins + plugins)
            assertEquals(listOf("ditto.ide", "ditto.ide.images"), modules.map { it.id })
            val loader = modules.last().javaClass.classLoader
            assertNotSame(IdeModule::class.java.classLoader, loader)
            (loader as URLClassLoader).use {
                val extensions = HostExtensions.of(modules)
                assertEquals(listOf("ditto.ide.images", "ditto.ide.code"), extensions.typesFor(root.resolve("test.PNG").filePath).map { it.id })
                assertEquals(listOf("ditto.ide.code"), extensions.typesFor(root.resolve("test.txt").filePath).map { it.id })
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
