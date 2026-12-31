package ditto.ide.module

import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.EditorModuleApi
import com.isycat.editormodule.extension.FileDocumentType
import com.isycat.editormodule.host.HostExtensions
import ditto.ide.plugins.Plugins
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.text.SourceText
import toolkit.ui.Icons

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
            val plugins = Plugins.read(listOf(bundled.filePath))
            assertEquals(listOf("broken", "pictures"), plugins.map { it.name })
            val modules = editorExtensions(listOf(IdeModule()), plugins + plugins)
            assertEquals(listOf("ditto.ide", "ditto.ide.images"), modules.map { it.id })
            val loader = HostExtensions.of(modules).typesFor(root.resolve("test.png").filePath).first().javaClass.classLoader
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

    /** An update brings no plugin with it: one built for another version of the host is left out by name, and the others still open their files. */
    @Test
    fun pluginsOfAnotherVersionAreNamedAndTheOthersRun() {
        val root = Files.createTempDirectory("editor-plugins")
        try {
            for ((name, module) in listOf("api" to NewerApi::class, "before" to OlderApi::class, "gone" to CallsWhatIsGone::class, "well" to RunsWell::class)) {
                val plugin = Files.createDirectory(root.resolve(name))
                JarOutputStream(Files.newOutputStream(plugin.resolve("plugin.jar"))).use { jar ->
                    jar.putNextEntry(JarEntry("META-INF/services/${EditorExtension::class.java.name}"))
                    jar.write(module.java.name.encodeToByteArray())
                }
                Files.writeString(plugin.resolve("package.json"), """{"name":"$name","dittocode":{"editorJars":["plugin.jar"]}}""")
            }
            val leftOut = mutableMapOf<String, String?>()
            val extensions = HostExtensions.of(editorExtensions(listOf(IdeModule()), Plugins.read(listOf(root.filePath))) { plugin, failure -> leftOut[plugin.name] = failure.message })
            assertEquals(mapOf<String, String?>("api" to "Incompatible editor API 99.0, newer than ${EditorModuleApi.VERSION}", "before" to "Incompatible editor API -1.0", "gone" to "the host's method is gone"), leftOut)
            assertEquals(listOf("well", "ditto.ide.code"), extensions.typesFor(root.resolve("a.well").filePath).map { it.id })
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    /** A library a plugin brings is its own, whichever version of it the program uses. The host's API, Compose and Kotlin's library are the program's even where it brings them: its editor is drawn with them. */
    @Test
    fun aPluginsOwnLibraryIsNotTheProgramsAndTheApiIsShared() {
        val root = Files.createTempDirectory("editor-plugins")
        val shared = listOf(
            EditorModuleApi::class, EditorDocument::class, FilePath::class, com.isycat.compose.ditto.DittoIcons::class,
            androidx.compose.runtime.Composer::class, androidx.compose.ui.Modifier::class, androidx.compose.foundation.layout.Arrangement::class,
            org.jetbrains.skia.Canvas::class, Function0::class, kotlin.Unit::class, kotlinx.coroutines.CoroutineScope::class,
        ).map { it.java }
        try {
            val plugin = Files.createDirectory(root.resolve("well"))
            JarOutputStream(Files.newOutputStream(plugin.resolve("plugin.jar"))).use { jar ->
                jar.putNextEntry(JarEntry("META-INF/services/${EditorExtension::class.java.name}"))
                jar.write(RunsWell::class.java.name.encodeToByteArray())
                for (type in listOf(RunsWell::class.java, Module::class.java) + shared) {
                    val path = type.name.replace('.', '/') + ".class"
                    jar.putNextEntry(JarEntry(path))
                    jar.write(type.classLoader.getResourceAsStream(path)!!.use { it.readBytes() })
                }
            }
            Files.writeString(plugin.resolve("package.json"), """{"name":"well","dittocode":{"editorJars":["plugin.jar"]}}""")
            val type = HostExtensions.of(editorExtensions(emptyList(), Plugins.read(listOf(root.filePath)))).typesFor(root.resolve("a.well").filePath).first()
            (type.javaClass.classLoader as URLClassLoader).use { loader ->
                assertNotSame<Any>(RunsWell::class.java, type.javaClass)
                for (type in shared) assertSame<Any>(type, loader.loadClass(type.name), type.name)
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    class NewerApi : Module("api") {
        override val apiVersion = "99.0"
    }

    class OlderApi : Module("before") {
        override val apiVersion = "-1.0"
    }

    class CallsWhatIsGone : Module("gone") {
        override fun install(host: EditorExtensionHost) = throw NoSuchMethodError("the host's method is gone")
    }

    class RunsWell : Module("well")

    abstract class Module(final override val id: String) : EditorExtension, FileDocumentType {
        override val name: SourceText = id
        override val apiVersion = EditorModuleApi.VERSION
        override val icon get() = Icons.File
        override val extensions = listOf(id)
        override fun install(host: EditorExtensionHost) = host.files(this)
        override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument? = null
    }
}
