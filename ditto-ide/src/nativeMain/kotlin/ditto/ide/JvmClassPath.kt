package ditto.ide

/** The jars of the JVM program the native program carries, without starting it; none where it carries none. */
fun jvmProgramClassPath(): List<String> = jvmPart.classPath
