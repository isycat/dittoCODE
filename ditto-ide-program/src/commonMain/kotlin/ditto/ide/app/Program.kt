package ditto.ide.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.HostDocuments
import ditto.ide.code.CodeThemes
import ditto.ide.module.IdeCode
import toolkit.appshell.PreferencesPage
import toolkit.text.loc
import toolkit.ui.Button
import toolkit.ui.Icon
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.MenuItem
import toolkit.ui.Theme
import toolkit.ui.rememberHover

/**
 * The standalone IDE as a program on the editor-module host, the same on the JVM and natively: [name], working in a
 * directory (its files at the left, from the IDE module), Find in Files in its menu, [pages] in Preferences, and with no
 * directory open its start page, [logo] (drawn at the size it is given) beside [name] and [tagline], in [colors] over
 * the host's base.
 */
fun ideProgram(
    name: String,
    tagline: () -> String,
    logo: @Composable (Dp) -> Unit,
    pages: (HostDocuments) -> List<PreferencesPage> = { emptyList() },
    colors: toolkit.ui.EditorColors = DittoCodeBrand.colors,
): EditorProgram = EditorProgram(
    id = "ide",
    name = name,
    colors = colors,
    directories = true,
    showsWarnings = true,
    // No tab for the start: with a directory open the middle is bare, and with none open the start page is the window.
    startTab = false,
    // Its first start asks which keys the person wants: dittoCODE's, or IntelliJ IDEA's or VS Code's as they ship.
    keyPresets = ditto.ide.keys.KeyPresets.forThisSystem,
    menu = { state -> listOf(MenuItem("Find in files…".loc, state.settings.keymap.label(ditto.ide.IdeKeys.of(ditto.ide.CODE_KEYS, ditto.ide.code.CodeEditor.FIND_IN_FILES)), Icons.Search, enabled = state.workspace != null) { IdeCode.of(state.documentContext).projectFind.open(null) }) },
    pages = pages,
    titleBar = { state -> IdeTitleBar.titleBarText(state.workspace?.name, IdeTitleBar.showProductName, Theme.colors.textMuted) },
) { state -> if (state.workspace == null) StartPage(state, name, tagline, logo) else Empty() }

/** A directory open with no file in front: the middle stays bare, in an empty code editor's colour, with no line saying how to open a file (F12); the files are at its left. */
@Composable
private fun Empty() {
    Box(Modifier.fillMaxSize().background(CodeThemes.current.palette.background))
}

/** With no directory open: open one, or one opened lately. */
@Composable
private fun StartPage(state: HostDocuments, name: String, tagline: () -> String, logo: @Composable (Dp) -> Unit) {
    val recent = state.recentDirectories
    Box(Modifier.fillMaxSize().background(CodeThemes.current.palette.background), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 600.dp).padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                logo(40.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Label(name, style = Theme.type.title)
                    Label(tagline(), style = Theme.type.small, color = Theme.colors.textMuted)
                }
            }
            Spacer(Modifier.height(24.dp))
            Row {
                Button("Open a directory…".loc, primary = true, icon = Icons.Directory, onClick = state::chooseDirectory)
                Spacer(Modifier.width(8.dp))
                Button("New file".loc, icon = Icons.Plus, onClick = state::newDocument)
            }
            if (recent.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Label("Opened lately".loc, style = Theme.type.heading, color = Theme.colors.textSecondary)
                Spacer(Modifier.height(6.dp))
                for (directory in recent) {
                    val hover = rememberHover()
                    Row(
                        Modifier.fillMaxWidth().height(30.dp).background(if (hover.hovered) Theme.colors.hover else Color.Transparent)
                            .hoverable(hover.source).clickable(hover.source, indication = null) { state.openDirectory(directory) }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Directory, size = 14.dp, tint = Theme.colors.textSecondary)
                        Spacer(Modifier.width(8.dp))
                        val shown = ditto.ide.displayPath(directory)
                        Label(if (shown == "~") "~" else directory.name.ifEmpty { shown }, style = Theme.type.body)
                        Spacer(Modifier.width(10.dp))
                        Label(shown, Modifier.weight(1f), style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 1)
                    }
                }
            }
        }
    }
}
