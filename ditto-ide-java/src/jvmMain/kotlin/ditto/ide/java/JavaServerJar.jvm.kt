package ditto.ide.java

import java.io.File

// The server's jar (or classes' directory), which needs nothing else.
internal actual fun javaServerJar(): String? =
    ditto.ide.java.server.Main::class.java.protectionDomain.codeSource?.location?.let { File(it.toURI()).path }
