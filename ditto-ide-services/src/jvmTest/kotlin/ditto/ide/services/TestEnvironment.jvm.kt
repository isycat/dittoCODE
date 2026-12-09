package ditto.ide.services

actual fun environment(name: String): String = checkNotNull(System.getenv(name)) { "the build gives $name" }
