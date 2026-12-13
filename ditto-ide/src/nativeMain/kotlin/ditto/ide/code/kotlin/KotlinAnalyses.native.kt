package ditto.ide.code.kotlin

import ditto.ide.JvmPart

/** Natively, the Kotlin compiler runs in the JVM the program starts inside itself ([JvmPart]). */
internal actual val kotlinAnalyses: KotlinAnalyses? = JvmPart.service(KotlinAnalysesCodec, KotlinAnalysesCodec.IMPLEMENTATION)
