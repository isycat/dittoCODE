package ditto.ide.app

import com.isycat.editormodule.host.EditorSession
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.SessionHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import toolkit.bugs.BugFiling
import toolkit.files.FilePath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IdePartsTest {
    @Test
    fun ideDirectoryOfReturnsNullForFileInMissingDirectory() {
        val missing = FilePath.of("/definitely-nonexistent-ditto-dir-99999/sub/missing.kt")
        assertNull(ideDirectoryOf(missing))
    }

    /** dittoSPACE finds a report's project by the id it comes with: `dittocode`, where the program's own is `ide`. */
    @Test
    fun reportsNameDittoCodesProject() {
        val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline, {})
        val before = BugFiling.source
        try {
            reportAs(DittoCodeBrand.ID, DittoCodeBrand.NAME, "test", ideDocuments(EditorSession(program, emptyList(), CoroutineScope(Dispatchers.Default), NoDialogs, SessionHome.NOTHING, {})))
            val source = BugFiling.source!!
            assertEquals(listOf("dittocode", "dittoCODE", null), listOf(source.app, source.name, source.project()))
        } finally {
            BugFiling.source = before
        }
    }

    private object NoDialogs : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }
}
