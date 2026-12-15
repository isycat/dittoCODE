package ditto.ide.module

import toolkit.files.filePath
import com.isycat.editormodule.host.HostExtensions
import ditto.ide.CodeEditorSettings
import ditto.ide.IdeKeys
import ditto.ide.IdeSettings
import ditto.ide.code.CodeFormat
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.modules.KotlinModule
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import toolkit.appshell.keys.KeyCommand
import toolkit.appshell.keys.Keymap
import toolkit.files.Preferences
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * In a program that embeds the code editors, their settings and keys are the program's own unless dittoCODE's are
 * chosen (Preferences ▸ Code), each apart; dittoCODE's are then read and changed in its own files.
 */
class CodeSettingsSourceTest {
    @Test
    fun theCodeEditorsSettingsAndKeysAreTheProgramsOrDittoCodes() {
        val dir = Files.createTempDirectory("ditto-settings-source")
        val ownHome = dir.resolve("program")
        val own = Preferences(ownHome.resolve("editor"))
        val ditto = Preferences(dir.resolve("dittocode").resolve("editor"))
        val before = IdeSettings.current
        IdeSettings.current = CodeEditorSettings(inDitto = false, own, ownHome.filePath, dir.resolve("dittocode").filePath)
        try {
            assertFalse(IdeSettings.dittoSettings || IdeSettings.dittoKeys, "the program's own by default")

            // Settings: Kotlin formatted on save, chosen in dittoCODE (as kept for every language before each had its own), not in the program.
            val onSave = checkNotNull(KotlinModule.formatOnSave)
            ditto.write("ide-format-on-save", "true")
            IdeSettings.current.reload()
            assertFalse(CodeFormat.onSave(KotlinLanguage))
            IdeSettings.chooseDittoSettings(true)
            assertTrue(CodeFormat.onSave(KotlinLanguage), "dittoCODE's")
            onSave.choose(false)
            assertEquals("false", ditto.read("ide-kotlin-format-on-save"), "a change made here is made in dittoCODE's")
            IdeSettings.chooseDittoSettings(false)
            onSave.choose(true)
            assertEquals("false", ditto.read("ide-kotlin-format-on-save"), "the program's own again: dittoCODE's left as it was")
            assertEquals("true", own.read("ide-kotlin-format-on-save"))
            assertEquals(dir.resolve("dittocode").filePath, IdeSettings.current.also { it.chooseDittoSettings(true) }.home, "imported themes kept with dittoCODE's")
            IdeSettings.chooseDittoSettings(false)
            onSave.choose(false)

            // Keys: a code editor key rebound in dittoCODE.
            val action = IdeKeys.all.first()
            ditto.write("keymap", "scheme = Mine\n[Mine]\n${action.key} = F9\n")
            var ownKeys: String? = null
            val keymap = Keymap(emptyList<KeyCommand>(), { ownKeys }, { ownKeys = it })
            HostExtensions.of(listOf(IdeModule())).keepKeys(keymap)
            val programs = keymap.chords(action)
            IdeSettings.chooseDittoKeys(true)
            assertEquals(listOf(KeyChord(KeyCodes.F9)), keymap.chords(action), "dittoCODE's")
            keymap.assign(action, KeyChord(KeyCodes.F10), IdeKeys.all.filter { it.context == action.context })
            assertTrue("${action.key} = F10" in ditto.read("keymap")!!, "rebound in dittoCODE's keymap: ${ditto.read("keymap")}")
            assertEquals(null, ownKeys, "not in the program's")
            IdeSettings.chooseDittoKeys(false)
            assertEquals(programs, keymap.chords(action), "the program's own again")
        } finally {
            IdeSettings.current = before
            before.reload()
            dir.toFile().deleteRecursively()
        }
    }
}
