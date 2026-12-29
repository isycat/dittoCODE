package ditto.ide.code

internal actual fun findPattern(source: String, ignoreCase: Boolean): FindPattern = kotlinFindPattern(source, ignoreCase)
