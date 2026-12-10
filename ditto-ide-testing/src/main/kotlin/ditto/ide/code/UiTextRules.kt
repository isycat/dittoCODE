package ditto.ide.code

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.test.assertTrue

/**
 * K5, F12, V3 and L10 (docs/ux-standards.md) over the Kotlin sources of the [roots] given, as the IDE's and its hosts'
 * tests check their own: a label never carries its key (the key column does), no text tells how to use a control, a
 * number shown goes through `PlainText.format`, and a button's hit area is 24 dp at least.
 */
class UiTextRules(roots: List<Path>, keep: (Path) -> Boolean = { true }) {
    private val sources: List<Pair<Path, String>> = roots.flatMap { root ->
        Files.walk(root.normalize()).use { walk -> walk.filter { it.extension == "kt" && keep(it) }.map { it to Files.readString(it) }.toList() }
    }

    private fun scan(pattern: Regex, what: String) {
        assertTrue(sources.isNotEmpty(), "sources found")
        for ((path, text) in sources) for (m in pattern.findAll(text)) {
            val line = text.substring(0, m.range.first).count { it == '\n' } + 1
            assertTrue(false, "${path.fileName}:$line $what: ${m.value}")
        }
    }

    fun noLabelCarriesItsKey() = scan(Regex("(Button|Label)\\(\"[^\"\n]*(\\((Ctrl|Alt|Shift)\\+|\\(Enter\\))[^\"\n]*\""), "puts a key in a button or label (tooltips may carry it)")

    fun noTextTellsHowToUseAControl() =
        scan(Regex("\"[^\"\n]*(Click to |Click an element|Drag to |Double-click to |Right-click to |Choose another|Open a file from|find one with)[^\"\n]*\""), "explains a control")

    /** V3: a number shown goes through `PlainText.format`, which reads back to the stored value, never a hand-rounded or hand-trimmed string. */
    fun noNumberIsFormattedByHand() = scan(Regex("String\\.format\\(|\"%[0-9.]*[dfg]\"|toString\\(\\)\\.removeSuffix\\(\"\\.0\"\\)|Math\\.round\\([^)]*\\* 100\\)"), "formats a number by hand")

    /** L10: a button's hit area is 24 dp at least (an icon inside may be smaller). */
    fun noButtonIsSmallerThan24dp() {
        scan(Regex("(IconButton|Button)\\([^\n]*size = (\\d|1\\d|2[0-3])\\.dp"), "a button under 24 dp")
        for ((path, text) in sources) {
            val calls = Regex("IconButton\\((?:[^()]|\\((?:[^()]|\\([^()]*\\))*\\))*\\)").findAll(text)
            for (m in calls) if (Regex("size = (\\d|1\\d|2[0-3])\\.dp").containsMatchIn(m.value)) {
                val line = text.substring(0, m.range.first).count { it == '\n' } + 1
                assertTrue(false, "${path.fileName}:$line an icon button under 24 dp")
            }
        }
    }
}
