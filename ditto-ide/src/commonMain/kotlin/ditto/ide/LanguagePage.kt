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

/** [module]'s own page under Preferences ▸ Code (IDE-152): its formatting and the settings it declares. */
fun languagePage(module: LanguageModule): PreferencesPage =
    PreferencesPage.of(
        module.name, module.mark.icon, "How {language} files are formatted and edited, in every project".loc("language" to module.name.loc), "code-${module.id}",
    ) {
        listOfNotNull(
            module.formatOnSave?.let { SettingsSection("Formatting".loc, listOf(setting(it, extra = module.formatting))) },
            module.settings.takeIf { it.isNotEmpty() }?.let { all -> SettingsSection("Editing".loc, all.map { setting(it) }) },
        )
    }

/** The page of every language module that has settings, by name, for under the Code page. */
fun languagePages(): List<PreferencesPage> = LanguageModule.all.filter { it.allSettings.isNotEmpty() }.sortedBy { it.name.lowercase() }.map(::languagePage)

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
