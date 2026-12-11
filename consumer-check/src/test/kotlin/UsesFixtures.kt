import ditto.ide.code.CodeScene
import ditto.ide.code.OffScreenScene
import ditto.ide.code.SceneDispatcher
import ditto.ide.code.UiTextRules
import ditto.ide.code.awaitThat
import ditto.ide.code.onUi

/** What a program's tests take of the test fixtures: the scenes, the dispatcher, the text rules, the UI thread and waiting helpers. */
val usedFixtures = listOf(CodeScene::class, OffScreenScene::class, SceneDispatcher::class, UiTextRules::class)

fun onTheUiThread(): Int = onUi { 1 }

suspend fun waitsFor() = awaitThat("nothing") { true }
