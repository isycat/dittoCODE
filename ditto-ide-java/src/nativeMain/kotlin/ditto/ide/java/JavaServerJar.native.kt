package ditto.ide.java

import ditto.ide.jvmProgramClassPath

// Of the jars of the JVM program carried beside this one, the server's.
internal actual fun javaServerJar(): String? =
    jvmProgramClassPath().firstOrNull { it.substringAfterLast('/').substringAfterLast('\\').startsWith("ditto-ide-java-server") }
