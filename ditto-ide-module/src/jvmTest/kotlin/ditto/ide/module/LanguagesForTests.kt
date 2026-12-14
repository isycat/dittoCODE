package ditto.ide.module

import org.junit.platform.launcher.LauncherSession
import org.junit.platform.launcher.LauncherSessionListener

/** dittoCODE's language modules given to the editor as the tests start, as a program gives them as it starts: a test may read a language before it makes the IDE's module. */
class LanguagesForTests : LauncherSessionListener {
    override fun launcherSessionOpened(session: LauncherSession) = DittoLanguages.install()
}
