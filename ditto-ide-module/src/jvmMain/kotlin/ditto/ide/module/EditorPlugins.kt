package ditto.ide.module

import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.EditorModuleApi
import ditto.ide.plugins.Plugin
import ditto.ide.plugins.Plugins
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceConfigurationError
import java.util.ServiceLoader
import toolkit.files.path

/**
 * Editor extensions for a JVM host. Each trusted plugin has its own dependencies and shares the host's API. One that this
 * program cannot run is left out and [leftOut] told why ([NewerPluginApi] where the program is the older); the others run.
 */
fun editorExtensions(
    installed: List<EditorExtension> = ServiceLoader.load(EditorExtension::class.java).toList(),
    plugins: List<Plugin> = Plugins.all,
    leftOut: (Plugin, Throwable) -> Unit = ::sayLeftOut,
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
                if (!EditorModuleApi.runs(module.apiVersion)) {
                    if (isNewer(module.apiVersion)) throw NewerPluginApi(module.apiVersion)
                    throw IllegalArgumentException("Incompatible editor API ${module.apiVersion}")
                }
            }
            ids.addAll(added)
            modules.mapTo(this) { InstalledPlugin(it) { failure -> leftOut(plugin, failure) } }
            // Documents may load classes and resources for the lifetime of the program.
            loader = null
        } catch (failure: Throwable) {
            if (!failure.isThePlugins) throw failure
            leftOut(plugin, failure)
        } finally {
            loader?.close()
        }
    }
}

/** A plugin built for a newer plugin API, [version], than the program's: the program needs an update, not the plugin. */
class NewerPluginApi(version: String) : IllegalArgumentException("Incompatible editor API $version, newer than ${EditorModuleApi.VERSION}")

private fun isNewer(version: String): Boolean {
    fun numbers(text: String) = text.split('.').map { it.toIntOrNull() ?: 0 }
    val (its, own) = numbers(version) to numbers(EditorModuleApi.VERSION)
    return compareValuesBy(its, own, { it.getOrElse(0) { 0 } }, { it.getOrElse(1) { 0 } }) > 0
}

/** Says that [plugin]'s editors are left out, and why. */
fun sayLeftOut(plugin: Plugin, failure: Throwable) = println("dittoCODE: editor extensions from $plugin left out (${failure.message ?: failure})")

/** What a plugin's own code or jar is at fault for: an error of the JVM's own, as no memory left, is not. */
private val Throwable.isThePlugins get() = this is Exception || this is ServiceConfigurationError || this is LinkageError

/** [module], a plugin's, whose failure to install is [failed]'s to hear and keeps no other module from its place. */
private class InstalledPlugin(private val module: EditorExtension, private val failed: (Throwable) -> Unit) : EditorExtension by module {
    override fun install(host: EditorExtensionHost) = try {
        module.install(host)
    } catch (failure: Throwable) {
        if (!failure.isThePlugins) throw failure
        failed(failure)
    }
}

/**
 * A plugin's classes: the API it shares with the program from the program alone ([SHARED]), and every other library from the
 * plugin's own jars where it brings one. So no library the program happens to use, at whatever version, takes the place of the plugin's.
 */
private class EditorLoader(urls: Array<URL>) : URLClassLoader(urls, EditorExtension::class.java.classLoader) {
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (SHARED.any(name::startsWith)) return super.loadClass(name, resolve)
        synchronized(getClassLoadingLock(name)) {
            val own = findLoadedClass(name) ?: try {
                findClass(name)
            } catch (_: ClassNotFoundException) {
                null
            } ?: return super.loadClass(name, resolve)
            if (resolve) resolveClass(own)
            return own
        }
    }

    override fun getResource(name: String): URL? = findResource(name) ?: super.getResource(name)

    // The parent has already supplied its extensions.
    override fun getResources(name: String) =
        if (name == "META-INF/services/${EditorExtension::class.java.name}") findResources(name) else super.getResources(name)
}

/**
 * What every plugin has from the program (docs/plugins.md): Java, the host and its toolkit, Compose with what it draws through,
 * Kotlin's library and coroutines; and the two libraries whose native code a process loads once, LWJGL and JNA.
 */
private val SHARED = listOf(
    "java.", "javax.", "sun.", "jdk.", "com.isycat.", "toolkit.", "androidx.", "org.jetbrains.compose.", "org.jetbrains.skia.",
    "org.jetbrains.skiko.", "kotlin.", "kotlinx.coroutines.", "org.lwjgl.", "com.sun.jna.",
)
