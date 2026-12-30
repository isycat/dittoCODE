package ditto.ide.app

import com.isycat.editormodule.host.EditorSession
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.SessionHome
import ditto.ide.FileMark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import toolkit.bugs.BugFiling
import toolkit.files.FilePath
import toolkit.files.Product
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IdePartsTest {
    init {
        // As the program's main does, before anything reads the person's settings: every test here shares them.
        Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
        installDittoCodeLanguages()
    }

    @Test
    fun ideDirectoryOfReturnsNullForFileInMissingDirectory() {
        val missing = FilePath.of("/definitely-nonexistent-ditto-dir-99999/sub/missing.kt")
        assertNull(ideDirectoryOf(missing))
    }

    /** dittoSPACE finds a report's project by the id it comes with: `dittocode`, where the program's own is `ide`. */
    @Test
    fun reportsNameDittoCodesProject() {
        val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline)
        val before = BugFiling.source
        try {
            reportAs(DittoCodeBrand.ID, DittoCodeBrand.NAME, "test", ideDocuments(EditorSession(program, emptyList(), CoroutineScope(Dispatchers.Default), NoDialogs, SessionHome.NOTHING, {})))
            val source = BugFiling.source!!
            assertEquals(listOf("dittocode", "dittoCODE", null), listOf(source.app, source.name, source.project()))
        } finally {
            BugFiling.source = before
        }
    }

    /** The file dialogs offer the directory worked in as the open project, as it stands when they open, and show a file with its language's icon. */
    @Test
    fun fileDialogsShowTheOpenDirectoryAndTheLanguagesIcons() {
        installDittoCodeLanguages()
        var worked: FilePath? = null
        val files = ideFiles { worked }
        assertEquals(emptyList(), files.places())
        val directory = FilePath.of("/projects/hello")
        worked = directory
        assertEquals(listOf("hello" to directory), files.places().map { it.name to it.directory })
        for (name in listOf("README.md", "sizes.csv", "Main.kt", "data.json")) {
            assertEquals(FileMark.of(FilePath.of(name)).icon.name, files.kinds[name.substringAfterLast('.')]?.name, name)
        }
    }

    @Test
    fun openingLanguagesSkipsFlagsAndFindsOpenedFileOrDirectoryReadme() {
        val dir = kotlinx.coroutines.runBlocking { toolkit.files.systemFiles.temporaryDirectory("ditto-open-lang") }
        try {
            val kt = dir.resolve("Main.kt")
            val readme = dir.resolve("README.md")
            ditto.ide.Disk.write(kt, "fun main() {}\n")
            ditto.ide.Disk.write(readme, "# Hello\n")
            assertEquals(emptyList(), openingLanguages(arrayOf("--timed", "--quit-after", "60")))
            assertEquals(listOf("kotlin"), openingLanguages(arrayOf("--timed", "--quit-after", "60", kt.text)).map { it.id })
            assertEquals(listOf("markdown"), openingLanguages(arrayOf(dir.text)).map { it.id })
            assertEquals(listOf("kotlin"), openingLanguages(arrayOf(dir.text, kt.text)).map { it.id })
        } finally {
            ditto.ide.Disk.deleteTree(dir)
        }
    }

    private object NoDialogs : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }
}
