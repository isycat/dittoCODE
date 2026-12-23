@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package ditto.ide.code

import kotlin.concurrent.Volatile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import ditto.ide.textmate.TextMateWarmup
import toolkit.files.Preferences
import ditto.ide.Bundled
import ditto.ide.text
import ditto.ide.Disk
import ditto.ide.EditorSettings
import ditto.ide.awaitFirstPicture
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch
import toolkit.files.FilePath

/**
 * The code themes to choose among, and the one chosen, which every code editor draws in: those the IDE carries (the
 * default GitHub Dark Default, One Dark Pro, Dracula, Ayu Dark, ditto Dark, IntelliJ IDEA's and VS Code's default
 * dark themes, Leaf), the scheme the person's JetBrains IDE uses, their VS Code as their settings.json makes
 * it, and those imported from a file. The choice is kept among the editor's preferences.
 *
 * Finding them reads the IDEs' settings from disk, and making one ready reads its files and its grammars, which takes
 * from a tenth of a second to several on a cold disk; all of it is done off the interface's thread, and what the
 * interface shows is the theme and the list as they were last found.
 */
object CodeThemes {
    /** A theme to choose: what names it where it is kept, what it is called, where it comes from, and how it is made. */
    class Choice(val id: String, val label: String, val detail: String, val load: () -> CodeTheme)

    /** Where the choices are kept: the program's preferences or dittoCODE's ([ditto.ide.IdeSettings]). */
    private val preferences: Preferences? get() = EditorSettings.store
    private const val KEY = "ide-code-theme"
    private const val FONT_KEY = "ide-code-font"

    /** Where imported theme files are kept, beside the editor's preferences. */
    private val imported: FilePath get() = EditorSettings.home.resolve("code-themes")

    /** The theme chosen, as it came. */
    private var chosen: CodeTheme by mutableStateOf(Themes.DITTO_DARK)

    /** Whether the theme kept from before has been read, so [chosen] is it. */
    private var known: Boolean by mutableStateOf(false)

    // The chosen theme on the IDE's background, made once for each theme chosen.
    private var onOwnBackground: Pair<CodeTheme, CodeTheme>? = null

    /**
     * The theme code is drawn in now: the one chosen, on its own background where [themeBackground] says so, else on
     * the IDE's (the code background of the IDE's own theme), so the code sits in the editor as its panels do. While
     * the kept choice is being read, [Themes.AWAITED], in which code shows plain, never in the colours of another theme.
     */
    val current: CodeTheme
        get() {
            if (loaded && !known) return Themes.AWAITED
            val theme = chosen
            if (themeBackground) return theme
            onOwnBackground?.takeIf { it.first === theme }?.let { return it.second }
            return theme.onBackground(Themes.DITTO_DARK.palette.background).also { onOwnBackground = theme to it }
        }

    private const val BACKGROUND_KEY = "ide-code-theme-background"

    /** Whether code is drawn on its theme's own background colours (Preferences ▸ Code); off unless chosen. */
    var themeBackground: Boolean by mutableStateOf(preferences?.read(BACKGROUND_KEY)?.trim() == "true")
        private set

    fun chooseThemeBackground(value: Boolean) {
        themeBackground = value
        preferences?.write(BACKGROUND_KEY, value.toString())
    }

    /** The id of the choice [current] came from. */
    var currentId: String by mutableStateOf("ditto:dark")
        private set

    /** Every theme to choose among, as last found: the IDE's own until the first look has been. */
    var found: List<Choice> by mutableStateOf(builtInChoices())
        private set

    /** The font family code is drawn in, chosen in Preferences ▸ Code; null for the theme's own. */
    var fontFamily: String? by mutableStateOf(preferences?.read(FONT_KEY)?.trim()?.takeIf { it.isNotEmpty() })
        private set

    /** Draws code in [family] from now on, at the theme's size and spacing; null goes back to the theme's own font. */
    fun chooseFont(family: String?) {
        fontFamily = family
        preferences?.write(FONT_KEY, family ?: "")
    }

    /** [font] in the chosen family, where one is chosen. */
    fun withChosenFamily(font: CodeFont): CodeFont = fontFamily?.let { font.copy(families = listOf(it) + font.families) } ?: font

    /** Whether themes are being looked for or made ready now. */
    var busy: Boolean by mutableStateOf(false)
        private set

    private val worker = WorkThread("ditto-ide-code-themes")

    @Volatile
    private var loaded = false

    // When the themes were last looked for; null until they have been.
    @Volatile
    private var lastFound: Long? = null

    // Whether a look for the themes is waiting or under way.
    private val looking = AtomicBoolean(false)

    // The languages a program named to be made ready ahead of their first file (readyAhead).
    private val ahead = SharedSet<Language>()

    // The theme last chosen, as the worker knows it; null until the kept one is read.
    @Volatile
    private var settled: CodeTheme? = null

    // The languages code has been shown in, whatever the theme: those a change of theme makes ready before it shows.
    private val shown = SharedSet<Language>()

    /** Code in [language] is shown, or about to be. */
    internal fun shows(language: Language) {
        shown.add(language)
    }

    /**
     * At editor start: loads the saved theme choice (GitHub Dark Default if none), finds its font's faces and publishes it.
     * If the theme cannot be loaded, code shows in ditto Dark. The languages in [first] (those of the files the program
     * opens with) are made ready before the theme is published; any other as code in it first shows, plain until it is,
     * or ahead of that where the program names it ([readyAhead]).
     * The themes to choose among are looked for only as they are shown ([refresh]).
     */
    fun ensureLoaded(first: Collection<Language> = emptyList()) {
        if (loaded) return
        loaded = true
        later { loadKept(first) }
    }

    /**
     * Makes [languages] ready before any file in them shows, so their first shows coloured at once: for a program that
     * knows what its person opens. Each is made ready in turn off the interface's thread, once the theme is chosen and
     * the program's first window has drawn, and again under each theme chosen later. Every language named costs its
     * making ready at each start; one not named is made ready as code in it first shows. From any thread, before
     * [ensureLoaded] or after it.
     */
    fun readyAhead(languages: Collection<Language>) {
        for (language in languages) ahead.add(language)
        // A theme not read yet makes them ready itself, once it is.
        worker.execute { settled?.let { readyInTurn(it, languages.toList()) } }
    }

    /**
     * Makes [languages] ready under [theme] one at a time, each a task of its own: a file opened meanwhile, or another
     * theme chosen, waits for one of them at most. It stops where [theme] is no longer the one chosen.
     */
    private fun readyInTurn(theme: CodeTheme, languages: List<Language>) {
        val next = languages.firstOrNull() ?: return
        worker.execute {
            if (settled !== theme) return@execute
            // Waited for here, not in the warm-up's queue, where the file the program opens with would stand behind it.
            awaitFirstPicture()
            startReady(theme, next)
            TextMateWarmup.settle()
            readyInTurn(theme, languages.drop(1))
        }
    }

    /** Shows code in [theme] from now on, [change] made with it, and makes the languages named ahead ready under it. */
    private fun settleOn(theme: CodeTheme, change: () -> Unit) {
        publish { chosen = theme; change() }
        settled = theme
        readyInTurn(theme, Language.all.filter { it in ahead })
    }

    /**
     * Reads the choices again from where they are kept now ([ditto.ide.IdeSettings.store]), as the person switches
     * between the program's settings and dittoCODE's: the background, the font and the theme, made ready off the
     * interface's thread before it shows.
     */
    fun reload() {
        themeBackground = preferences?.read(BACKGROUND_KEY)?.trim() == "true"
        fontFamily = preferences?.read(FONT_KEY)?.trim()?.takeIf { it.isNotEmpty() }
        if (!loaded) return
        later { loadKept(emptyList()) }
    }

    private fun loadKept(first: Collection<Language>) {
        // The kept choice, else the default.
        val kept = preferences?.read(KEY)?.trim()?.takeIf { it.isNotEmpty() }
        // A kept choice no longer there (a theme taken out of the list, a deleted file) gives way to the default.
        val (id, theme) = kept?.let { k -> runCatching { themeFor(k) }.getOrNull()?.let { k to it } }
            ?: (DEFAULT_ID to runCatching { themeFor(DEFAULT_ID) }.getOrNull())
        // Its font's faces found before the first view asks for them, off AWT's event thread (CodeFaces.find).
        runCatching { CodeFaces.find(withChosenFamily(theme?.font ?: DEFAULT_FONT).families) }
        if (theme != null) {
            colourReady(theme, first)
            settleOn(theme) { currentId = id; known = true }
        } else {
            publish { known = true }
        }
    }

    /**
     * The theme the choice [id] names, made as [choices] would make it but without looking through every theme there
     * is (which reads every IDE's settings and extensions); null where it names none still there.
     */
    private fun themeFor(id: String): CodeTheme? {
        val rest = id.substringAfter(':')
        return when (id.substringBefore(':')) {
            "ditto" -> builtInChoices().firstOrNull { it.id == id }?.load?.invoke()
            "jetbrains" -> when (rest) {
                "Darcula" -> JetBrainsSchemes.darcula
                "Islands Dark" -> JetBrainsSchemes.islandsDark
                else -> FilePath.of(rest).takeIf { Disk.exists(it) }?.let { JetBrainsSchemes.load(it, JetBrainsSchemes.fontOf(it)) }
            }
            "vscode-default" -> VsCodeThemes.bundled(rest)?.let { VsCodeThemes.theme(it, name = rest, source = "VS Code's $rest (bundled)") }
            "vscode" -> VsCodeThemes.findInstalled(rest)?.let { VsCodeThemes.theme(it) }
            "file" -> FilePath.of(rest).takeIf { Disk.exists(it) }?.let(::load)
            else -> null
        }
    }

    /**
     * Makes the colouring under [theme] of the languages shown so far, and of those in [first], ready, their grammars read
     * and compiled ([TextMateWarmup]), so code open in them goes to it coloured, never plain or in the theme before.
     */
    private fun colourReady(theme: CodeTheme, first: Collection<Language> = emptyList()) {
        val languages = Language.all.filter { it in shown || it in first }
        if (languages.isEmpty()) return
        for (language in languages) startReady(theme, language)
        TextMateWarmup.settle()
    }

    /** Has the colouring of [language] under [theme] made ready, where it is not. */
    private fun startReady(theme: CodeTheme, language: Language) {
        val textMate = theme.textMate
        if (textMate != null && textMate.colours(language)) textMate.readyLexer(language) else language.readyLexer()
    }

    /** Looks for the themes to choose among again, where the last look was a while ago; [found] changes once it has. */
    fun refresh() {
        if (lastFound?.let { nanoTime() - it < REFRESH_NANOS } == true || !looking.compareAndSet(false, true)) return
        later {
            try {
                look()
            } finally {
                looking.store(false)
            }
        }
    }

    /** Finds the themes, and shows them; a look that failed counts as one, so a menu open does not ask again at once. */
    private fun look(): List<Choice> {
        try {
            val all = choices()
            publish { found = all }
            return all
        } finally {
            lastFound = nanoTime()
        }
    }

    /**
     * Draws code in [choice] from now on, and keeps the choice, once it and the colouring under it of the languages shown
     * are made ready, so open code changes theme once, coloured; [onFailure] where it cannot be.
     */
    fun choose(choice: Choice, onFailure: (Throwable) -> Unit = {}) = later {
        runCatching { choice.load() }.onSuccess { theme ->
            colourReady(theme)
            settleOn(theme) { currentId = choice.id }
            preferences?.write(KEY, choice.id)
        }.onFailure(onFailure)
    }

    /** Waits for what was asked of the themes before now, as tests do. */
    fun settle() {
        worker.submit {}.await()
    }

    // What has been asked of the worker and not yet done.
    private val pending = AtomicInt(0)

    /** Runs [work] off the interface's thread, after what was asked before it, [busy] while it does. */
    private fun later(work: () -> Unit) {
        pending.incrementAndFetch()
        worker.execute {
            publish { busy = true }
            try {
                work()
            } finally {
                if (pending.decrementAndFetch() == 0) publish { busy = false }
            }
        }
    }

    /** Changes Compose state from off the interface's thread, all at once. */
    private fun publish(change: () -> Unit) = Snapshot.withMutableSnapshot(change)

    private const val REFRESH_NANOS = 5_000_000_000L


    private const val ISYCAT = "isycat"

    /** The default theme's choice id: GitHub Dark Default, the most installed open-source dark theme. */
    const val DEFAULT_ID = "ditto:github-dark-default"

    /** A VS Code theme the IDE carries, as a choice. */
    private fun packaged(id: String, label: String, detail: String, theme: () -> ditto.ide.textmate.VsCodeTheme) =
        Choice(id, label, detail) { VsCodeThemes.theme(theme(), name = label, source = "$label (bundled)") }

    /**
     * The themes the IDE carries: the default; the most installed open-source dark themes after it (One Dark Pro,
     * Dracula, Ayu Dark); ditto Dark; IntelliJ IDEA's and VS Code's default dark themes; Leaf, Matcha, isycat and isycat VS Code.
     */
    private fun builtInChoices(): List<Choice> {
        val out = ArrayList<Choice>()
        out += packaged(DEFAULT_ID, "GitHub Dark Default", "default, GitHub Theme") { VsCodeThemes.githubDark() }
        out += packaged("ditto:one-dark-pro", "One Dark Pro", "One Dark Pro") { VsCodeThemes.oneDarkPro() }
        out += packaged("ditto:dracula", "Dracula", "Dracula Theme") { VsCodeThemes.dracula() }
        out += packaged("ditto:ayu-dark", "Ayu Dark", "Ayu") { VsCodeThemes.ayuDark() }
        out += Choice("ditto:dark", Themes.DITTO_DARK.name, "ditto") { Themes.DITTO_DARK }
        out += Choice("jetbrains:Islands Dark", "Islands Dark", "IntelliJ IDEA's default") { JetBrainsSchemes.islandsDark }
        out += Choice("vscode-default:${VsCodeThemes.DEFAULT_THEME}", VsCodeThemes.DEFAULT_THEME, "VS Code's default") {
            VsCodeThemes.theme(VsCodeThemes.bundled(VsCodeThemes.DEFAULT_THEME)!!, name = VsCodeThemes.DEFAULT_THEME, source = "VS Code's ${VsCodeThemes.DEFAULT_THEME} (bundled)")
        }
        // Leaf (VS Code settings over Dark 2026), carried with the IDE, and Matcha, Leaf less vibrant.
        out += Choice("ditto:green", "Leaf", "") { VsCodeThemes.fromSettings(resourceText("themes/green.vscode-settings.jsonc"), "Leaf", "Leaf (bundled)") }
        out += Choice("ditto:matcha", "Matcha", "") { VsCodeThemes.fromSettings(resourceText("themes/matcha.vscode-settings.jsonc"), "Matcha", "Matcha (bundled)") }
        // isycat: a JetBrains scheme in its IDE's editor font; isycat VS Code: VS Code colours and font over Dark 2026.
        out += Choice("ditto:isycat", ISYCAT, "") {
            JetBrainsSchemes.load(resourceText("themes/isycat.icls"), "isycat.icls", CodeFont(listOf("Source Code Pro"), JetBrainsSchemes.DEFAULT_SIZE, JetBrainsSchemes.DEFAULT_LINE_SPACING))
        }
        out += Choice("ditto:isycat-vscode", "isycat VS Code", "") { VsCodeThemes.fromSettings(resourceText("themes/isycat.vscode-settings.jsonc"), "isycat VS Code", "isycat VS Code (bundled)") }
        return out
    }

    private fun resourceText(path: String): String = Bundled.text(path)!!

    /**
     * The themes to choose among: those the IDE carries, then the person's: the scheme their JetBrains IDE uses
     * (IntelliJ IDEA's first), and those imported (a VS Code settings.json among them). Reads from disk: off the
     * interface's thread, as [refresh] calls it.
     */
    fun choices(): List<Choice> {
        val out = ArrayList(builtInChoices())
        // The scheme the person's JetBrains IDE uses: IntelliJ IDEA's, else the first IDE's that has one in use; not isycat,
        // which the IDE carries.
        JetBrainsSchemes.installed().firstOrNull { it.current }?.takeIf { it.name != ISYCAT }?.let { scheme ->
            out += Choice("jetbrains:${scheme.file}", scheme.name, "yours, ${scheme.product}") { JetBrainsSchemes.load(scheme.file, scheme.font) }
        }
        Disk.list(imported).sortedBy { it.name }.forEach { file ->
            out += Choice("file:$file", file.name.substringBeforeLast('.'), "imported") { load(file) }
        }
        return out
    }

    /**
     * Imports the theme in [file]: a JetBrains scheme (`.icls`), a VS Code theme (`*.json` with `tokenColors` or
     * `colors`), or VS Code settings (a settings.json, or a fragment of one); kept among the imported themes and chosen,
     * off the interface's thread, then [onDone] told how it went.
     */
    fun import(file: FilePath, onDone: (Result<CodeTheme>) -> Unit = {}) = later {
        val result = runCatching {
            val theme = load(file)
            val directory = imported
            Disk.makeDirectories(directory)
            val kept = directory.resolve(file.name)
            if (kept != file) Disk.copy(file, kept)
            look()
            colourReady(theme)
            settleOn(theme) { currentId = "file:$kept" }
            preferences?.write(KEY, "file:$kept")
            theme
        }
        onDone(result)
    }

    /** The theme [file] holds, whichever kind it is. */
    fun load(file: FilePath): CodeTheme {
        val text = Disk.text(file) ?: throw IllegalArgumentException("$file does not read")
        val name = file.name.substringBeforeLast('.')
        return when {
            file.name.endsWith(".icls", ignoreCase = true) || text.trimStart().startsWith("<") -> JetBrainsSchemes.load(text, file.name)
            looksLikeVsCodeTheme(text) -> VsCodeThemes.theme(ditto.ide.textmate.VsCodeTheme.load(file), name = name, source = "VS Code theme ${file.name}")
            else -> VsCodeThemes.fromSettings(text, name, "VS Code settings ${file.name}")
        }
    }

    private fun looksLikeVsCodeTheme(text: String): Boolean =
        Regex(""""(tokenColors|semanticTokenColors)"\s*:""").containsMatchIn(text) || (Regex(""""colors"\s*:""").containsMatchIn(text) && !text.contains("\"editor."))
}
