package ditto.ide.code.kotlin

import ditto.ide.jvmPart

/** Natively, the Kotlin compiler runs in the JVM the program starts inside itself ([jvmPart]). */
internal actual val kotlinAnalyses: KotlinAnalyses? = jvmPart.service(KotlinAnalysesCodec, KotlinAnalysesCodec.IMPLEMENTATION)
