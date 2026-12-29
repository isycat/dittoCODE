package ditto.ide

import toolkit.crash.Crashes
import kotlin.test.Test
import kotlin.test.assertEquals

/** The steps of a file's opening are in the crash report's breadcrumbs, on the JVM and natively alike. */
class OpenTrailTest {
    @Test
    fun theLastStepsOfOpeningAFileAreKeptForACrashReport() {
        for (i in 1..13) OpenTrail.step("read", "$i.kt")
        assertEquals((2..13).map { "read: $it.kt" }, Crashes.context.snapshot().toMap()["opening a file"])
    }
}
