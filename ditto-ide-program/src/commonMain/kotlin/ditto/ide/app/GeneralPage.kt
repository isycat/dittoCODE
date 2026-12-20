package ditto.ide.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.host.HostDocuments
import toolkit.appshell.FileTypesChoice
import toolkit.appshell.PreferencesPage
import toolkit.text.loc
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.Theme

/**
 * The IDE's General page in Preferences, the same on the JVM and natively: the interface, and, where the program can be
 * listed under Open with for the files it edits ([offer], the person's choice of being asked), that offer.
 */
fun generalPages(offer: FileTypesChoice?): (HostDocuments) -> List<PreferencesPage> = { state ->
    listOf(
        PreferencesPage(
            "General", Icons.Settings,
            if (offer != null) "The interface, and the files the IDE is listed for" else "The interface",
        ) { GeneralPage(state, offer, it) },
    )
}

@Composable
private fun GeneralPage(state: HostDocuments, offer: FileTypesChoice?, modifier: Modifier) {
    val interfaceSettings = state.settings.interfaceSettings
    var offered by remember { mutableStateOf(offer?.offerFileTypes ?: true) }
    fun chooseOffer(on: Boolean) {
        offered = on
        offer?.offerFileTypes = on
    }
    Column(modifier.fillMaxWidth()) {
        val titleBarChanged = IdeTitleBar.showProductName != IdeTitleBar.DEFAULT_SHOW_PRODUCT_NAME
        toolkit.ui.PreferencesPageHeader(
            "Puts every preference on this page back as the IDE starts with it; the keyboard's keys stay as they are".loc,
            enabled = interfaceSettings.changed || !offered || titleBarChanged,
            onReset = {
                interfaceSettings.reset()
                chooseOffer(true)
                IdeTitleBar.chooseShowProductName(IdeTitleBar.DEFAULT_SHOW_PRODUCT_NAME)
            },
        ) {
            Label("How the IDE works for you, in every directory.".loc, Modifier.weight(1f), style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 2)
        }
        toolkit.ui.ScrollColumn(Modifier.weight(1f).fillMaxWidth(), Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            if (offer != null) {
                Label("Files".loc, style = Theme.type.heading)
                Spacer(Modifier.height(6.dp))
                toolkit.ui.PreferenceRow(
                    "Offer to open code files".loc, "As it starts, the IDE offers to be listed under Open with for the code and text files it edits, until it is or you turn this off".loc,
                    !offered, "on".loc, { chooseOffer(true) },
                ) {
                    toolkit.ui.Checkbox(offered, ::chooseOffer)
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
            }
            Label("Interface".loc, style = Theme.type.heading)
            Spacer(Modifier.height(6.dp))
            toolkit.appshell.InterfaceRows(interfaceSettings)
            toolkit.ui.PreferenceRow(
                "Product name in title bar".loc,
                "Shows \"| dittoCODE\" beside the project name in the title bar".loc,
                titleBarChanged,
                "on".loc,
                { IdeTitleBar.chooseShowProductName(IdeTitleBar.DEFAULT_SHOW_PRODUCT_NAME) },
            ) {
                toolkit.ui.Checkbox(IdeTitleBar.showProductName, IdeTitleBar::chooseShowProductName)
                Spacer(Modifier.weight(1f))
            }
        }
    }
}
