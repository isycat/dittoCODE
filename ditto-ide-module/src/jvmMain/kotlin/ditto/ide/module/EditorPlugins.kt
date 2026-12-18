package ditto.ide.module

import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorModuleApi
import ditto.ide.plugins.Plugin
import ditto.ide.plugins.Plugins
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceConfigurationError
import java.util.ServiceLoader
import toolkit.files.filePath
import toolkit.files.path

/** jpackage sets the absolute launcher path. Never look for executable plugins in a project's working directory. */
internal fun bundledEditors(launcher: String? = System.getProperty("jpackage.app-path")): List<Plugin> {
    val dir = launcher?.let { Path.of(it) }?.takeIf { it.isAbsolute }?.parent ?: return emptyList()
    return Plugins.read(listOf(dir.resolve(Plugins.DIRECTORY).filePath))
}

/** Editor extensions for a JVM host. Each trusted plugin has its own dependencies and shares the host's API. */
fun editorExtensions(
    installed: List<EditorExtension> = ServiceLoader.load(EditorExtension::class.java).toList(),
    plugins: List<Plugin> = bundledEditors() + Plugins.all,
): List<EditorExtension> = buildList {
    addAll(installed)
    val ids = installed.mapTo(mutableSetOf()) { it.id }
    for (plugin in plugins) {
        if (plugin.editorJars.isEmpty()) continue
        var loader: EditorLoader? = null
        try {
            val root = plugin.directory.path.toRealPath()
            val urls = plugin.editorJars.map { name ->
                val path = Path.of(name)
                require(!path.isAbsolute && name.endsWith(".jar")) { "Expected a relative jar path: $name" }
                val file = root.resolve(path).toRealPath()
                require(file.startsWith(root) && Files.isRegularFile(file)) { "Invalid plugin jar: $name" }
                file.toUri().toURL()
            }
            loader = EditorLoader(urls.toTypedArray())
            val modules = ServiceLoader.load(EditorExtension::class.java, loader).toList()
            require(modules.isNotEmpty()) { "No editor extensions declared" }
            val added = mutableSetOf<String>()
            for (module in modules) {
                require(module.id !in ids && added.add(module.id)) { "Duplicate editor module ${module.id}" }
                require(EditorModuleApi.runs(module.apiVersion)) { "Incompatible editor API ${module.apiVersion}" }
            }
            ids.addAll(added)
            addAll(modules)
            // Documents may load classes and resources for the lifetime of the program.
            loader = null
        } catch (failure: Throwable) {
            if (failure !is Exception && failure !is ServiceConfigurationError && failure !is LinkageError) throw failure
            println("dittoCODE: editor extensions from $plugin left out (${failure.message})")
        } finally {
            loader?.close()
        }
    }
}

private class EditorLoader(urls: Array<URL>) : URLClassLoader(urls, EditorExtension::class.java.classLoader) {
    // The parent has already supplied its extensions.
    override fun getResources(name: String) =
        if (name == "META-INF/services/${EditorExtension::class.java.name}") findResources(name) else super.getResources(name)
}
