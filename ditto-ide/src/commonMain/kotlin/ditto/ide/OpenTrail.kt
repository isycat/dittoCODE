package ditto.ide

/**
 * What a file open has done, kept for a crash report: a process that dies with no stack still says which step of which
 * file it was in. The last steps stay, oldest dropped first. Natively the host has no crash reporter yet, so it keeps none.
 */
expect object OpenTrail {
    /** [step] of opening [name], as `open requested`, `read`, `document made`, `shown as live`, `first layout`, `first paint`. */
    fun step(step: String, name: String)
}
