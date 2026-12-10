package ditto.ide.code

/** Whether [label] has the letters of [typed] in order, case ignored, as VS Code's completion filter reads them. */
fun completionMatches(label: String, typed: String): Boolean {
    var at = 0
    for (c in typed) {
        at = label.indexOf(c, at, ignoreCase = true)
        if (at < 0) return false
        at++
    }
    return true
}
