package ditto.ide.keys

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes

/**
 * The presets dittoCODE ships are IntelliJ IDEA's and VS Code's own keys: made again from their keymap files, each
 * must be as shipped (`-Pditto.ide.keys.write=<ditto-ide/src/jvmMain/resources/ditto/ide/keys>` writes them anew).
 */
class KeyPresetsTest {
    private val made = KeyPresetSources.all()

    @Test
    fun eachPresetIsWhatItsSourcesMake() {
        val write = System.getProperty("ditto.ide.keys.write")?.let(Path::of)
        val differ = made.filter { preset ->
            write?.let { Files.createDirectories(it); Files.writeString(it.resolve("${preset.file}.keys"), preset.text) }
            shipped(preset.file) != preset.text
        }
        assertEquals(emptyList(), differ.map { it.file }, "presets differ from their sources; write them with -Pditto.ide.keys.write")
    }

    @Test
    fun noTwoKeysInAPresetClash() {
        for (preset in made) {
            val mac = preset.file.endsWith("macos")
            val chords = KeyPresets.parse(preset.text)
            val all = KeyPresetSources.ours.flatMap { key -> (chords[key.id] ?: key.defaults(mac)).map { Triple(key.id, key.group, it) } }
            val clashes = all.flatMapIndexed { i, (id, group, chord) ->
                all.drop(i + 1).filter { (other, otherGroup, otherChord) -> other != id && KeyPresetSources.clash(group, chord, otherGroup, otherChord) }
                    .map { (other, _, otherChord) -> "$id $chord / $other $otherChord" }
            }
            assertEquals(emptyList(), clashes, preset.file)
        }
    }

    @Test
    fun everyCounterpartsKeysAreShippedNoneDropped() {
        // Keys dittoCODE cannot bind (the Windows key, a mouse) would leave a preset short of its program's.
        for (preset in made) assertEquals(emptyList(), preset.dropped, preset.file)
    }

    @Test
    fun intellijsKeysAsIntellijHasThem() {
        val windows = KeyPresets.load(KeyPresets.INTELLIJ, "intellij-windows").chords
        assertEquals(listOf(KeyChord.doubleTap(KeyCodes.SHIFT), KeyChord(KeyCodes.A, control = true, shift = true)), windows["quick-search"], "Search Everywhere, then Find Action")
        assertEquals(listOf(KeyChord(KeyCodes.F7, alt = true)), windows["code/find-usages"])
        assertEquals(listOf(KeyChord(KeyCodes.B, control = true)), windows["code/go-to-definition"])
        assertEquals(listOf(KeyChord(KeyCodes.Y, control = true)), windows["code/delete-lines"])
        assertEquals(listOf(KeyChord.doubleTap(KeyCodes.CONTROL, KeyCodes.UP)), windows["code/add-caret-above"])
        val mac = KeyPresets.load(KeyPresets.INTELLIJ, "intellij-macos").chords
        assertEquals(listOf(KeyChord(KeyCodes.SPACE, macControl = true)), mac["code/complete"], "^Space on macOS")
        assertEquals(listOf(KeyChord(KeyCodes.B, control = true)), mac["code/go-to-definition"], "Cmd+B")
        assertEquals(listOf(KeyChord.doubleTap(KeyCodes.ALT, KeyCodes.UP)), mac["code/add-caret-above"])
    }

    @Test
    fun vsCodesKeysAsVsCodeHasThem() {
        val windows = KeyPresets.load(KeyPresets.VS_CODE, "vscode-windows").chords
        assertEquals(listOf(KeyChord(KeyCodes.Y, control = true), KeyChord(KeyCodes.Z, control = true, shift = true)), windows["redo"], "Ctrl+Y first, as its menu shows")
        val k = KeyChord(KeyCodes.K, control = true)
        assertEquals(listOf(k.copy(then = KeyChord(KeyCodes.DIGIT_0, control = true))), windows["code/collapse-all"])
        assertEquals(listOf(k.copy(then = KeyChord(KeyCodes.S, control = true))), windows["shortcuts"])
        assertEquals(listOf(KeyChord(KeyCodes.PERIOD, control = true)), windows["code/show-intentions"])
        val mac = KeyPresets.load(KeyPresets.VS_CODE, "vscode-macos").chords
        assertEquals(listOf(KeyChord(KeyCodes.SLASH, control = true)), mac["code/comment"], "Cmd+/")
    }

    @Test
    fun linuxTakesIntellijsKeymapForItsDesktop() {
        assertEquals("gnome", KeyPresets.intellijDesktop { if (it == "XDG_CURRENT_DESKTOP") "ubuntu:GNOME" else null })
        assertEquals("xwin", KeyPresets.intellijDesktop { if (it == "XDG_CURRENT_DESKTOP") "Budgie:GNOME" else null })
        assertEquals("kde", KeyPresets.intellijDesktop { if (it == "XDG_CURRENT_DESKTOP") "KDE" else null })
        assertEquals("xwin", KeyPresets.intellijDesktop { null })
        assertTrue(KeyPresets.of("Linux") { null }.all { it.chords.isNotEmpty() })
    }

    private fun shipped(file: String): String? = KeyPresets::class.java.getResourceAsStream("$file.keys")?.use { it.readBytes().decodeToString() }
    @Test
    fun aPersonsOwnIntelliJKeymapGoesOverIntelliJs() {
        val own = IntelliJKeys.read(
            """<keymap version="1" name="Default copy" parent="${'$'}default">
              <action id="FindUsages"><keyboard-shortcut first-keystroke="alt f7" /><keyboard-shortcut first-keystroke="f4" /></action>
              <action id="CodeCompletion" />
              <action id="EditorDuplicate" />
              <action id="Inline"><keyboard-shortcut first-keystroke="ctrl d" /></action>
              <action id="EditorDeleteLine"><keyboard-shortcut first-keystroke="ctrl d" second-keystroke="ctrl d" /></action>
            </keymap>""",
        )
        val (windows, _) = IntelliJKeys.bound(listOf(own) + IntelliJKeys.chain("windows"), mac = false, inheritedFrom = Int.MAX_VALUE)
        assertEquals(listOf(KeyChord(KeyCodes.F7, alt = true), KeyChord(KeyCodes.F4)), windows["code/find-usages"])
        assertEquals(emptyList(), windows["code/complete"], "an action the keymap lists with no keys has none")
        val ctrlD = KeyChord(KeyCodes.D, control = true)
        assertEquals(listOf(ctrlD.copy(then = ctrlD)), windows["code/delete-lines"])
        val preset = IntelliJKeys.preset(windows, IntelliJKeys.ditto, mac = false)
        assertEquals(emptyList(), preset["code/duplicate-lines"])
        assertEquals(listOf(ctrlD), preset["code/inline"], "as the keymap says, though a two-key chord starts with it: ${preset["code/inline"]}")
        // On macOS, over IntelliJ's own Windows keys, Ctrl becomes Cmd as IntelliJ's macOS keymap takes them.
        val (mac, _) = IntelliJKeys.bound(listOf(own) + IntelliJKeys.chain("windows"), mac = true, inheritedFrom = 0)
        assertEquals(listOf(ctrlD.copy(then = ctrlD)), mac["code/delete-lines"])
    }
}
