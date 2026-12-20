package ditto.ide.app

import toolkit.files.FilePath
import kotlin.test.Test
import kotlin.test.assertNull

class IdePartsTest {
    @Test
    fun ideDirectoryOfReturnsNullForFileInMissingDirectory() {
        val missing = FilePath.of("/definitely-nonexistent-ditto-dir-99999/sub/missing.kt")
        assertNull(ideDirectoryOf(missing))
    }
}
