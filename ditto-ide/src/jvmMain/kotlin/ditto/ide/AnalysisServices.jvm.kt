package ditto.ide

import com.isycat.editormodule.services.ServiceCodec
import ditto.ide.library.AnalysisAnswers

/** The JVM program's own: called directly. */
internal actual object AnalysisServices {
    actual val available: Boolean get() = true
    actual val readsBuilds: Boolean get() = true

    actual fun <S : Any> of(codec: ServiceCodec<S>, implementation: String): S = AnalysisAnswers.service(codec)
}
