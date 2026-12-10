package ditto.ide.app

import ditto.ide.code.UiTextRules
import java.nio.file.Path
import kotlin.test.Test

/** K5, F12, V3 and L10 for the standalone IDE and the IDE module ([UiTextRules]). */
class IdeRulesTest {
    private val rules by lazy {
        val here = Path.of(System.getProperty("user.dir"))
        UiTextRules(listOf(here.resolve("src/main/kotlin")) + listOf("commonMain", "jvmMain", "nativeMain").map { here.resolve("../ditto-ide-module/src/$it/kotlin") })
    }

    @Test fun noLabelCarriesItsKey() = rules.noLabelCarriesItsKey()

    @Test fun noTextTellsHowToUseAControl() = rules.noTextTellsHowToUseAControl()

    @Test fun noNumberIsFormattedByHand() = rules.noNumberIsFormattedByHand()

    @Test fun noButtonIsSmallerThan24dp() = rules.noButtonIsSmallerThan24dp()
}
