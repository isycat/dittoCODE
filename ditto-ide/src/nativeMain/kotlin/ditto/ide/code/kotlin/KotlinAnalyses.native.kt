package ditto.ide.code.kotlin

import ditto.ide.jvmPart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * Natively, the Kotlin compiler runs in the JVM the program starts inside itself ([jvmPart]).
 * Resolved lazily off the UI thread on the first suspend call so opening a Kotlin file or checking availability never
 * blocks Frame 1 or file opening on `JNI_CreateJavaVM`.
 */
internal actual val kotlinAnalyses: KotlinAnalyses?
    get() = if (jvmPart.carried) LazyKotlinAnalyses else null

private object LazyKotlinAnalyses : KotlinAnalyses {
    @Volatile
    private var cached: KotlinAnalyses? = null
    private val service: KotlinAnalyses? by lazy {
        jvmPart.service(KotlinAnalysesCodec, KotlinAnalysesCodec.IMPLEMENTATION)
    }

    private suspend fun resolve(): KotlinAnalyses {
        cached?.let { return it }
        val resolved = withContext(Dispatchers.IO) { service }
            ?: error("This installation has no JVM runtime")
        cached = resolved
        return resolved
    }

    override suspend fun prepare(file: String, sourceDirectory: String?) =
        resolve().prepare(file, sourceDirectory)

    override suspend fun ready(root: String, sourceDirectory: String?) = resolve().ready(root, sourceDirectory)

    override suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>): KotlinAnalysed =
        resolve().colour(document, file, text, sourceDirectory, open)

    override suspend fun stored(file: String, text: String): KotlinStored? = resolve().stored(file, text)

    override suspend fun buildChanged(document: Long): Boolean =
        resolve().buildChanged(document)

    override suspend fun buildRead(revision: Long): Long =
        resolve().buildRead(revision)

    override suspend fun forget(document: Long) =
        resolve().forget(document)

    override suspend fun declarationExtensions(): List<String> =
        resolve().declarationExtensions()

    override suspend fun definition(document: Long, file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): KotlinLocation? =
        resolve().definition(document, file, text, offset, sourceDirectory, open)

    override suspend fun hasDefinition(document: Long, file: String, text: String, offset: Int): Boolean =
        resolve().hasDefinition(document, file, text, offset)

    override suspend fun inspect(document: Long, file: String, text: String, start: Int, end: Int, asked: Boolean, sourceDirectory: String?, open: List<OpenText>): ditto.ide.Inspection? =
        resolve().inspect(document, file, text, start, end, asked, sourceDirectory, open)

    override suspend fun occurrences(document: Long, text: String, offset: Int): List<KotlinOccurrence>? =
        resolve().occurrences(document, text, offset)

    override suspend fun usageCounts(file: String, text: String, sourceDirectory: String?, open: List<OpenText>, within: IntRange?, quick: Boolean): List<KotlinUsageCount>? =
        resolve().usageCounts(file, text, sourceDirectory, open, within, quick)

    override suspend fun uses(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>, exact: Boolean, conventions: Boolean): KotlinUses? =
        resolve().uses(file, text, offset, sourceDirectory, open, exact, conventions)

    override suspend fun implementations(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): KotlinUses? =
        resolve().implementations(file, text, offset, sourceDirectory, open)

    override suspend fun parameterInfo(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): ditto.ide.ParameterInfo? =
        resolve().parameterInfo(file, text, offset, sourceDirectory, open)

    override suspend fun complete(file: String, text: String, wordStart: Int, offset: Int, sourceDirectory: String?, open: List<OpenText>): List<KotlinOffer> =
        resolve().complete(file, text, wordStart, offset, sourceDirectory, open)

    override suspend fun intentions(document: Long, text: String, offset: Int, file: String?, sourceDirectory: String?, open: List<OpenText>): List<KotlinAction>? =
        resolve().intentions(document, text, offset, file, sourceDirectory, open)

    override suspend fun change(action: Long): KotlinChange? =
        resolve().change(action)

    override suspend fun introduceCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>): KotlinIntroduceCandidates =
        resolve().introduceCandidates(file, text, start, end, sourceDirectory, open)

    override suspend fun introduceVariable(
        file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, sourceDirectory: String?, open: List<OpenText>,
    ): KotlinIntroducedVariable =
        resolve().introduceVariable(file, text, range, scope, options, sourceDirectory, open)

    override suspend fun introducedTypeWriting(
        file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, introduced: KotlinIntroduced,
        sourceDirectory: String?, open: List<OpenText>,
    ): KotlinTypeWriting? =
        resolve().introducedTypeWriting(file, text, range, scope, options, introduced, sourceDirectory, open)

    override suspend fun extractCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>): KotlinExtractCandidates =
        resolve().extractCandidates(file, text, start, end, sourceDirectory, open)

    override suspend fun extractFunction(file: String, text: String, range: IntRange, target: Int, sourceDirectory: String?, open: List<OpenText>): KotlinExtractedFunction =
        resolve().extractFunction(file, text, range, target, sourceDirectory, open)

    override suspend fun inlineOffer(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): KotlinInlineOffer? =
        resolve().inlineOffer(file, text, offset, sourceDirectory, open)

    override suspend fun inline(file: String, text: String, offset: Int, choice: Int, sourceDirectory: String?, open: List<OpenText>): KotlinInlined =
        resolve().inline(file, text, offset, choice, sourceDirectory, open)

    override suspend fun structure(name: String, text: String): List<ditto.ide.StructureNode> =
        resolve().structure(name, text)
}
