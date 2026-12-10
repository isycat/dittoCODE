package ditto.ide.code

import toolkit.files.Preferences
import ditto.ide.languageOptions
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.YamlLanguage
import java.nio.file.Files
import java.nio.file.Path
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path
import kotlin.io.path.writeText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A file's language set by hand from the status bar: kept per file, across editors, following the file, and found by search. */
class FileLanguagesTest {
    private val root: Path = Files.createTempDirectory("file-languages")
    private val directory = root.filePath
    private val preferences = Preferences(root.resolve("preferences"))

    private fun file(name: String, text: String = "a: 1\n"): FilePath = root.resolve(name).also { it.writeText(text) }.filePath

    @Test
    fun aFileReadsInItsNamesLanguageUntilOneIsChosen() {
        val config = file("settings.conf")
        val languages = FileLanguages(preferences)
        assertSame(Language.PLAIN, languages.languageOf(config))
        assertNull(languages.chosen(config))
        languages.choose(config, YamlLanguage)
        assertSame(YamlLanguage, languages.languageOf(config))
    }

    @Test
    fun theChoiceIsKeptForTheNextEditorAndAutoDetectForgetsIt() {
        val config = file("settings.conf")
        FileLanguages(preferences).choose(config, YamlLanguage)
        val next = FileLanguages(preferences)
        assertSame(YamlLanguage, next.chosen(config))
        next.choose(config, null)
        assertNull(FileLanguages(preferences).chosen(config))
        assertSame(Language.PLAIN, FileLanguages(preferences).languageOf(config))
    }

    @Test
    fun oneFilesChoiceLeavesAnotherFileAndAnotherEditorsChoiceAsTheyWere() {
        val a = file("a.conf")
        val b = file("b.conf")
        val first = FileLanguages(preferences)
        val second = FileLanguages(preferences)
        first.choose(a, YamlLanguage)
        second.choose(b, JsonLanguage)
        val read = FileLanguages(preferences)
        assertSame(YamlLanguage, read.chosen(a))
        assertSame(JsonLanguage, read.chosen(b))
    }

    @Test
    fun aMovedFileOrDirectoryKeepsItsFilesChoices() {
        val from = file("old.conf")
        Files.createDirectories(root.resolve("deploy"))
        val inDirectory = file("deploy/app.conf")
        val languages = FileLanguages(preferences)
        languages.choose(from, YamlLanguage)
        languages.choose(inDirectory, JsonLanguage)
        val to = directory.resolve("new.conf")
        Files.move(from.path, to.path)
        languages.moved(from, to)
        Files.move(root.resolve("deploy"), root.resolve("release"))
        languages.moved(directory.resolve("deploy"), directory.resolve("release"))
        val read = FileLanguages(preferences)
        assertSame(YamlLanguage, read.chosen(to))
        assertNull(read.chosen(from))
        assertSame(JsonLanguage, read.chosen(directory.resolve("release/app.conf")))
        assertNull(read.chosen(inDirectory))
    }

    @Test
    fun theNewestChoicesAreKept() {
        val languages = FileLanguages(preferences, limit = 3)
        val first = directory.resolve("first.conf")
        languages.choose(first, YamlLanguage)
        for (i in 0 until 3) languages.choose(directory.resolve("f$i.conf"), JsonLanguage)
        val read = FileLanguages(preferences)
        assertNull(read.chosen(first))
        assertSame(JsonLanguage, read.chosen(directory.resolve("f0.conf")))
    }

    @Test
    fun aChoiceMadeInAnotherWindowHoldsOnceRead() {
        val config = file("settings.conf")
        val here = FileLanguages(preferences)
        FileLanguages(preferences).choose(config, YamlLanguage)
        assertNull(here.chosen(config))
        here.refresh()
        assertSame(YamlLanguage, here.chosen(config))
    }

    @Test
    fun theSamePathWrittenAnotherWayIsTheSameFile() {
        val config = file("settings.conf")
        FileLanguages(preferences).choose(directory.resolve("x/../settings.conf"), KotlinLanguage)
        assertSame(KotlinLanguage, FileLanguages(preferences).chosen(config))
    }

    @Test
    fun everyFileOfAnExtensionReadsInItsLanguageUnlessAFileWasSetItself() {
        val a = file("a.conf")
        val b = file("b.CONF")
        val own = file("own.conf")
        val other = file("other.txt")
        val languages = FileLanguages(preferences)
        languages.choose(own, JsonLanguage)
        languages.associate("conf", YamlLanguage)
        val read = FileLanguages(preferences)
        assertSame(YamlLanguage, read.languageOf(a))
        assertSame(YamlLanguage, read.languageOf(b), "extensions match whatever their case")
        assertNull(read.chosen(a), "not a choice of the file's own")
        assertSame(JsonLanguage, read.languageOf(own), "a file's own choice wins")
        assertSame(Language.PLAIN, read.languageOf(other))
        read.associate("conf", null)
        assertSame(Language.PLAIN, FileLanguages(preferences).languageOf(a))
    }

    @Test
    fun aNameWithoutAnExtensionHasNone() {
        assertEquals("conf", FileLanguages.extensionOf("a.Conf"))
        assertNull(FileLanguages.extensionOf("Makefile"))
        assertNull(FileLanguages.extensionOf(".gitignore"))
        assertNull(FileLanguages.extensionOf("name."))
    }

    @Test
    fun thePickerListsAutoDetectFirstThenEveryLanguageByName() {
        val options = languageOptions("", "by its name: Plain text")
        assertEquals("Auto detect", options.first().title)
        assertEquals("by its name: Plain text", options.first().detail)
        assertEquals(Language.all.size + 1, options.size)
        assertEquals(Language.all.map { it.displayName }.sortedBy { it.lowercase() }, options.drop(1).map { it.title })
    }

    @Test
    fun thePickerFindsALanguageByNameIdOrExtension() {
        assertSame(YamlLanguage, languageOptions("yaml", "").first().language)
        assertSame(YamlLanguage, languageOptions("yml", "").first().language)
        assertSame(KotlinLanguage, languageOptions("kts", "").first().language)
        assertSame(JsonLanguage, languageOptions("JSON", "").first().language)
        assertNull(languageOptions("auto", "").first().language)
        assertEquals(emptyList(), languageOptions("zzzq", ""))
    }
}
