package ditto.ide

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call

/** What a page tells its analysis, whose worker has a file system of its own, before it asks it anything: the files that changed. */
interface AnalysisFiles {
    suspend fun changed(files: List<Changed>)

    /** The file at [path], changed at [time] (milliseconds since 1970) to [bytes]; gone where they are null. */
    class Changed(val path: String, val time: Long, val bytes: ByteArray?)
}

/** [AnalysisFiles]' calls as messages. */
object AnalysisFilesCodec : ServiceCodec<AnalysisFiles> {
    override val id = "ditto.ide.AnalysisFiles"
    override val version = 1

    override fun client(calls: ServiceCalls): AnalysisFiles = object : AnalysisFiles {
        override suspend fun changed(files: List<AnalysisFiles.Changed>) = calls.call(0, {
            list(files) { file ->
                string(file.path)
                long(file.time)
                boolean(file.bytes != null)
                file.bytes?.let(::bytes)
            }
        }) { }
    }

    override suspend fun dispatch(service: AnalysisFiles, method: Int, request: MessageReader, reply: MessageWriter) =
        service.changed(request.list { AnalysisFiles.Changed(string(), long(), if (boolean()) bytes() else null) })
}
