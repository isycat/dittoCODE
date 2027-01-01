package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.FirCliExceptionHandler
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirExceptionHandler
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.SessionConfiguration
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.util.SourceCodeAnalysisException

/**
 * What a session's code makes the compiler fail with, said with the file and the line it failed at. The compiler's own
 * handler names a file by its path, which text parsed in memory has none of, and failed itself in place of the failure
 * ("Sourceless FirFile contains a FirElement with a real source element").
 */
internal object KotlinFailures : FirExceptionHandler() {
    @OptIn(SessionConfiguration::class)
    fun of(session: FirSession) = session.register(FirExceptionHandler::class, this)

    override fun handleExceptionOnElementAnalysis(element: FirElement, throwable: Throwable): Nothing =
        FirCliExceptionHandler.handleExceptionOnElementAnalysis(element, throwable)

    override fun handleExceptionOnFileAnalysis(file: FirFile, throwable: Throwable): Nothing {
        if (throwable !is SourceCodeAnalysisException) throw throwable
        val line = file.sourceFileLinesMapping?.getLineByOffset(throwable.source.startOffset)?.plus(1)
        throw IllegalStateException("the compiler failed on ${file.name}${line?.let { ":$it" }.orEmpty()}: ${throwable.cause}", throwable.cause)
    }
}

/** Writes [message] where the program's warnings go: Java's log. */
internal fun warn(message: String) = java.util.logging.Logger.getLogger("ditto.ide").warning(message)
