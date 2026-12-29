package ditto.ide

import com.isycat.editormodule.services.ServiceCodec

/** Of the program's [jvmPart], as it stands at each call: a program that embeds the editor gives its own. */
internal actual object AnalysisServices {
    actual val available: Boolean get() = jvmPart.carried
    actual val readsBuilds: Boolean get() = true

    actual fun <S : Any> of(codec: ServiceCodec<S>, implementation: String): S =
        codec.client { method, request -> jvmPart.calls(codec, implementation).call(method, request) }
}
