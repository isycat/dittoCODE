package ditto.ide

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import toolkit.appshell.PreferencesPage
import toolkit.text.loc
import toolkit.ui.Checkbox
import toolkit.ui.Dropdown
import toolkit.ui.Label
import toolkit.ui.PreferenceRow
import toolkit.ui.PreferencesPageHeader
import toolkit.ui.ScrollColumn
import toolkit.ui.Theme

/** [module]'s own page under Preferences ▸ Code (IDE-152): its formatting and the settings it declares. */
fun languagePage(module: LanguageModule): PreferencesPage =
    PreferencesPage(module.name, module.icon, "How {language} files are formatted and edited, in every project".loc("language" to module.name.loc), "code-${module.id}") {
        LanguagePage(module, it)
    }

/** Every language module's page, by name, for under the Code page. */
fun languagePages(): List<PreferencesPage> = LanguageModule.all.sortedBy { it.name.lowercase() }.map(::languagePage)

@Composable
private fun LanguagePage(module: LanguageModule, modifier: Modifier) {
    val settings = module.allSettings
    Column(modifier.fillMaxWidth()) {
        PreferencesPageHeader(
            "Back to the defaults: {settings}".loc("settings" to settings.joinToString { "${it.label.loc} ${it.defaultName()}" }),
            enabled = settings.any { it.value != it.default },
            onReset = { settings.forEach { it.reset() } },
        ) {
            Label("How {language} files are formatted and edited, in every project.".loc("language" to module.name.loc), Modifier.weight(1f), style = Theme.type.small, color = Theme.colors.textMuted, maxLines = 2)
        }
        ScrollColumn(Modifier.weight(1f).fillMaxWidth(), Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            if (settings.isEmpty()) {
                Label("{language} has no settings of its own.".loc("language" to module.name.loc), style = Theme.type.small, color = Theme.colors.textMuted)
            }
            module.formatOnSave?.let { toggle ->
                Label("Formatting".loc, style = Theme.type.heading)
                Spacer(Modifier.height(6.dp))
                Setting(toggle, extra = module.formatting)
                Spacer(Modifier.height(14.dp))
            }
            if (module.settings.isNotEmpty()) {
                Label("Editing".loc, style = Theme.type.heading)
                Spacer(Modifier.height(6.dp))
                for (setting in module.settings) Setting(setting)
            }
        }
    }
}

/** [setting]'s row: its label, its tip (and [extra] after it), its control, and its reset to its default. */
@Composable
private fun <T> Setting(setting: LanguageSetting<T>, extra: String? = null) {
    val tip = setting.tip.loc + (extra?.let { ". " + it.loc } ?: "")
    PreferenceRow(setting.label.loc, tip, setting.value != setting.default, setting.defaultName(), { setting.reset() }) {
        when (setting) {
            is LanguageSetting.Toggle -> {
                Checkbox(setting.value, setting::choose)
                Spacer(Modifier.weight(1f))
            }
            is LanguageSetting.Choice<T> -> Dropdown(setting.value, setting.choices, { setting.name(it).loc }, setting::choose, Modifier.weight(1f))
        }
    }
}

private fun <T> LanguageSetting<T>.defaultName(): String = nameOf(default).loc

private fun <T> LanguageSetting<T>.reset() = choose(default)
