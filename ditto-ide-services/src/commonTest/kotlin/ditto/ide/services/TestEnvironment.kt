package ditto.ide.services

/** The build's setting [name] for the tests (ditto-ide-services/build.gradle.kts). */
expect fun environment(name: String): String
