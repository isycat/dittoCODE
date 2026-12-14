package ditto.ide

import ditto.ide.markdown.MarkdownModule
import org.junit.platform.launcher.LauncherSession
import org.junit.platform.launcher.LauncherSessionListener

/** dittoCODE's language modules given to the editor as the tests start, as a program gives them as it starts (DittoLanguages). */
class LanguagesForTests : LauncherSessionListener {
    override fun launcherSessionOpened(session: LauncherSession) = LanguageModule.install(listOf(MarkdownModule))
}
