package ditto.ide

actual object OpenTrail {
    // Native crash reports come with the host's native crash reporter (IDE-NATIVE-START); until then nothing is kept.
    actual fun step(step: String, name: String) {}
}
