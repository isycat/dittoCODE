package ditto.ide

import toolkit.files.FilePath
import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a native program is installed: with its own files, and beside the file the person starts where that unpacked them. */
class InstallDirectoriesTest {
    private fun of(own: String, single: String?) = installDirectories(FilePath.of(own), single).map { it.text }

    @Test
    fun aSingleFileProgramIsInstalledWhereItsFileIs() {
        assertEquals(listOf("/tools/apps/ditto-ide-1a2b", "/tools"), of("/tools/apps/ditto-ide-1a2b", "/tools/ditto-ide"))
        assertEquals(listOf("D:/tools/apps/ditto-ide-1a2b", "D:/tools"), of("D:\\tools\\apps\\ditto-ide-1a2b", "D:\\tools\\ditto-ide.exe"))
        assertEquals(listOf("/usr/lib/ditto-ide"), of("/usr/lib/ditto-ide", null))
    }

    @Test
    fun anotherProgramsVariableIsNotItsOwn() {
        assertEquals(listOf("/usr/lib/ditto-ide"), of("/usr/lib/ditto-ide", "/other/program"))
        assertEquals(listOf("/tools/apps/ditto-ide-1a2b"), of("/tools/apps/ditto-ide-1a2b", "/other/program"))
        assertEquals(listOf("/tools/apps/ditto-ide-1a2b"), of("/tools/apps/ditto-ide-1a2b", "ditto-ide"))
    }
}
