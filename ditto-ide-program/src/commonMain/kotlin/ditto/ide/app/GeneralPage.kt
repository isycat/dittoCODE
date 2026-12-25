package ditto.ide.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.isycat.compose.ditto.SettingsSection
import com.isycat.editormodule.host.HostDocuments
import toolkit.appshell.FileTypesChoice
import toolkit.appshell.PreferencesPage
import toolkit.appshell.filesSection
import toolkit.appshell.interfaceSection
import toolkit.appshell.switchSetting
import toolkit.text.loc
import toolkit.ui.Icons

/**
 * The IDE's General page in Preferences, the same on the JVM and natively: the interface, and the files: whether unsaved
 * work is kept, and, where the program can be listed under Open with for the files it edits ([offer], the person's choice
 * of being asked), that offer.
 */
fun generalPages(offer: FileTypesChoice?): (HostDocuments) -> List<PreferencesPage> = { state ->
    val settings = state.settings.interfaceSettings
    listOf(
        PreferencesPage.of("General", Icons.Settings, "How the IDE works for you, in every directory.") {
            val shared = interfaceSection(settings)
            val files = filesSection(settings)
            var offered by remember { mutableStateOf(offer?.offerFileTypes ?: true) }
            listOf(
                SettingsSection(
                    shared.name,
                    shared.settings + switchSetting(
                        "Product name in title bar".loc, "Shows \"| dittoCODE\" beside the project name in the title bar".loc,
                        IdeTitleBar.showProductName, IdeTitleBar.DEFAULT_SHOW_PRODUCT_NAME, IdeTitleBar::chooseShowProductName,
                    ),
                ),
                SettingsSection(
                    files.name,
                    files.settings + listOfNotNull(offer?.let { choice ->
                        switchSetting(
                            "Offer to open code files".loc,
                            "As it starts, the IDE offers to be listed under Open with for the code and text files it edits, until it is or you turn this off".loc,
                            offered, true,
                        ) { on ->
                            offered = on
                            choice.offerFileTypes = on
                        }
                    }),
                ),
            )
        },
    )
}
