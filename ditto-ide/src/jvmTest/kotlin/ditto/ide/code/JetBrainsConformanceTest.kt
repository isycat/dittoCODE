package ditto.ide.code

import ditto.ide.code.kotlin.KotlinOccurrence
import ditto.ide.code.kotlin.KotlinOccurrenceMarks
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ditto.ide.code.kotlin.KotlinAnalysis
import ditto.ide.code.kotlin.KotlinColours
import ditto.ide.code.kotlin.KotlinOccurrences
import ditto.ide.textmate.TextMateWarmup
import org.junit.jupiter.api.Assumptions
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * dittoCODE's colouring under a JetBrains scheme against IntelliJ IDEA's own, dumped off the screen by its test
 * framework (`ditto.ide.jetbrains` names the dump; elsewhere, as in CI, the one kept in `conformance`, which
 * `ditto.ide.record` writes anew): what its lexer gives each character, and what its editor paints once its analysis
 * has run, compared with what dittoCODE gives it. Reports how many characters differ and where, and fails where more
 * differ than did.
 */
// Holds no window and shares nothing with another test: it runs beside the rest (junit-platform.properties).
@Execution(ExecutionMode.CONCURRENT)
class JetBrainsConformanceTest {
    private val themes = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/themes")
    private val corpus = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance")

    /** How a character looks; [others], the further lines drawn beside [effect], which IntelliJ's dump names one of. */
    private data class Look(val fg: String?, val bg: String?, val font: Int, val effect: String?, val others: Set<String> = emptySet())

    private fun hex(c: Color?): String? = c?.let { "#%06X".format(it.toArgb() and 0xFFFFFF) }

    /** A line's name as JetBrains' `EffectType` names it. */
    private fun jetBrainsName(effect: TextEffect): String = when (effect) {
        TextEffect.BOX -> "BOXED"
        TextEffect.UNDERLINE -> "LINE_UNDERSCORE"
        TextEffect.WAVE -> "WAVE_UNDERSCORE"
        TextEffect.STRIKEOUT -> "STRIKEOUT"
        TextEffect.BOLD_UNDERLINE -> "BOLD_LINE_UNDERSCORE"
        TextEffect.BOLD_DOTTED -> "BOLD_DOTTED_LINE"
        TextEffect.ROUNDED_BOX -> "ROUNDED_BOX"
    }

    @Test
    fun colouringMatchesIntelliJ() = compare("intellij-isycat.json.gz", JetBrainsSchemes.load(themes.resolve("isycat.icls")), System.getProperty("ditto.ide.jetbrains"))

    /** Under Islands Dark, IntelliJ IDEA 2025.3's default dark scheme, as dittoCODE carries it (`ditto.ide.jetbrains.islands` names a new dump). */
    @Test
    fun islandsDarkColouringMatchesIntelliJ() = compare("intellij-islands-dark.json.gz", JetBrainsSchemes.islandsDark, System.getProperty("ditto.ide.jetbrains.islands"))

    private fun compare(keptName: String, theme: CodeTheme, dump: String?) {
        val kept = corpus.resolve(keptName)
        val given = dump?.let(Path::of)
        Assumptions.assumeTrue(given != null || kept.exists(), "needs IntelliJ's dump, or the one kept")
        val keptDump = if (kept.exists()) Json.parseToJsonElement(GZIPInputStream(Files.newInputStream(kept)).use { it.readAllBytes().decodeToString() }).jsonObject else JsonObject(emptyMap())
        // A given dump adds to the kept one, its files replacing the kept dump's of the same name.
        val givenDump = given?.let { Json.parseToJsonElement(it.readText()).jsonObject }
        // A given dump's files outside the corpus (a game's own sources) are read where the dump names them.
        val outside = givenDump?.keys?.associate { Path.of(it).name to Path.of(it) }.orEmpty()
        val reference = if (givenDump == null) keptDump else JsonObject(keptDump + givenDump.mapKeys { (file, _) -> Path.of(file).name })
        val report = StringBuilder()
        val differing = LinkedHashMap<String, Int>()
        // Every differing character listed, not only the first of each kind (ditto.ide.jetbrains.all).
        val all = System.getProperty("ditto.ide.jetbrains.all") != null
        // Pre-collect every caret requested for each Kotlin file so each file is analysed once per dump and shared across themes.
        val caretsByFile = HashMap<String, LinkedHashSet<Int>>()
        for (named in reference.keys) {
            val file = named.substringBefore('#')
            val caret = named.substringAfter('#', "").toIntOrNull() ?: continue
            caretsByFile.getOrPut(Path.of(file).name) { LinkedHashSet() } += caret
        }
        for ((named, entry) in reference) {
            // `<file>#<offset>` was dumped with the caret at that offset, the element under it highlighted.
            val file = named.substringBefore('#')
            val caret = named.substringAfter('#', "").toIntOrNull()
            // The dump names each file as IntelliJ read it; the kept copies of them lie in the corpus.
            val path = corpus.resolve(Path.of(file).name).takeIf { it.exists() } ?: outside[Path.of(file).name] ?: corpus.resolve(Path.of(file).name)
            val text = path.readText().replace("\r\n", "\n")
            val editor = CodeEditor(text, Language.forFile(path.name))
            editor.colourFor(theme)
            TextMateWarmup.settle()
            editor.colourFor(theme)
            val buffer = editor.buffer
            // The lexer's spans, before the analysis' marks go over them.
            val lexedLines = Array(buffer.lineCount) { editor.highlighter.tokens(it, Long.MAX_VALUE / 4) }
            if (path.name.endsWith(".kt")) analyse(path, text, caret, caretsByFile[path.name].orEmpty())?.let { (lines, under) ->
                editor.highlighter.mark(lines)
                editor.highlighter.overlay(KotlinOccurrenceMarks.byLine(text, under))
            }
            val defaultFg = (entry.jsonObject["default"]!!.jsonObject["fg"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            // Ours, for each offset: the style its span gives, plain text taking the editor's own colour.
            // Painted, and the lexer's layer alone: for keys stacked from the lexer and annotations, the first layer.
            val ours = arrayOfNulls<Look>(text.length)
            val oursLexer = arrayOfNulls<Look>(text.length)
            fun look(style: TokenStyle) = Look(
                hex(style.foreground) ?: defaultFg, hex(style.background), (if (style.bold) 1 else 0) or (if (style.italic) 2 else 0),
                style.effect?.takeIf { style.effectColor != null }?.let(::jetBrainsName),
                setOfNotNull(style.extraEffect?.takeIf { style.extraEffectColor != null }?.let(::jetBrainsName)),
            )
            val plainLook = Look(defaultFg, null, 0, null)
            var offset = 0
            for (line in 0 until buffer.lineCount) {
                val tokens = editor.highlighter.tokens(line, Long.MAX_VALUE / 4)
                val length = buffer.lineLength(line)
                for (c in 0 until length) {
                    ours[offset + c] = plainLook
                    oursLexer[offset + c] = plainLook
                }
                var i = 0
                while (i < tokens.size) {
                    val key = HighlightKey.byId(tokens[i + 2])
                    val painted = look(theme.style(key))
                    for (c in tokens[i] until minOf(tokens[i + 1], length)) ours[offset + c] = painted
                    i += 3
                }
                val lexedTokens = lexedLines[line]
                i = 0
                while (i < lexedTokens.size) {
                    val key = HighlightKey.byId(lexedTokens[i + 2])
                    val lexed = look(theme.style(if (key.stacked) key.layers!!.first() else key))
                    for (c in lexedTokens[i] until minOf(lexedTokens[i + 1], length)) oursLexer[offset + c] = lexed
                    i += 3
                }
                offset += length + 1
            }
            for (layer in if (caret != null) listOf("painted") else listOf("lexer", "painted")) {
                var compared = 0
                var differ = 0
                val examples = LinkedHashMap<String, String>()
                for (span in entry.jsonObject[layer]!!.jsonArray) {
                    val a = span as JsonArray
                    val start = a[0].jsonPrimitive.int
                    val end = a[1].jsonPrimitive.int
                    val attrs = a[2] as? JsonObject
                    fun field(name: String) = (attrs?.get(name)?.takeIf { it !is JsonNull })?.jsonPrimitive?.content
                    val want = Look(field("fg") ?: defaultFg, field("bg"), field("font")?.toInt() ?: 0, field("effect"))
                    for (o in start until minOf(end, text.length)) {
                        if (text[o] == '\n' || text[o] == ' ' || text[o] == '\t') continue
                        compared++
                        val got = (if (layer == "lexer") oursLexer[o] else ours[o]) ?: continue
                        // A background equal to the editor's own is no background.
                        val wantBg = want.bg?.takeIf { it != hex(theme.palette.background) }
                        val gotBg = got.bg?.takeIf { it != hex(theme.palette.background) }
                        val same = got.fg == want.fg && gotBg == wantBg && got.font == want.font &&
                            (got.effect == want.effect || want.effect in got.others || layer == "painted" && want.effect == null)
                        if (!same) {
                            differ++
                            val word = text.substring(start, minOf(end, text.length)).take(30)
                            val token = if (a.size > 3) a[3].jsonPrimitive.content else ""
                            examples.putIfAbsent(if (all) "$o" else "$word|$token", "'$word'@$start $token IntelliJ $want, ours $got")
                        }
                    }
                }
                val what = path.name + (caret?.let { " with the caret at $it" } ?: "")
                report.append("$what $layer: $differ of $compared characters differ\n")
                examples.values.take(if (all) 2000 else 12).forEach { report.append("    $it\n") }
                differing["$what $layer"] = differ
            }
        }
        println(report)
        System.getProperty("ditto.ide.jetbrains.report")?.let { Path.of(it).toFile().writeText(report.toString()) }
        if (given != null && System.getProperty("ditto.ide.record") != null) {
            // Kept with each file named by its name alone, as the corpus holds it.
            val renamed = JsonObject(reference.mapKeys { (file, _) -> Path.of(file.substringBefore('#')).name + file.substringAfter('#', "").let { if (it.isEmpty()) "" else "#$it" } })
            GZIPOutputStream(Files.newOutputStream(kept)).use { it.write(renamed.toString().toByteArray()) }
        }
        // No more differ than did when this was last looked at: none, but where dittoCODE is known to fall short.
        for ((what, differ) in differing) {
            val allowed = KNOWN_GAPS[what] ?: 0
            assertTrue(differ <= allowed, "$what: $differ characters differ from IntelliJ, where $allowed did")
        }
    }

    /**
     * IntelliJ's analysis of a Kotlin file, as the dump was made: with the Kotlin standard library, and the sources kept
     * beside the file as `<name>.context.zip`, which it was dumped among. Lambda braces are left out, as IntelliJ's test
     * framework leaves them out.
     */
    private fun analyse(path: Path, text: String, caret: Int? = null, allCarets: Set<Int> = emptySet()): Pair<List<IntArray?>, List<KotlinOccurrence>>? {
        // Compose.kt was dumped with Compose's runtime beside the standard library, as IntelliJ's Compose plugin needs it.
        val libraries = listOf(Regex("""kotlin-stdlib-\d.*\.jar""")) + if (path.name == "Compose.kt") listOf(Regex("""runtime-desktop-.*\.jar""")) else emptyList()
        // A game's own classpath and sources, as its dump was made (ditto.ide.jetbrains.classpath and .context,
        // `;`-separated), where given.
        val stdlib = System.getProperty("ditto.ide.jetbrains.classpath")?.split(";")?.map { java.io.File(it) }
            ?: System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
                .filter { jar -> libraries.any { jar.fileName.toString().matches(it) } }.map { it.toFile() }
        val extraContext = System.getProperty("ditto.ide.jetbrains.context")
        val key = AnalysisKey(path.toAbsolutePath().normalize().toString(), text, stdlib.map { it.absolutePath }, extraContext)
        val cached = synchronized(analysedCache) { analysedCache[key] }
        if (cached != null && (caret == null || caret in cached.occurrences)) {
            return cached.lines to (caret?.let { cached.occurrences[it] }.orEmpty())
        }
        val sources = ArrayList<KotlinAnalysis.Source>()
        val context = corpus.resolve(path.name.removeSuffix(".kt") + ".context.zip")
        extraContext?.split(';')?.map(Path::of)?.filter { it.toAbsolutePath() != path.toAbsolutePath() }?.forEach {
            sources += KotlinAnalysis.Source(it.name, it.readText().replace("\r\n", "\n"))
        }
        if (context.exists()) java.util.zip.ZipInputStream(Files.newInputStream(context)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                sources += KotlinAnalysis.Source(entry.name, zip.readAllBytes().decodeToString().replace("\r\n", "\n"))
            }
        }
        val carets = LinkedHashSet<Int>(allCarets).also { if (caret != null) it += caret }
        val built = ditto.ide.code.kotlin.SharedTestAnalysis.use(stdlib) { analysis ->
            val resolved = analysis.analyse(KotlinAnalysis.Source(path.name, text), sources) ?: return@use null
            val lines = KotlinColours.byLine(text, KotlinColours.marks(resolved, lambdaBraces = false))
            val occurrences = HashMap<Int, List<KotlinOccurrence>>()
            for (c in carets) occurrences[c] = KotlinOccurrences.at(resolved, c).orEmpty()
            AnalysedFile(lines, occurrences)
        } ?: return null
        synchronized(analysedCache) { analysedCache[key] = built }
        return built.lines to (caret?.let { built.occurrences[it] }.orEmpty())
    }

    private data class AnalysisKey(val path: String, val text: String, val stdlib: List<String>, val context: String?)
    private class AnalysedFile(val lines: List<IntArray?>, val occurrences: Map<Int, List<KotlinOccurrence>>)

    private companion object {
        private val analysedCache = HashMap<AnalysisKey, AnalysedFile>()
        /**
         * Where dittoCODE colours otherwise than IntelliJ, and by how much: JSON's lexer layer differs by design, as
         * dittoCODE lays the property-key and link colours IntelliJ paints later into its lexer, so its painted layer
         * matches. Kotlin's references were dumped with the Kotlin standard library and a real JDK 21, and CodeActions.kt
         * among the sources kept beside it, as dittoCODE analyses them.
         */
        val KNOWN_GAPS = mapOf(
            "package.json lexer" to 278,
        )
    }
}
