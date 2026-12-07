package ditto.ide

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
import toolkit.text.tr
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

/**
 * The Code page of Preferences: the colour theme every code editor and the shader editor use, chosen from moonshine's
 * bundled themes, the person's JetBrains scheme and VS Code settings, or one imported from a file; the font code is
 * drawn in, the theme's own or one moonshine carries; and whether Kotlin is formatted on save.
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
            tr("Back to the default theme, {theme}, on the window's background, and files not formatted on save", "theme" to (default?.label ?: "GitHub Dark Default")),
            enabled = CodeThemes.currentId != CodeThemes.DEFAULT_ID || CodeFormat.onSave || CodeThemes.themeBackground || !AutoSave.enabled || !SpellChecking.enabled || AutoSave.idleSeconds != AutoSave.DEFAULT_IDLE_SECONDS,
            onReset = {
                default?.let(::choose)
                CodeFormat.chooseOnSave(false)
                CodeThemes.chooseThemeBackground(false)
                AutoSave.choose(true)
                SpellChecking.choose(true)
                AutoSave.chooseIdle(AutoSave.DEFAULT_IDLE_SECONDS)
            },
        ) {
            Label(tr("How code is coloured in the code and shader editors, and formatted, in every project."), Modifier.weight(1f), style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 2)
        }
        ScrollColumn(Modifier.weight(1f).fillMaxWidth(), Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            Label(tr("Colour theme"), style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                tr("Theme"), tr("The bundled themes, your JetBrains IDE's scheme, your VS Code settings, or one imported"),
                CodeThemes.currentId != CodeThemes.DEFAULT_ID, default?.label ?: "GitHub Dark Default", { default?.let(::choose) },
            ) {
                Dropdown(current, options, ::name, ::choose, Modifier.weight(1f))
            }
            val themeFont = CodeThemes.current.font?.families?.firstOrNull() ?: tr("the editor's")
            val fonts = listOf<String?>(null) + BundledFonts.families
            PreferenceRow(tr("Font"), tr("The theme's own font, or one carried with the program (Source Code Pro, Monaspace), at the theme's size"), CodeThemes.fontFamily != null, tr("the theme's"), { CodeThemes.chooseFont(null) }) {
                Dropdown(CodeThemes.fontFamily, fonts, { it ?: tr("The theme's own ({font})", "font" to themeFont) }, CodeThemes::chooseFont, Modifier.weight(1f))
            }
            PreferenceRow(
                tr("Theme background"), tr("Draws code on the theme's own background colours; off, on the window's, so the code sits in the editor as its panels do"),
                CodeThemes.themeBackground, tr("off"), { CodeThemes.chooseThemeBackground(false) },
            ) {
                Checkbox(CodeThemes.themeBackground, CodeThemes::chooseThemeBackground)
                Spacer(Modifier.weight(1f))
            }
            val files = toolkit.ui.LocalFileDialogs.current
            PreferenceRow(tr("Import"), tr("A JetBrains scheme (.icls), a VS Code theme (.json), or VS Code settings (.json, .jsonc)"), false, "", {}) {
                Button(tr("Import a theme…"), icon = Icons.File) {
                    scope.launch {
                        val file = files.openFile(tr("Import a code theme"), null, listOf("*.icls", "*.json", "*.jsonc"), tr("JetBrains schemes, VS Code themes or settings")) ?: return@launch
                        status = null
                        CodeThemes.import(file) { result ->
                            status = result.fold({ tr("Imported {theme} from {file}.", "theme" to it.name, "file" to file.fileName) }, { tr("Could not import {file}: {why}", "file" to file.fileName, "why" to it.message) })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
            }
            if (CodeThemes.busy) Label(tr("Looking for your IDEs' themes…"), style = Theme.type.small, color = Theme.colors.textMuted)
            status?.let { Label(it, style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 3) }
            Spacer(Modifier.height(14.dp))
            Label(tr("Saving"), style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                tr("Save files automatically"),
                tr("As IntelliJ IDEA does: unsaved text is written when the window loses the keyboard, when another file or tab comes forward, before a game runs, and once the files have been left alone for the time below. Never formatted (Format on save is for Ctrl+S), and Undo still undoes what was saved"),
                !AutoSave.enabled, tr("on"), { AutoSave.choose(true) },
            ) {
                Checkbox(AutoSave.enabled, AutoSave::choose)
                Spacer(Modifier.weight(1f))
            }
            PreferenceRow(
                tr("Save after"), tr("How long files are left alone before they are saved"),
                AutoSave.idleSeconds != AutoSave.DEFAULT_IDLE_SECONDS, tr("{count} second", "{count} seconds", AutoSave.DEFAULT_IDLE_SECONDS), { AutoSave.chooseIdle(AutoSave.DEFAULT_IDLE_SECONDS) },
            ) {
                Dropdown(AutoSave.idleSeconds, AutoSave.IDLE_CHOICES, { tr("{count} second", "{count} seconds", it) }, AutoSave::chooseIdle, Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Label(tr("Spelling"), style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                tr("Check spelling"),
                tr("Misspelled words are underlined in Markdown and in code comments and strings, and a right click on one offers suggestions, Add to dictionary (your system's own user dictionary) and Ignore. ") +
                    (SpellChecking.session?.let { tr("Checking with {checker}.", "checker" to it.checkerName) } ?: tr("No spell checker was found on this system, so nothing is underlined.")),
                !SpellChecking.enabled, tr("on"), { SpellChecking.choose(true) },
            ) {
                Checkbox(SpellChecking.enabled, SpellChecking::choose)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Label(tr("Formatting"), style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            PreferenceRow(
                tr("Format on save"),
                tr("Each save lays the file out with its language's formatter, as Reformat Code (Ctrl+Alt+L) does, in every language that has one. Kotlin uses ktlint, the Kotlin standard formatter: its own style unless an .editorconfig above the file says otherwise. JSON formats as VS Code formats it, with the file's own indent; Rust with rustfmt, as rust-analyzer runs it (it comes with Rust: rustup component add rustfmt); Slang with clang-format, as the Slang extension for VS Code runs it (its .clang-format, else the extension's style); Markdown's tables as Markdown All in One lays them out. The first save of a file laid out otherwise rewrites its layout"),
                CodeFormat.onSave, tr("off"), { CodeFormat.chooseOnSave(false) },
            ) {
                Checkbox(CodeFormat.onSave, CodeFormat::chooseOnSave)
                Spacer(Modifier.weight(1f))
            }
        }
    }
}
