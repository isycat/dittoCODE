// A compiler plugin the build makes itself, for its other projects: it opens the class its option names.
plugins { kotlin("jvm") }
dependencies { compileOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:KOTLIN") }
kotlin.compilerOptions.optIn.add("org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi")
