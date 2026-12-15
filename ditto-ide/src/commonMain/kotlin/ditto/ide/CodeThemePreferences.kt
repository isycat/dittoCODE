package ditto.ide

import toolkit.files.shown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import toolkit.text.loc
import toolkit.ui.Button
import toolkit.ui.Checkbox
import toolkit.ui.Dropdown
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.PreferenceRow
import toolkit.ui.PreferencesPageHeader
import toolkit.ui.ScrollColumn
import toolkit.ui.Theme
import ditto.ide.code.BundledFonts
import toolkit.ui.AutoSave
import toolkit.ui.spell.SpellChecking
import ditto.ide.code.CodeThemes
import ditto.ide.code.CodeFormat
import ditto.ide.code.MiddleButton

/**
 * The Code page of Preferences: the colour theme every code editor and the shader editor use, chosen from the IDE's
 * bundled themes, the person's JetBrains scheme and VS Code settings, or one imported from a file; the font code is
 * drawn in, the theme's own or one the IDE carries; and whether Kotlin is formatted on save.
 */
@Composable
fun CodeThemePage(modifier: Modifier) {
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
    Column(modifier.fillMaxWidth()) {
        PreferencesPageHeader(
            "Back to the default theme, {theme}, on the window's background, files not formatted on save, and the middle button selecting columns".loc("theme" to (default?.label ?: "GitHub Dark Default")),
            enabled = CodeThemes.currentId != CodeThemes.DEFAULT_ID || CodeFormat.onSave || CodeThemes.themeBackground || !AutoSave.enabled || !SpellChecking.enabled || AutoSave.idleSeconds != AutoSave.DEFAULT_IDLE_SECONDS || MiddleButton.autoscroll,
            onReset = {
                default?.let(::choose)
                CodeFormat.chooseOnSave(false)
                CodeThemes.chooseThemeBackground(false)
                AutoSave.choose(true)
                SpellChecking.choose(true)
                AutoSave.chooseIdle(AutoSave.DEFAULT_IDLE_SECONDS)
                MiddleButton.choose(false)
            },
        ) {
            Label("How code is coloured in the code and shader editors, and formatted, in every project.".loc, Modifier.weight(1f), style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 2)
        }
        ScrollColumn(Modifier.weight(1f).fillMaxWidth(), Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            // In a program that embeds the code editors: whose settings and keys they use, its own or dittoCODE's.
            if (!IdeSettings.inDitto) {
                SettingsSource()
                Spacer(Modifier.height(14.dp))
            }
            Label("Colour theme".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                "Theme".loc, "The bundled themes, your JetBrains IDE's scheme, your VS Code settings, or one imported".loc,
                CodeThemes.currentId != CodeThemes.DEFAULT_ID, default?.label ?: "GitHub Dark Default", { default?.let(::choose) },
            ) {
                Dropdown(current, options, ::name, ::choose, Modifier.weight(1f))
            }
            val themeFont = CodeThemes.current.font?.families?.firstOrNull() ?: "the editor's".loc
            val fonts = listOf<String?>(null) + BundledFonts.families
            PreferenceRow("Font".loc, "The theme's own font, or one carried with the program (Source Code Pro, Monaspace), at the theme's size".loc, CodeThemes.fontFamily != null, "the theme's".loc, { CodeThemes.chooseFont(null) }) {
                Dropdown(CodeThemes.fontFamily, fonts, { it ?: "The theme's own ({font})".loc("font" to themeFont) }, CodeThemes::chooseFont, Modifier.weight(1f))
            }
            PreferenceRow(
                "Theme background".loc, "Draws code on the theme's own background colours; off, on the window's, so the code sits in the editor as its panels do".loc,
                CodeThemes.themeBackground, "off".loc, { CodeThemes.chooseThemeBackground(false) },
            ) {
                Checkbox(CodeThemes.themeBackground, CodeThemes::chooseThemeBackground)
                Spacer(Modifier.weight(1f))
            }
            val files = toolkit.ui.LocalFileDialogs.current
            PreferenceRow("Import".loc, "A JetBrains scheme (.icls), a VS Code theme (.json), or VS Code settings (.json, .jsonc)".loc, false, "", {}) {
                Button("Import a theme…".loc, icon = Icons.File) {
                    scope.launch {
                        val file = files.openFile("Import a code theme".loc, null, listOf("*.icls", "*.json", "*.jsonc"), "JetBrains schemes, VS Code themes or settings".loc) ?: return@launch
                        status = null
                        CodeThemes.import(file) { result ->
                            status = result.fold({ "Imported {theme} from {file}.".loc("theme" to it.name, "file" to file.name) }, { "Could not import {file}: {why}".loc("file" to file.name, "why" to it.message) })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
            }
            if (CodeThemes.busy) Label("Looking for your IDEs' themes…".loc, style = Theme.type.small, color = Theme.colors.textMuted)
            status?.let { Label(it, style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 3) }
            Spacer(Modifier.height(14.dp))
            Label("Saving".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                "Save files automatically".loc,
                "As IntelliJ IDEA does: unsaved text is written when the window loses the keyboard, when another file or tab comes forward, before a game runs, and once the files have been left alone for the time below. Never formatted (Format on save is for Ctrl+S), and Undo still undoes what was saved".loc,
                !AutoSave.enabled, "on".loc, { AutoSave.choose(true) },
            ) {
                Checkbox(AutoSave.enabled, AutoSave::choose)
                Spacer(Modifier.weight(1f))
            }
            PreferenceRow(
                "Save after".loc, "How long files are left alone before they are saved".loc,
                AutoSave.idleSeconds != AutoSave.DEFAULT_IDLE_SECONDS, "{count} second".loc(AutoSave.DEFAULT_IDLE_SECONDS, "{count} seconds"), { AutoSave.chooseIdle(AutoSave.DEFAULT_IDLE_SECONDS) },
            ) {
                Dropdown(AutoSave.idleSeconds, AutoSave.IDLE_CHOICES, { "{count} second".loc(it, "{count} seconds") }, AutoSave::chooseIdle, Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Label("Spelling".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                "Check spelling".loc,
                "Misspelled words are underlined in Markdown and in code comments and strings, and a right click on one offers suggestions, Add to dictionary (your system's own user dictionary) and Ignore. ".loc +
                    (SpellChecking.session?.let { "Checking with {checker}.".loc("checker" to it.checkerName) } ?: "No spell checker was found on this system, so nothing is underlined.".loc),
                !SpellChecking.enabled, "on".loc, { SpellChecking.choose(true) },
            ) {
                Checkbox(SpellChecking.enabled, SpellChecking::choose)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Label("Formatting".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                "Format on save".loc,
                "Each save lays the file out with its language's formatter, as Reformat Code (Ctrl+Alt+L) does, in every language that has one. Kotlin uses ktlint, the Kotlin standard formatter: its own style unless an .editorconfig above the file says otherwise. JSON formats as VS Code formats it, with the file's own indent; Rust with rustfmt, as rust-analyzer runs it (it comes with Rust: rustup component add rustfmt); Slang with clang-format, as the Slang extension for VS Code runs it (its .clang-format, else the extension's style); Markdown's tables as Markdown All in One lays them out. The first save of a file laid out otherwise rewrites its layout".loc,
                CodeFormat.onSave, "off".loc, { CodeFormat.chooseOnSave(false) },
            ) {
                Checkbox(CodeFormat.onSave, CodeFormat::chooseOnSave)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Label("Mouse".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            fun middle(autoscroll: Boolean) = if (autoscroll) "Autoscroll".loc else "Column selection".loc
            PreferenceRow(
                "Middle button".loc,
                "In the code editor, a middle drag selects a rectangle of columns, as IntelliJ IDEA's does; or it autoscrolls, as in every other view: hold and move, or click to toggle, then move away from the mark, faster further away. With Alt or Shift it keeps its column actions either way".loc,
                MiddleButton.autoscroll, middle(false), { MiddleButton.choose(false) },
            ) {
                Dropdown(MiddleButton.autoscroll, listOf(false, true), ::middle, MiddleButton::choose, Modifier.weight(1f))
            }
        }
    }
}

/** Where the code editors' settings and keys are kept: the program's own, or dittoCODE's, shared with it both ways. */
@Composable
private fun SettingsSource() {
    val ownHome = (programHome() ?: Disk.home).shown.let { home ->
        Disk.home.shown.takeIf { home.startsWith(it) }?.let { "~" + home.removePrefix(it) } ?: home
    }
    val choices = listOf(false, true)
    fun name(ditto: Boolean) = if (ditto) "dittoCODE's, in ~/.dittocode".loc else "This program's, in {home}".loc("home" to ownHome)
    Label("Settings and keys".loc, style = Theme.type.heading)
    Spacer(Modifier.height(6.dp))
    PreferenceRow(
        "Code editor settings".loc, "The settings on this page, the languages files are read in and refactoring choices: this program's own, or dittoCODE's, which a change in either then changes in both".loc,
        IdeSettings.dittoSettings, name(false), { IdeSettings.chooseDittoSettings(false) },
    ) {
        Dropdown(IdeSettings.dittoSettings, choices, ::name, IdeSettings::chooseDittoSettings, Modifier.weight(1f))
    }
    PreferenceRow(
        "Code editor keys".loc, "The code editors' keyboard shortcuts: this program's own, or dittoCODE's, which a change in either then changes in both".loc,
        IdeSettings.dittoKeys, name(false), { IdeSettings.chooseDittoKeys(false) },
    ) {
        Dropdown(IdeSettings.dittoKeys, choices, ::name, IdeSettings::chooseDittoKeys, Modifier.weight(1f))
    }
}

