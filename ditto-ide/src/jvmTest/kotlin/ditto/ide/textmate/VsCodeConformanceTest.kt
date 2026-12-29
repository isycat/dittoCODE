package ditto.ide.textmate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import ditto.ide.code.VsCodeThemes
import org.junit.jupiter.api.Assumptions
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import kotlin.test.assertEquals

/**
 * The TextMate engine against VS Code's own: the same files, grammars, theme and settings read by VS Code's tokenizer
 * (vscode-textmate and Oniguruma, taken from a VS Code install, run by node) and by ours as the editor runs it, through
 * the grammars and theme it carries, every character's colour and font style compared. Where `ditto.ide.vscode`
 * names the directory holding that reference (the script, VS Code's modules and grammars), VS Code is asked; elsewhere, as
 * in CI, what it answered last is read from `conformance/vscode`, which `ditto.ide.record` writes anew.
 */
@Execution(ExecutionMode.CONCURRENT)
class VsCodeConformanceTest {
    private val reference = System.getProperty("ditto.ide.vscode")?.let(Path::of)
    private val record = System.getProperty("ditto.ide.record") != null
    private val resources = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources")
    private val corpus = resources.resolve("conformance")
    private val bundledGrammars = Path.of(System.getProperty("user.dir")).resolve("src/jvmMain/resources/ditto/ide/grammars")
    private val green = resources.resolve("themes/green.vscode-settings.jsonc")
    private val layered = resources.resolve("themes/layered.vscode-settings.jsonc")
    private val none = resources.resolve("themes/none.vscode-settings.jsonc")
    private val oneDarkPro = Path.of(System.getProperty("user.dir")).resolve("src/jvmMain/resources/ditto/ide/vscode-themes/OneDark-Pro.json")

    /** A theme to compare under: how ours loads it, the file VS Code reads, and its settings id. */
    private class Theme(val key: String, val load: () -> VsCodeTheme, val file: (Path) -> Path, val id: String)

    private val dark2026 = Theme("", { VsCodeThemes.bundled("Dark 2026") ?: error("Dark 2026 is not bundled") }, { it.resolve("ext/theme-defaults/themes/2026-dark.json") }, "Dark 2026")
    private val oneDark = Theme(".one-dark-pro", { VsCodeThemes.oneDarkPro() }, { oneDarkPro }, "One Dark Pro")
    private val github = Theme(".github-dark-default", { VsCodeThemes.githubDark() }, { oneDarkPro.resolveSibling("GitHub-dark-default.json") }, "GitHub Dark Default")
    private val dracula = Theme(".dracula", { VsCodeThemes.dracula() }, { oneDarkPro.resolveSibling("Dracula.json") }, "Dracula")
    private val ayu = Theme(".ayu-dark", { VsCodeThemes.ayuDark() }, { oneDarkPro.resolveSibling("Ayu-dark.json") }, "Ayu Dark")
    private val nightFlat = Theme(".one-dark-pro-night-flat", { VsCodeThemes.oneDarkPro(nightFlat = true) }, { oneDarkPro.resolveSibling("OneDark-Pro-night-flat.json") }, "One Dark Pro Night Flat")

    /** VS Code's answer for [file]: asked of VS Code where it is here, else as it last answered. */
    private fun expected(file: Path, language: String, settings: Path, theme: Theme): JsonObject {
        val golden = corpus.resolve("vscode/${file.name}.${settings.name.substringBefore('.')}${theme.key}.json.gz")
        val root = reference
        if (root == null) {
            Assumptions.assumeTrue(golden.exists(), "no answer of VS Code's kept for ${file.name}")
            return Json.parseToJsonElement(GZIPInputStream(Files.newInputStream(golden)).use { it.readAllBytes().decodeToString() }).jsonObject
        }
        val process = ProcessBuilder("node", root.resolve("vscode-colours.js").toString(), file.toString(), language, theme.file(root).toString(), settings.toString(), theme.id)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val output = process.inputStream.readAllBytes().decodeToString()
        check(process.waitFor() == 0) { "the reference failed for $file" }
        val answer = Json.parseToJsonElement(output).jsonObject
        if (record) {
            Files.createDirectories(golden.parent)
            val kept = JsonObject(mapOf("tokens" to answer["tokens"]!!))
            GZIPOutputStream(Files.newOutputStream(golden)).use { it.write(kept.toString().toByteArray()) }
        }
        return answer
    }

    private fun registryFor(theme: Theme, settings: Path): Registry = synchronized(registries) {
        registries.getOrPut(theme.key to settings) {
            val vscodeTheme = theme.load().customized(VsCodeSettings.parse(settings.readText()))
            bundledGrammarsLoaded.registry(vscodeTheme.textMateTheme())
        }
    }

    private fun compare(file: Path, language: String, settings: Path, theme: Theme = dark2026) {
        val expected = expected(file, language, settings, theme)
        val registry = registryFor(theme, settings)
        val colorMap = registry.theme.colorMap
        val lines = file.readText().replace("\r\n", "\n").split('\n')
        val start: Long
        val results = synchronized(registry) {
            val grammar = bundledGrammarsLoaded.grammar(registry, language)!!
            var state: StateStack? = null
            start = System.nanoTime()
            lines.map { line -> grammar.tokenizeLine(line, state).also { state = it.state } }
        }
        val elapsed = (System.nanoTime() - start) / 1e6
        var compared = 0
        val differences = ArrayList<String>()
        for (token in expected["tokens"]!!.jsonArray) {
            val a = token as JsonArray
            val l = a[0].jsonPrimitive.int
            val s = a[1].jsonPrimitive.int
            val e = a[2].jsonPrimitive.int
            val wantFg = a[3].jsonPrimitive.content
            val wantStyle = a[4].jsonPrimitive.int
            val wantBg = a[5].jsonPrimitive.content
            val t = results[l].tokens
            val lineLen = lines[l].length
            var idx = 0
            for (c in s until e) {
                compared++
                while (idx + 2 < t.size && t[idx + 2] <= c) idx += 2
                val ok = if (idx < t.size && c >= t[idx] && c < (if (idx + 2 < t.size) t[idx + 2] else lineLen)) {
                    val meta = t[idx + 1]
                    colorMap[EncodedTokenAttributes.foreground(meta)] == wantFg &&
                        EncodedTokenAttributes.fontStyle(meta) == wantStyle &&
                        colorMap[EncodedTokenAttributes.background(meta)] == wantBg
                } else false
                if (!ok && differences.size < 20) {
                    val got = if (idx < t.size && c >= t[idx] && c < (if (idx + 2 < t.size) t[idx + 2] else lineLen)) {
                        val meta = t[idx + 1]
                        Triple(colorMap[EncodedTokenAttributes.foreground(meta)], EncodedTokenAttributes.fontStyle(meta), colorMap[EncodedTokenAttributes.background(meta)])
                    } else null
                    differences += "${file.fileName}:${l + 1}:${c + 1} '${lines[l].substring(s, e)}' VS Code ${Triple(wantFg, wantStyle, wantBg)}, ours $got"
                }
            }
        }
        val against = if (reference != null) "VS Code ${expected["milliseconds"]} ms" else "against VS Code's kept answer"
        println("${file.fileName} ($language, ${settings.name}, ${theme.id}): $compared characters compared, ${differences.size} differ; $against, ours %.1f ms".format(elapsed))
        assertEquals(emptyList(), differences)
    }

    @Test
    fun slangColoursAsVsCodeColoursIt() = compare(corpus.resolve("foliage_material.slang"), "slang", green)

    @Test
    fun kotlinColoursAsVsCodeColoursIt() = compare(corpus.resolve("CodeActions.kt"), "kotlin", green)

    @Test
    fun jsonYamlRustAndMarkdownColourAsVsCodeColoursThem() {
        compare(corpus.resolve("sample.rs"), "rust", green)
        compare(corpus.resolve("package.json"), "json", green)
        compare(corpus.resolve("Tree.yaml"), "yaml", green)
        compare(corpus.resolve("editor.md"), "markdown", green)
    }

    @Test
    fun oneDarkProColoursEveryLanguageAsVsCodeDoes() {
        compare(corpus.resolve("foliage_material.slang"), "slang", none, oneDark)
        compare(corpus.resolve("CodeActions.kt"), "kotlin", none, oneDark)
        compare(corpus.resolve("sample.rs"), "rust", none, oneDark)
        compare(corpus.resolve("package.json"), "json", none, oneDark)
        compare(corpus.resolve("Tree.yaml"), "yaml", none, oneDark)
        compare(corpus.resolve("editor.md"), "markdown", none, oneDark)
    }

    @Test
    fun theDefaultThemeOneDarkProNightFlatColoursEveryLanguageAsVsCodeDoes() {
        compare(corpus.resolve("foliage_material.slang"), "slang", none, nightFlat)
        compare(corpus.resolve("CodeActions.kt"), "kotlin", none, nightFlat)
        compare(corpus.resolve("sample.rs"), "rust", none, nightFlat)
        compare(corpus.resolve("package.json"), "json", none, nightFlat)
        compare(corpus.resolve("Tree.yaml"), "yaml", none, nightFlat)
        compare(corpus.resolve("editor.md"), "markdown", none, nightFlat)
    }

    @Test
    fun theDefaultGitHubDarkAndTheOtherBundledThemesAndVsCodesOwnColourEveryLanguageAsVsCodeDoes() {
        for (theme in listOf(github, dracula, ayu, dark2026)) {
            compare(corpus.resolve("foliage_material.slang"), "slang", none, theme)
            compare(corpus.resolve("CodeActions.kt"), "kotlin", none, theme)
            compare(corpus.resolve("sample.rs"), "rust", none, theme)
            compare(corpus.resolve("package.json"), "json", none, theme)
            compare(corpus.resolve("Tree.yaml"), "yaml", none, theme)
            compare(corpus.resolve("editor.md"), "markdown", none, theme)
        }
    }

    @Test
    fun groupsRulesAndTheThemesOwnSectionsLayerAsInVsCode() {
        compare(corpus.resolve("CodeActions.kt"), "kotlin", layered)
        compare(corpus.resolve("foliage_material.slang"), "slang", layered)
    }

    @Test
    fun everyExpressionInTheGrammarsCompiles() {
        val failures = ArrayList<String>()
        fun walk(value: Any?, file: Path) {
            when (value) {
                is Map<*, *> -> for ((key, item) in value) {
                    if (key in setOf("match", "begin", "end", "while") && item is String) {
                        val source = RegExpSource(item, 0)
                        for (a in listOf(false, true)) for (g in listOf(false, true)) {
                            val resolved = source.resolveAnchors(a, g)
                            if (OnigScanner.compile(resolved) == null && Oniguruma.compile(resolved) == null && !BACK_REFERENCE_IN.containsMatchIn(resolved)) failures += "${file.fileName}: $resolved"
                        }
                    }
                    walk(item, file)
                }
                is List<*> -> value.forEach { walk(it, file) }
            }
        }
        // The grammars the editor carries, and where the reference is here, those it was taken from too.
        val directories = listOfNotNull(bundledGrammars, reference?.resolve("ext"))
        for (directory in directories) for (extension in directory.listDirectoryEntries().filter { it.isDirectory() }) {
            val syntaxes = extension.resolve("syntaxes").takeIf { it.isDirectory() } ?: continue
            for (file in syntaxes.listDirectoryEntries().filter { it.name.endsWith(".json") || it.name.endsWith(".tmLanguage") }) {
                walk(RawData.parse(file.readText(), file.fileName.toString()), file)
            }
        }
        println(failures.distinct().joinToString(System.lineSeparator()))
        assertEquals(emptyList(), failures.distinct())
    }

    private companion object {
        val bundledGrammarsLoaded: Grammars by lazy { Grammars.load(listOf(Grammars.bundled())) }
        val registries = HashMap<Pair<String, Path>, Registry>()

        /** End and while patterns with back-references compile only once those are filled in. */
        val BACK_REFERENCE_IN = Regex("""\\\d""")
    }
}
