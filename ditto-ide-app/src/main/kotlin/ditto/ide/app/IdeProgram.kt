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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.HostDocuments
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
import kotlin.io.path.name

/**
 * The standalone IDE as a program on the editor-module host: [product]'s name, working in a directory (its files at the left,
 * from the IDE module), Find in Files in its menu, its General page in Preferences, and with no file open its start page.
 */
fun ideProgram(product: IdeProduct): EditorProgram = EditorProgram(
    id = "ide",
    name = product.name,
    directories = true,
    showsWarnings = true,
    // Its first start asks which keys the person wants: dittoCODE's, or IntelliJ IDEA's or VS Code's as they ship.
    keyPresets = ditto.ide.keys.KeyPresets.forThisSystem,
    menu = { state -> listOf(MenuItem("Find in files…".loc, state.settings.keymap.label(ditto.ide.IdeKeys.of(ditto.ide.CODE_KEYS, ditto.ide.code.CodeEditor.FIND_IN_FILES)), Icons.Search, enabled = state.workspace != null) { IdeCode.of(state.documentContext).projectFind.open(null) }) },
    pages = { state -> listOf(PreferencesPage("General", Icons.Settings, "The interface, and the files the IDE is listed for") { GeneralPage(state, it) }) },
) { state -> if (state.workspace == null) StartPage(state) else Empty() }

/** A directory open with no file in front: the middle stays bare, with no line saying how to open a file (F12); the files are at its left. */
@Composable
private fun Empty() {
    Box(Modifier.fillMaxSize().background(Theme.colors.panel))
}

/** With no directory open: open one, or one opened lately. */
@Composable
private fun StartPage(state: HostDocuments) {
    val product = LocalIdeProduct.current
    val recent = state.recentDirectories
    Box(Modifier.fillMaxSize().background(Theme.colors.panel), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp).padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                toolkit.ui.DrawnImage(product.logo, 40.dp, product.name)
                Spacer(Modifier.width(14.dp))
                Column {
                    Label(product.name, style = Theme.type.title)
                    Label(product.tagline(), style = Theme.type.small, color = Theme.colors.textMuted)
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
                        Label(directory.name, style = Theme.type.body)
                        Spacer(Modifier.width(10.dp))
                        Label(directory.parent?.toString().orEmpty(), Modifier.weight(1f), style = Theme.type.small, color = Theme.colors.textMuted)
                    }
                }
            }
        }
    }
}

/** The interface, and whether the IDE offers to be listed under Open with for the files it edits. */
@Composable
private fun GeneralPage(state: HostDocuments, modifier: Modifier) {
    val interfaceSettings = state.settings.interfaceSettings
    var offer by remember { mutableStateOf(IdeFileTypesChoice.offerFileTypes) }
    fun chooseOffer(on: Boolean) {
        offer = on
        IdeFileTypesChoice.offerFileTypes = on
    }
    Column(modifier.fillMaxWidth()) {
        toolkit.ui.PreferencesPageHeader(
            "Puts every preference on this page back as the IDE starts with it; the keyboard's keys stay as they are".loc,
            enabled = interfaceSettings.changed || !offer, onReset = { interfaceSettings.reset(); chooseOffer(true) },
        ) {
            Label("How the IDE works for you, in every directory.".loc, Modifier.weight(1f), style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 2)
        }
        toolkit.ui.ScrollColumn(Modifier.weight(1f).fillMaxWidth(), Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            Label("Files".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            toolkit.ui.PreferenceRow(
                "Offer to open code files".loc, "As it starts, the IDE offers to be listed under Open with for the code and text files it edits, until it is or you turn this off".loc,
                !offer, "on".loc, { chooseOffer(true) },
            ) {
                toolkit.ui.Checkbox(offer, ::chooseOffer)
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Label("Interface".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            toolkit.appshell.InterfaceRows(interfaceSettings)
        }
    }
}
