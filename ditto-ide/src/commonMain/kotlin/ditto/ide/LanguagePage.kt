package ditto.ide

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import com.isycat.compose.ditto.Setting
import com.isycat.compose.ditto.SettingsSection
import com.isycat.compose.ditto.settingWidth
import toolkit.appshell.PreferencesPage
import toolkit.appshell.switchSetting
import toolkit.text.loc
import toolkit.ui.Dropdown
import toolkit.ui.Label
import toolkit.ui.Theme

/** [module]'s own page under Preferences ▸ Code (IDE-152): its formatting and the settings it declares. */
fun languagePage(module: LanguageModule): PreferencesPage =
    PreferencesPage.of(
        module.name, module.mark.icon, "How {language} files are formatted and edited, in every project".loc("language" to module.name.loc), "code-${module.id}",
        resets = module.allSettings.isNotEmpty(),
    ) {
        listOfNotNull(
            module.formatOnSave?.let { SettingsSection("Formatting".loc, listOf(setting(it, extra = module.formatting))) },
            module.settings.takeIf { it.isNotEmpty() }?.let { all -> SettingsSection("Editing".loc, all.map { setting(it) }) },
        ).ifEmpty {
            listOf(SettingsSection(module.name.loc) {
                Label("{language} has no settings of its own.".loc("language" to module.name.loc), style = Theme.type.small, color = Theme.colors.textMuted)
            })
        }
    }

/** Every language module's page, by name, for under the Code page. */
fun languagePages(): List<PreferencesPage> = LanguageModule.all.sortedBy { it.name.lowercase() }.map(::languagePage)

/** [setting] as its page shows it: its label, its tip (and [extra] after it), its control, and its default. */
private fun <T> setting(setting: LanguageSetting<T>, extra: String? = null): Setting {
    val tip = setting.tip.loc + (extra?.let { ". " + it.loc } ?: "")
    return when (setting) {
        is LanguageSetting.Toggle -> switchSetting(setting.label.loc, tip, setting.value, setting.default, setting::choose)
        is LanguageSetting.Choice<T> -> Setting(
            setting.label.loc, tip,
            default = setting.nameOf(setting.default).loc.takeIf { setting.value != setting.default }, onDefault = { setting.choose(setting.default) },
        ) { Dropdown(setting.value, setting.choices, { setting.name(it).loc }, setting::choose, Modifier.width(settingWidth)) }
    }
}
