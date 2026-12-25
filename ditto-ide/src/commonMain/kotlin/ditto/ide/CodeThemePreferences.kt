package ditto.ide

import toolkit.files.shown
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.isycat.compose.ditto.Setting
import com.isycat.compose.ditto.SettingsPage
import com.isycat.compose.ditto.SettingsPageBody
import com.isycat.compose.ditto.SettingsSection
import com.isycat.compose.ditto.settingWidth
import kotlinx.coroutines.launch
import toolkit.appshell.PreferencesPage
import toolkit.appshell.switchSetting
import toolkit.text.loc
import toolkit.ui.Button
import toolkit.ui.Dropdown
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.Theme
import ditto.ide.code.BundledFonts
import toolkit.ui.AutoSave
import toolkit.ui.spell.SpellChecking
import ditto.ide.code.CodeThemes
import ditto.ide.code.MiddleButton

/**
 * The Code page of Preferences: the colour theme every code editor and the shader editor use, chosen from the IDE's
 * bundled themes, the person's JetBrains scheme and VS Code settings, or one imported from a file; the font code is
 * drawn in, the theme's own or one the IDE carries; saving and spelling. Each language's own settings are on its page
 * under this one ([languagePage]).
 */
fun codePage(): PreferencesPage = PreferencesPage.of("Code", Icons.Code, CODE_ABOUT, pages = languagePages()) { codeSections() }

/** [codePage]'s settings by themselves, for a program that lists its Code page itself; [codePage] is found by its Preferences' search too. */
@Composable
fun CodeThemePage(modifier: Modifier) {
    val sections = codeSections()
    DittoParts {
        SettingsPageBody(
            SettingsPage(
                "code", "Code".loc, Icons.Code, sections, about = CODE_ABOUT.loc,
                onReset = { for (section in sections) for (setting in section.settings) if (setting.default != null) setting.onDefault() },
            ),
            modifier,
        )
    }
}

private const val CODE_ABOUT = "How code is coloured, saved and spell checked, in every project."

// In a program that embeds the code editors, first whose settings and keys they use, its own or dittoCODE's.
@Composable
private fun codeSections(): List<SettingsSection> =
    listOfNotNull(if (IdeSettings.inDitto) null else settingsSource(), themeSection(), savingSection(), spellingSection(), mouseSection())

/** A setting chosen from a list, as wide as every page has it; [default] is what it starts as, while it is another. */
private fun <T> listed(name: String, about: String, default: String?, onDefault: () -> Unit, chosen: T, choices: List<T>, named: (T) -> String, choose: (T) -> Unit) =
    Setting(name, about, default = default, onDefault = onDefault) { Dropdown(chosen, choices, named, choose, Modifier.width(settingWidth)) }

@Composable
private fun themeSection(): SettingsSection {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    CodeThemes.ensureLoaded()
    LaunchedEffect(Unit) { CodeThemes.refresh() }
    val found = CodeThemes.found
    val default = found.firstOrNull { it.id == CodeThemes.DEFAULT_ID }
    // The current theme as a choice, listed even where the last look did not find it.
    val current = found.firstOrNull { it.id == CodeThemes.currentId } ?: CodeThemes.Choice(CodeThemes.currentId, CodeThemes.current.name, "in use") { CodeThemes.current }
    val options = if (current in found) found else listOf(current) + found
    fun name(choice: CodeThemes.Choice) = if (choice.detail.isEmpty()) choice.label else "${choice.label}  ·  ${choice.detail}"
    fun choose(choice: CodeThemes.Choice) {
        status = null
        CodeThemes.choose(choice) { status = "Could not use ${choice.label}: ${it.message}" }
    }
    val themeFont = CodeThemes.current.font?.families?.firstOrNull() ?: "the editor's".loc
    val openThemeFile = rememberThemeFileOpener()
    fun importTheme() {
        scope.launch {
            val file = openThemeFile("Import a code theme".loc, listOf("*.icls", "*.json", "*.jsonc"), "JetBrains schemes, VS Code themes or settings".loc) ?: return@launch
            status = null
            CodeThemes.import(file) { result ->
                status = result.fold({ "Imported {theme} from {file}.".loc("theme" to it.name, "file" to file.name) }, { "Could not import {file}: {why}".loc("file" to file.name, "why" to it.message) })
            }
        }
    }
    return SettingsSection("Colour theme".loc, listOf(
        listed(
            "Theme".loc, "The bundled themes, your JetBrains IDE's scheme, your VS Code settings, or one imported".loc,
            (default?.label ?: "GitHub Dark Default").takeIf { CodeThemes.currentId != CodeThemes.DEFAULT_ID }, { default?.let(::choose) },
            current, options, ::name, ::choose,
        ),
        listed(
            "Font".loc, "The theme's own font, or one carried with the program (Source Code Pro, Monaspace), at the theme's size".loc,
            "the theme's".loc.takeIf { CodeThemes.fontFamily != null }, { CodeThemes.chooseFont(null) },
            CodeThemes.fontFamily, listOf<String?>(null) + BundledFonts.families, { it ?: "The theme's own ({font})".loc("font" to themeFont) }, CodeThemes::chooseFont,
        ),
        switchSetting(
            "Theme background".loc, "Draws code on the theme's own background colours; off, on the window's, so the code sits in the editor as its panels do".loc,
            CodeThemes.themeBackground, false, CodeThemes::chooseThemeBackground,
        ),
        Setting("Import".loc, "A JetBrains scheme (.icls), a VS Code theme (.json), or VS Code settings (.json, .jsonc)".loc) {
            Button("Import a theme…".loc, icon = Icons.File, onClick = ::importTheme)
        },
    )) {
        if (CodeThemes.busy) Label("Looking for your IDEs' themes…".loc, style = Theme.type.small, color = Theme.colors.textMuted)
        status?.let { Label(it, style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 3) }
    }
}

private fun savingSection(): SettingsSection {
    fun seconds(count: Int) = "{count} second".loc(count, "{count} seconds")
    return SettingsSection("Saving".loc, listOf(
        switchSetting(
            "Save files automatically".loc,
            "As IntelliJ IDEA does: unsaved text is written when the window loses the keyboard, when another file or tab comes forward, before a game runs, and once the files have been left alone for the time below. Never formatted (Format on save is for Ctrl+S), and Undo still undoes what was saved".loc,
            AutoSave.enabled, true, AutoSave::choose,
        ),
        listed(
            "Save after".loc, "How long files are left alone before they are saved".loc,
            seconds(AutoSave.DEFAULT_IDLE_SECONDS).takeIf { AutoSave.idleSeconds != AutoSave.DEFAULT_IDLE_SECONDS }, { AutoSave.chooseIdle(AutoSave.DEFAULT_IDLE_SECONDS) },
            AutoSave.idleSeconds, AutoSave.IDLE_CHOICES, ::seconds, AutoSave::chooseIdle,
        ),
    ))
}

private fun spellingSection() = SettingsSection("Spelling".loc, listOf(
    switchSetting(
        "Check spelling".loc,
        "Misspelled words are underlined in Markdown and in code comments and strings, and a right click on one offers suggestions, Add to dictionary (your system's own user dictionary) and Ignore. ".loc +
            (SpellChecking.session?.let { "Checking with {checker}.".loc("checker" to it.checkerName) } ?: "No spell checker was found on this system, so nothing is underlined.".loc),
        SpellChecking.enabled, true, SpellChecking::choose,
    ),
))

private fun mouseSection(): SettingsSection {
    fun middle(autoscroll: Boolean) = if (autoscroll) "Autoscroll".loc else "Column selection".loc
    return SettingsSection("Mouse".loc, listOf(
        listed(
            "Middle button".loc,
            "In the code editor, a middle drag selects a rectangle of columns, as IntelliJ IDEA's does; or it autoscrolls, as in every other view: hold and move, or click to toggle, then move away from where it was pressed, faster further away. With Alt or Shift it keeps its column actions either way".loc,
            middle(false).takeIf { MiddleButton.autoscroll }, { MiddleButton.choose(false) },
            MiddleButton.autoscroll, listOf(false, true), ::middle, MiddleButton::choose,
        ),
    ))
}

/** Where the code editors' settings and keys are kept: the program's own, or dittoCODE's, shared with it both ways. */
private fun settingsSource(): SettingsSection {
    val ownHome = displayPath(programHome() ?: Disk.home)
    val choices = listOf(false, true)
    fun name(ditto: Boolean) = if (ditto) "dittoCODE's, in ~/.dittocode".loc else "This program's, in {home}".loc("home" to ownHome)
    return SettingsSection("Settings and keys".loc, listOf(
        listed(
            "Code editor settings".loc, "The settings on this page, the languages files are read in and refactoring choices: this program's own, or dittoCODE's, which a change in either then changes in both".loc,
            name(false).takeIf { IdeSettings.dittoSettings }, { IdeSettings.chooseDittoSettings(false) },
            IdeSettings.dittoSettings, choices, ::name, IdeSettings::chooseDittoSettings,
        ),
        listed(
            "Code editor keys".loc, "The code editors' keyboard shortcuts: this program's own, or dittoCODE's, which a change in either then changes in both".loc,
            name(false).takeIf { IdeSettings.dittoKeys }, { IdeSettings.chooseDittoKeys(false) },
            IdeSettings.dittoKeys, choices, ::name, IdeSettings::chooseDittoKeys,
        ),
    ))
}
