package ditto.ide.code

import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Code on its theme's own background or on moonshine's, and Matcha as Leaf less vibrant. */
class ThemeBackgroundTest {
    private val themes = Path.of(System.getProperty("user.dir")).resolve("src/test/resources/themes")

    @Test
    fun onMoonshinesBackgroundTheCodeAreaGutterAndPlainTextTakeIt() {
        val isycat = JetBrainsSchemes.load(themes.resolve("isycat.icls"))
        val moonshine = Themes.MOONSHINE_DARK.palette.background
        val on = isycat.onBackground(moonshine)
        assertEquals(moonshine, on.palette.background)
        assertEquals(moonshine, on.palette.gutter)
        assertEquals(moonshine, on.style(DefaultKeys.TEXT).background)
        // Everything else stays the theme's.
        assertEquals(isycat.style(DefaultKeys.TEXT).foreground, on.style(DefaultKeys.TEXT).foreground)
        assertEquals(isycat.palette.selection, on.palette.selection)
        assertEquals(isycat.style(FoundMatches.SEARCH_RESULT), on.style(FoundMatches.SEARCH_RESULT))
    }

    @Test
    fun matchaIsLeafWithItsGreensCalmer() {
        fun colours(name: String): List<String> {
            val text = CodeThemes::class.java.getResourceAsStream("/ditto/ide/themes/$name.vscode-settings.jsonc")!!.use { it.readAllBytes().decodeToString() }
            // Its settings, past Matcha's own opening comment.
            val body = text.substring(text.indexOf("\"workbench.colorCustomizations\""))
            return Regex("#([0-9a-fA-F]{8}|[0-9a-fA-F]{6})\\b").findAll(body).map { it.groupValues[1].lowercase() }.toList()
        }
        val leaf = colours("green")
        val matcha = colours("matcha")
        assertEquals(leaf.size, matcha.size, "the same settings, colour for colour")
        var calmer = 0
        for ((l, m) in leaf.zip(matcha)) {
            val (lh, ll, ls) = hls(l)
            val (mh, ml, ms) = hls(m)
            if (ls >= 0.08f && lh in 75f..195f) {
                // A green: its hue and lightness kept, its saturation halved.
                assertEquals(lh, mh, 2f, "$l -> $m keeps its hue")
                assertEquals(ll, ml, 0.01f, "$l -> $m keeps its lightness")
                assertEquals(ls / 2, ms, 0.02f, "$l -> $m has half its saturation")
                calmer++
            } else {
                assertEquals(l, m, "a grey or a warning colour stays as it is")
            }
        }
        assertTrue(calmer >= 8, "Leaf's greens: $calmer")
    }

    @Test
    fun capturesLeafMatchaAndTheBackgrounds() {
        val captures = CodeScene.captures ?: return
        val text = Path.of(System.getProperty("user.dir")).resolve("src/test/resources/conformance/CodeActions.kt").toFile().readText().replace("\r\n", "\n")
        fun bundled(name: String, label: String) = VsCodeThemes.fromSettings(CodeThemes::class.java.getResourceAsStream("/ditto/ide/themes/$name.vscode-settings.jsonc")!!.use { it.readAllBytes().decodeToString() }, label, label)
        val isycat = JetBrainsSchemes.load(themes.resolve("isycat.icls"), CodeFont(listOf("Source Code Pro"), 13f, 1.2f))
        val cases = listOf(
            "leaf" to bundled("green", "Leaf"), "matcha" to bundled("matcha", "Matcha"),
            "isycat-own-background" to isycat, "isycat-moonshine-background" to isycat.onBackground(Themes.MOONSHINE_DARK.palette.background),
        )
        for ((name, theme) in cases) {
            val editor = CodeEditor(text, Language.forFile("x.kt"))
            CodeScene(editor, theme, width = 900, height = 420).use { scene ->
                editor.selectOne(Place(20, 4))
                editor.scrollY = 14f * 16f
                var image = scene.render()
                ditto.ide.textmate.TextMateWarmup.settle()
                repeat(60) { if (editor.standingIn || !editor.highlighter.caughtUp) image = scene.render() }
                scene.save(image, captures.resolve("theme-$name.png"))
            }
        }
    }

    /** [hex]'s hue in degrees, lightness and saturation, as HLS has them. */
    private fun hls(hex: String): Triple<Float, Float, Float> {
        val r = hex.substring(0, 2).toInt(16) / 255f
        val g = hex.substring(2, 4).toInt(16) / 255f
        val b = hex.substring(4, 6).toInt(16) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) / 2
        if (max == min) return Triple(0f, l, 0f)
        val d = max - min
        val s = if (l <= 0.5f) d / (max + min) else d / (2 - max - min)
        val h = when (max) {
            r -> ((g - b) / d).let { if (it < 0) it + 6 else it }
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        } * 60
        return Triple(h, l, s)
    }
}
