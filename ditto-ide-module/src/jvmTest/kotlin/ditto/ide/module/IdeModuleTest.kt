package ditto.ide.module

import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.host.HostExtensions
import java.util.ServiceLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The IDE found on a JVM host's class path, as dittoCAD or the standalone IDE finds it; what it does there is IdeFileTest's. */
class IdeModuleTest {
    @Test
    fun theBridgeFindsTheSameLanguagesAsTheProgram() {
        val discovered = ServiceLoader.load(ditto.ide.LanguageModules::class.java).flatMap { it.modules }
        assertEquals(DittoLanguages.modules.sortedBy { it.id }, discovered.sortedBy { it.id })
        DittoLanguages.install()
        for ((extension, id) in mapOf("kt" to "kotlin", "rs" to "rust", "json" to "json", "yaml" to "yaml", "toml" to "toml")) {
            val language = ditto.ide.code.Language.forFile("sample.$extension")
            assertEquals(id, language.id)
            assertEquals(id, ditto.ide.LanguageModule.of(language)?.id)
        }
        kotlin.test.assertNull(
            ditto.ide.LanguageModule.runnerFor(ditto.ide.code.languages.KotlinLanguage, "kotl"),
            "ditto-ide-module does not pull in the optional kotl interpreter",
        )
    }

    @Test
    fun aHostFindsTheIdeOnItsClassPath() {
        val modules = ServiceLoader.load(EditorExtension::class.java).toList()
        assertTrue(modules.any { it is IdeModule }, "the module is found on the class path: $modules")
        val extensions = HostExtensions.of(modules)
        // The presets of the programs a person may be used to come with the module, for any host's first start.
        assertEquals(listOf(ditto.ide.keys.KeyPresets.INTELLIJ, ditto.ide.keys.KeyPresets.VS_CODE), extensions.keyPresets.map { it.name })
    }
}
