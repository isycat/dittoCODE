package ditto.ide.module

import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.runUntilDate

internal actual fun interfaceRuns() = NSRunLoop.mainRunLoop.runUntilDate(NSDate())
