package ditto.ide.schema

import kotlin.time.Clock

/** The time now, in milliseconds since 1970: what a file's last change is read against (`Disk.modified`). */
internal fun wallClockMillis(): Long = Clock.System.now().toEpochMilliseconds()
