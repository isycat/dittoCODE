package ditto.ide.code.kotlin

import java.nio.file.Path

/** Kotlin's analysis in the JVM ([KotlinAnalyses]): [KotlinColouring], called directly or through the module bridge. */
class JvmKotlinAnalyses : KotlinAnalyses {
    override suspend fun prepare(file: String, sourceDirectory: String?) = KotlinColouring.prepare(Path.of(file), sourceDirectory?.let(Path::of))

    override suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.colour(document, Path.of(file), text, sourceDirectory?.let(Path::of), open.paths())

    override suspend fun storedLines(file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.storedLines(Path.of(file), text, sourceDirectory?.let(Path::of), open.paths())?.let(::KotlinLines)

    override suspend fun buildChanged(document: Long) = KotlinColouring.buildChanged(document)

    override suspend fun buildRead(revision: Long) = KotlinColouring.buildRead(revision)

    override suspend fun declarationExtensions() = KotlinDialects.declarationExtensions.toList()

    override suspend fun definition(document: Long, file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.definition(document, Path.of(file), text, offset, sourceDirectory?.let(Path::of), open.paths())?.let { KotlinLocation(it.file.toString(), it.offset) }

    override suspend fun hasDefinition(document: Long, file: String, text: String, offset: Int) = KotlinColouring.hasDefinition(document, Path.of(file), text, offset)

    override suspend fun documentation(document: Long, text: String, offset: Int) = KotlinColouring.documentation(document, text, offset)

    override suspend fun occurrences(document: Long, text: String, offset: Int) = KotlinColouring.occurrences(document, text, offset)

    override suspend fun usageCounts(file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.usageCounts(Path.of(file), text, sourceDirectory?.let(Path::of), open.paths())

    override suspend fun uses(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>, exact: Boolean, conventions: Boolean) =
        KotlinColouring.uses(Path.of(file), text, offset, sourceDirectory?.let(Path::of), open.paths(), exact, conventions)?.named()

    override suspend fun implementations(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.implementations(Path.of(file), text, offset, sourceDirectory?.let(Path::of), open.paths())?.named()

    override suspend fun parameterInfo(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.parameterInfo(Path.of(file), text, offset, sourceDirectory?.let(Path::of), open.paths())

    override suspend fun complete(file: String, text: String, wordStart: Int, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.complete(Path.of(file), text, wordStart, offset, sourceDirectory?.let(Path::of), open.paths())

    override suspend fun intentions(document: Long, text: String, offset: Int, file: String?, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.intentions(document, text, offset, file?.let(Path::of), sourceDirectory?.let(Path::of), open.paths())?.let { found ->
            val listed = java.util.concurrent.ConcurrentHashMap<Long, KotlinIntentions.Action>()
            fun named(action: KotlinIntentions.Action): KotlinAction {
                val id = nextAction.incrementAndGet()
                listed[id] = action
                return KotlinAction(id, action.text, action.kind, action.choose?.let { KotlinActionChoice(it.title, it.actions.map(::named)) })
            }
            found.map(::named).also { offered[document] = listed }
        }

    override suspend fun change(action: Long): KotlinChange? =
        offered.values.firstNotNullOfOrNull { it[action] }?.let { KotlinColouring.change(it) }

    override suspend fun forget(document: Long) {
        offered.remove(document)
        KotlinColouring.forget(document)
    }

    /** The actions each document was offered last, by their ids. */
    private val offered = java.util.concurrent.ConcurrentHashMap<Long, Map<Long, KotlinIntentions.Action>>()
    private val nextAction = java.util.concurrent.atomic.AtomicLong()

    private fun KotlinColouring.Uses.named() = KotlinUses(
        name, byFile.mapKeys { it.key.toString() }, declared.mapKeys { it.key.toString() }, texts.mapKeys { it.key.toString() },
    )

    private fun List<OpenText>.paths(): Map<Path, String> = associate { Path.of(it.file) to it.text }
}

// The JVM program's analysis is its own: called directly.
internal actual val kotlinAnalyses: KotlinAnalyses? = JvmKotlinAnalyses()
