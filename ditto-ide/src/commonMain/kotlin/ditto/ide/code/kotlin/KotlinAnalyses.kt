package ditto.ide.code.kotlin

import androidx.compose.ui.graphics.Color
import ditto.ide.code.Place
import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call
import ditto.ide.Inspection
import ditto.ide.code.HighlightKey

/**
 * Kotlin as the Kotlin compiler analyses it, where the compiler runs: in the JVM. The JVM program calls it directly; a
 * native program through the module bridge, in the JVM it starts beside its first frame. Each document an editor
 * follows has an id its caller gives, which later calls about its last analysis name, until [forget].
 */
interface KotlinAnalyses {
    /** Makes ready what [file] is analysed with (the compiler, its libraries), as a program opens with it. */
    suspend fun prepare(file: String, sourceDirectory: String?)

    /**
     * Makes ready what the Kotlin of the project at [root] analysed last is analysed with, and analyses it, as the
     * project's directory opens with no Kotlin file yet: a file of its module opened next waits for none of that.
     */
    suspend fun ready(root: String, sourceDirectory: String?)

    /**
     * Document [document], the file [file] as [text], analysed among the Kotlin sources under [sourceDirectory], [open]
     * standing for what the module's open files hold: its colours, problems and hints. Kept as the document's last
     * analysis. Cancelled, it stops.
     */
    suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>): KotlinAnalysed

    /** What the last analysis of [file] as [text] gave, kept on disk (StoredMarks); null where none is kept of that text. */
    suspend fun stored(file: String, text: String): KotlinStored?

    /** Whether what is read of document [document]'s build now, or the host's compiler arguments for it, differ from what its last analysis was made with. */
    suspend fun buildChanged(document: Long): Boolean

    /** Returns once any build was read anew after [revision] (0 at first): the revision read then. */
    suspend fun buildRead(revision: Long): Long

    /** Document [document] is no longer followed: what was kept of it is freed. */
    suspend fun forget(document: Long)

    /**
     * The extensions, lower case, of the files a module's Kotlin is read with beside `.kt`: the declarations of the
     * Kotlin dialects here (KotlinDialect).
     */
    suspend fun declarationExtensions(): List<String>

    /** Where the name at [offset] of document [document]'s last analysis was declared: there, or in another file of the module. */
    suspend fun definition(document: Long, file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): KotlinLocation?

    /** Whether the name at [offset] of document [document]'s last analysis, if of [text], stands for a declaration to go to. */
    suspend fun hasDefinition(document: Long, file: String, text: String, offset: Int): Boolean

    /**
     * What is from [start] to [end] of [text]: its type, the declaration it stands for and that one's documentation. Of a
     * name alone, from document [document]'s last analysis if of [text]; [asked] for by the person, of an expression
     * too, the text analysed first where it was not. Null where there is nothing to say.
     */
    suspend fun inspect(document: Long, file: String, text: String, start: Int, end: Int, asked: Boolean, sourceDirectory: String?, open: List<OpenText>): Inspection?

    /** The uses in document [document]'s last analysis of [text] of what the name at [offset] stands for, read and written. */
    suspend fun occurrences(document: Long, text: String, offset: Int): List<KotlinOccurrence>?

    /**
     * The declarations of [file] as [text] whose uses across the module are counted above them, with their counts; with
     * [within], only those named there and those only the file itself can use; with [quick], of those the ones few files name,
     * which are soon counted.
     */
    suspend fun usageCounts(file: String, text: String, sourceDirectory: String?, open: List<OpenText>, within: IntRange?, quick: Boolean): List<KotlinUsageCount>?

    /**
     * The uses across the module of what the name at [offset] stands for; of the declaration alone where [exact], not of
     * its overrides; with operators and other conventions where [conventions]. Null where it stands for nothing declared.
     */
    suspend fun uses(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>, exact: Boolean, conventions: Boolean): KotlinUses?

    /**
     * The uses across the project's Kotlin files of the Java declaration ([packageName], [className], [member], [arity]:
     * parameter count for a method or constructor, -1 otherwise), starting from [file]; null where none use it.
     */
    suspend fun javaUses(file: String, packageName: String, className: String, member: String?, arity: Int, sourceDirectory: String?, open: List<OpenText>): KotlinUses?

    /** The implementations across the module of the class, interface or member at [offset]. */
    suspend fun implementations(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): KotlinUses?

    /** What the call round [offset] can be given (Parameter Info). */
    suspend fun parameterInfo(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): ditto.ide.ParameterInfo?

    /** The offers for the word typed from [wordStart] to [offset]. */
    suspend fun complete(file: String, text: String, wordStart: Int, offset: Int, sourceDirectory: String?, open: List<OpenText>): List<KotlinOffer>

    /**
     * The actions (intentions and fixes) for the caret at [offset] of document [document]'s last analysis of [text], in
     * the order IntelliJ lists them; with [file], the text analysed first where the last analysis is of another. Null where
     * there is no analysis of the text. The actions of the document listed before are let go of.
     */
    suspend fun intentions(document: Long, text: String, offset: Int, file: String?, sourceDirectory: String?, open: List<OpenText>): List<KotlinAction>?

    /** The edits of the action [action] names ([KotlinAction.id]); null where it is no longer offered. */
    suspend fun change(action: Long): KotlinChange?

    /** What can be introduced as a variable from [start] to [end] of [file] holding [text] (IntelliJ's Ctrl+Alt+V). */
    suspend fun introduceCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>): KotlinIntroduceCandidates

    /** The expression at [range] introduced as a variable declared in its [scope]th place, as [options] say. */
    suspend fun introduceVariable(
        file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, sourceDirectory: String?, open: List<OpenText>,
    ): KotlinIntroducedVariable

    /** How the variable [introduced] is written with its type the other way round from [options]'; null where that changes nothing. */
    suspend fun introducedTypeWriting(
        file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, introduced: KotlinIntroduced,
        sourceDirectory: String?, open: List<OpenText>,
    ): KotlinTypeWriting?

    /** What can be extracted as a function from [start] to [end] of [file] holding [text] (IntelliJ's Ctrl+Alt+M). */
    suspend fun extractCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>): KotlinExtractCandidates

    /** The code at [range] extracted as a function put in its [target]th place. */
    suspend fun extractFunction(file: String, text: String, range: IntRange, target: Int, sourceDirectory: String?, open: List<OpenText>): KotlinExtractedFunction

    /** What inlining at [offset] would inline (IntelliJ's Ctrl+Alt+N); null where there is nothing there to inline. */
    suspend fun inlineOffer(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>): KotlinInlineOffer?

    /** What inlining at [offset] as its offer's [choice] makes. */
    suspend fun inline(file: String, text: String, offset: Int, choice: Int, sourceDirectory: String?, open: List<OpenText>): KotlinInlined

    /** The declarations of the file named [name] holding [text], as File Structure shows them. */
    suspend fun structure(name: String, text: String): List<ditto.ide.StructureNode>
}

/** A file open in an editor, with its text as it stands, unsaved edits included. */
class OpenText(val file: String, val text: String)

/** Colours by line, as [ditto.ide.code.CodeEditor.mark] takes them: `[start, end, key id]` triples, null for none. */
class KotlinLines(val lines: List<IntArray?>)

/** What an analysis gives an editor: its colours, its problems, and the parameters' names and types to draw. */
class KotlinAnalysed(val lines: KotlinLines, val problems: List<KotlinProblem>, val hints: List<KotlinHint>)

/**
 * What is kept of a file's last analysis: its colours without its errors, its hints, and its declarations' usages where
 * they were counted. What the rest of its module changed since is not in it.
 */
class KotlinStored(val lines: KotlinLines, val hints: List<KotlinHint>, val counts: List<KotlinUsageCount>?)

/** A compiler's error or warning: from [start] to [end] of the text analysed, painted with [key] where coloured by keys. */
class KotlinProblem(val start: Int, val end: Int, val error: Boolean, val message: String, val key: HighlightKey?)

/** A parameter's name or a type to draw before [offset] of the text analysed. */
class KotlinHint(val offset: Int, val text: String)

/**
 * [KotlinAnalyses]' calls as messages. A [HighlightKey]'s id is its own runtime's, so keys cross as what they are made
 * of (name, fallback, layers), once each per message, and are made again on the other side.
 */
object KotlinAnalysesCodec : ServiceCodec<KotlinAnalyses> {
    override val id = "ditto.ide.code.kotlin.KotlinAnalyses"
    override val version = 10

    /** The JVM's implementation, with [classPath] (ditto-ide's jars and theirs). */
    const val IMPLEMENTATION = "ditto.ide.code.kotlin.JvmKotlinAnalyses"

    private const val PREPARE = 0
    private const val COLOUR = 1
    private const val STORED = 2
    private const val BUILD_CHANGED = 3
    private const val BUILD_READ = 4
    private const val FORGET = 5
    private const val DECLARATION_EXTENSIONS = 6
    private const val DEFINITION = 7
    private const val HAS_DEFINITION = 8
    private const val INSPECT = 9
    private const val OCCURRENCES = 10
    private const val USAGE_COUNTS = 11
    private const val USES = 12
    private const val IMPLEMENTATIONS = 13
    private const val PARAMETER_INFO = 14
    private const val COMPLETE = 15
    private const val INTENTIONS = 16
    private const val CHANGE = 17
    private const val INTRODUCE_CANDIDATES = 18
    private const val INTRODUCE_VARIABLE = 19
    private const val INTRODUCED_TYPE_WRITING = 20
    private const val EXTRACT_CANDIDATES = 21
    private const val EXTRACT_FUNCTION = 22
    private const val INLINE_OFFER = 23
    private const val INLINE = 24
    private const val STRUCTURE = 25
    private const val READY = 26
    private const val JAVA_USES = 27

    override fun client(calls: ServiceCalls): KotlinAnalyses = object : KotlinAnalyses {
        override suspend fun prepare(file: String, sourceDirectory: String?) =
            calls.call(PREPARE, { string(file); optional(sourceDirectory) }) { }

        override suspend fun ready(root: String, sourceDirectory: String?) = calls.call(READY, { string(root); optional(sourceDirectory) }) { }

        override suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(COLOUR, { long(document); string(file); string(text); optional(sourceDirectory); open(open) }) { colours() }

        override suspend fun stored(file: String, text: String) = calls.call(STORED, { string(file); string(text) }) {
            if (boolean()) KotlinStored(lines(Keys.read(this)), hints(), if (boolean()) counts() else null) else null
        }

        override suspend fun buildChanged(document: Long) = calls.call(BUILD_CHANGED, { long(document) }) { boolean() }

        override suspend fun buildRead(revision: Long) = calls.call(BUILD_READ, { long(revision) }) { long() }

        override suspend fun forget(document: Long) = calls.call(FORGET, { long(document) }) { }

        override suspend fun declarationExtensions() = calls.call(DECLARATION_EXTENSIONS, { }) { list { string() } }

        override suspend fun definition(document: Long, file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(DEFINITION, { long(document); string(file); string(text); int(offset); optional(sourceDirectory); open(open) }) {
                if (boolean()) KotlinLocation(string(), int()) else null
            }

        override suspend fun hasDefinition(document: Long, file: String, text: String, offset: Int) =
            calls.call(HAS_DEFINITION, { long(document); string(file); string(text); int(offset) }) { boolean() }

        override suspend fun inspect(document: Long, file: String, text: String, start: Int, end: Int, asked: Boolean, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(INSPECT, { long(document); string(file); string(text); int(start); int(end); boolean(asked); optional(sourceDirectory); open(open) }) {
                if (boolean()) Inspection(optional(), optional(), optional(), optional()) else null
            }

        override suspend fun occurrences(document: Long, text: String, offset: Int) =
            calls.call(OCCURRENCES, { long(document); string(text); int(offset) }) { if (boolean()) list { KotlinOccurrence(int(), int(), boolean()) } else null }

        override suspend fun usageCounts(file: String, text: String, sourceDirectory: String?, open: List<OpenText>, within: IntRange?, quick: Boolean) =
            calls.call(USAGE_COUNTS, { string(file); string(text); optional(sourceDirectory); open(open); boolean(within != null); if (within != null) range(within); boolean(quick) }) {
                if (boolean()) counts() else null
            }

        override suspend fun uses(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>, exact: Boolean, conventions: Boolean) =
            calls.call(USES, { string(file); string(text); int(offset); optional(sourceDirectory); open(open); boolean(exact); boolean(conventions) }) { uses() }

        override suspend fun javaUses(file: String, packageName: String, className: String, member: String?, arity: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(JAVA_USES, { string(file); string(packageName); string(className); optional(member); int(arity); optional(sourceDirectory); open(open) }) { uses() }

        override suspend fun implementations(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(IMPLEMENTATIONS, { string(file); string(text); int(offset); optional(sourceDirectory); open(open) }) { uses() }

        override suspend fun parameterInfo(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(PARAMETER_INFO, { string(file); string(text); int(offset); optional(sourceDirectory); open(open) }) { parameterInfo() }

        override suspend fun complete(file: String, text: String, wordStart: Int, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(COMPLETE, { string(file); string(text); int(wordStart); int(offset); optional(sourceDirectory); open(open) }) {
                list { KotlinOffer(string(), KotlinSymbolKind.entries[int()], string(), string(), int(), list { KotlinEdit(int(), int(), string()) }) }
            }

        override suspend fun intentions(document: Long, text: String, offset: Int, file: String?, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(INTENTIONS, { long(document); string(text); int(offset); optional(file); optional(sourceDirectory); open(open) }) {
                if (boolean()) list { action() } else null
            }

        override suspend fun change(action: Long) = calls.call(CHANGE, { long(action) }) { if (boolean()) change() else null }

        override suspend fun introduceCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(INTRODUCE_CANDIDATES, { string(file); string(text); int(start); int(end); optional(sourceDirectory); open(open) }) {
                KotlinIntroduceCandidates(
                    list {
                        KotlinIntroduceCandidate(range(), string(), list { KotlinIntroduceScope(range(), string(), ranges(), if (boolean()) list { string() } else null) })
                    },
                    optional(),
                )
            }

        override suspend fun introduceVariable(
            file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, sourceDirectory: String?, open: List<OpenText>,
        ) = calls.call(INTRODUCE_VARIABLE, { string(file); string(text); range(range); int(scope); options(options); optional(sourceDirectory); open(open) }) {
            KotlinIntroducedVariable(if (boolean()) introduced() else null, optional(), if (boolean()) Place(int(), int()) else null)
        }

        override suspend fun introducedTypeWriting(
            file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, introduced: KotlinIntroduced,
            sourceDirectory: String?, open: List<OpenText>,
        ) = calls.call(INTRODUCED_TYPE_WRITING, {
            string(file); string(text); range(range); int(scope); options(options); introduced(introduced); optional(sourceDirectory); open(open)
        }) { typeWriting() }

        override suspend fun extractCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(EXTRACT_CANDIDATES, { string(file); string(text); int(start); int(end); optional(sourceDirectory); open(open) }) {
                KotlinExtractCandidates(list { KotlinExtractCandidate(range(), string(), list { string() }) }, optional())
            }

        override suspend fun extractFunction(file: String, text: String, range: IntRange, target: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(EXTRACT_FUNCTION, { string(file); string(text); range(range); int(target); optional(sourceDirectory); open(open) }) {
                val extracted = if (boolean()) KotlinExtracted(change(), range(), ranges(), int(), string(), list { string() }, list { string() }) else null
                KotlinExtractedFunction(extracted, optional(), list { string() })
            }

        override suspend fun inlineOffer(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(INLINE_OFFER, { string(file); string(text); int(offset); optional(sourceDirectory); open(open) }) {
                if (boolean()) KotlinInlineOffer(string(), list { string() }, list { ranges() }, optional()) else null
            }

        override suspend fun inline(file: String, text: String, offset: Int, choice: Int, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(INLINE, { string(file); string(text); int(offset); int(choice); optional(sourceDirectory); open(open) }) {
                KotlinInlined(string(), list { string() to (string() to list { KotlinEdit(int(), int(), string()) }) }.toMap(), optional(), optional())
            }

        override suspend fun structure(name: String, text: String) = calls.call(STRUCTURE, { string(name); string(text) }) { list { node() } }
    }

    override suspend fun dispatch(service: KotlinAnalyses, method: Int, request: MessageReader, reply: MessageWriter) = when (method) {
        PREPARE -> service.prepare(request.string(), request.optional())
        READY -> service.ready(request.string(), request.optional())
        COLOUR -> reply.colours(service.colour(request.long(), request.string(), request.string(), request.optional(), request.open()))
        STORED -> {
            val stored = service.stored(request.string(), request.string())
            reply.boolean(stored != null)
            if (stored != null) {
                val keys = Keys()
                stored.lines.lines.forEach { keys.addLine(it) }
                keys.write(reply)
                reply.lines(stored.lines, keys)
                reply.hints(stored.hints)
                val counts = stored.counts
                reply.boolean(counts != null)
                if (counts != null) reply.counts(counts)
            }
            Unit
        }
        BUILD_CHANGED -> reply.boolean(service.buildChanged(request.long()))
        BUILD_READ -> reply.long(service.buildRead(request.long()))
        FORGET -> service.forget(request.long())
        DECLARATION_EXTENSIONS -> reply.list(service.declarationExtensions()) { string(it) }
        DEFINITION -> {
            val found = service.definition(request.long(), request.string(), request.string(), request.int(), request.optional(), request.open())
            reply.boolean(found != null)
            if (found != null) { reply.string(found.file); reply.int(found.offset) }
            Unit
        }
        HAS_DEFINITION -> reply.boolean(service.hasDefinition(request.long(), request.string(), request.string(), request.int()))
        INSPECT -> {
            val found = service.inspect(request.long(), request.string(), request.string(), request.int(), request.int(), request.boolean(), request.optional(), request.open())
            reply.boolean(found != null)
            if (found != null) { reply.optional(found.type); reply.optional(found.declaration); reply.optional(found.place); reply.optional(found.documentation) }
            Unit
        }
        OCCURRENCES -> {
            val found = service.occurrences(request.long(), request.string(), request.int())
            reply.boolean(found != null)
            if (found != null) reply.list(found) { int(it.start); int(it.end); boolean(it.write) }
            Unit
        }
        USAGE_COUNTS -> {
            val counted = service.usageCounts(request.string(), request.string(), request.optional(), request.open(), if (request.boolean()) request.range() else null, request.boolean())
            reply.boolean(counted != null)
            if (counted != null) reply.counts(counted)
            Unit
        }
        USES -> reply.uses(service.uses(request.string(), request.string(), request.int(), request.optional(), request.open(), request.boolean(), request.boolean()))
        JAVA_USES -> reply.uses(service.javaUses(request.string(), request.string(), request.string(), request.optional(), request.int(), request.optional(), request.open()))
        IMPLEMENTATIONS -> reply.uses(service.implementations(request.string(), request.string(), request.int(), request.optional(), request.open()))
        PARAMETER_INFO -> reply.parameterInfo(service.parameterInfo(request.string(), request.string(), request.int(), request.optional(), request.open()))
        COMPLETE -> reply.list(service.complete(request.string(), request.string(), request.int(), request.int(), request.optional(), request.open())) { offer ->
            string(offer.text); int(offer.kind.ordinal); string(offer.detail); string(offer.insert); int(offer.caretAt)
            list(offer.imports) { int(it.start); int(it.end); string(it.text) }
        }
        INTENTIONS -> {
            val actions = service.intentions(request.long(), request.string(), request.int(), request.optional(), request.optional(), request.open())
            reply.boolean(actions != null)
            if (actions != null) reply.list(actions) { action(it) }
            Unit
        }
        CHANGE -> {
            val change = service.change(request.long())
            reply.boolean(change != null)
            if (change != null) reply.change(change)
            Unit
        }
        INTRODUCE_CANDIDATES -> {
            val found = service.introduceCandidates(request.string(), request.string(), request.int(), request.int(), request.optional(), request.open())
            reply.list(found.candidates) { candidate ->
                range(candidate.range)
                string(candidate.label)
                list(candidate.scopes) { scope ->
                    range(scope.ranges)
                    string(scope.label)
                    ranges(scope.occurrences)
                    val destructuring = scope.destructuring
                    boolean(destructuring != null)
                    if (destructuring != null) list(destructuring) { string(it) }
                }
            }
            reply.optional(found.why)
        }
        INTRODUCE_VARIABLE -> {
            val made = service.introduceVariable(request.string(), request.string(), request.range(), request.int(), request.options(), request.optional(), request.open())
            val introduced = made.introduced
            reply.boolean(introduced != null)
            if (introduced != null) reply.introduced(introduced)
            reply.optional(made.why)
            val caret = made.caret
            reply.boolean(caret != null)
            if (caret != null) { reply.int(caret.line); reply.int(caret.column) }
            Unit
        }
        INTRODUCED_TYPE_WRITING -> reply.typeWriting(
            service.introducedTypeWriting(
                request.string(), request.string(), request.range(), request.int(), request.options(), request.introduced(), request.optional(), request.open(),
            ),
        )
        EXTRACT_CANDIDATES -> {
            val found = service.extractCandidates(request.string(), request.string(), request.int(), request.int(), request.optional(), request.open())
            reply.list(found.candidates) { candidate -> range(candidate.range); string(candidate.label); list(candidate.targets) { string(it) } }
            reply.optional(found.why)
        }
        EXTRACT_FUNCTION -> {
            val made = service.extractFunction(request.string(), request.string(), request.range(), request.int(), request.optional(), request.open())
            val extracted = made.extracted
            reply.boolean(extracted != null)
            if (extracted != null) {
                reply.change(extracted.change)
                reply.range(extracted.declared)
                reply.ranges(extracted.calls)
                reply.int(extracted.caret)
                reply.string(extracted.name)
                reply.list(extracted.suggestions) { string(it) }
                reply.list(extracted.conflicts) { string(it) }
            }
            reply.optional(made.why)
            reply.list(made.conflicts) { string(it) }
        }
        INLINE_OFFER -> {
            val offer = service.inlineOffer(request.string(), request.string(), request.int(), request.optional(), request.open())
            reply.boolean(offer != null)
            if (offer != null) {
                reply.string(offer.title)
                reply.list(offer.choices) { string(it) }
                reply.list(offer.marks) { ranges(it) }
                reply.optional(offer.why)
            }
            Unit
        }
        INLINE -> {
            val made = service.inline(request.string(), request.string(), request.int(), request.int(), request.optional(), request.open())
            reply.string(made.title)
            reply.list(made.files.entries.toList()) { (file, change) ->
                string(file)
                string(change.first)
                list(change.second) { int(it.start); int(it.end); string(it.text) }
            }
            reply.optional(made.why)
            reply.optional(made.conflict)
        }
        STRUCTURE -> reply.list(service.structure(request.string(), request.string())) { node(it) }
        else -> error("$id has no call $method")
    }

    private fun MessageWriter.optional(text: String?) {
        boolean(text != null)
        if (text != null) string(text)
    }

    private fun MessageReader.optional(): String? = if (boolean()) string() else null

    private fun MessageWriter.uses(uses: KotlinUses?) {
        boolean(uses != null)
        if (uses == null) return
        string(uses.name)
        list(uses.byFile.entries.toList()) { (file, ranges) -> string(file); list(ranges) { int(it.first); int(it.last) } }
        list(uses.declared.entries.toList()) { (file, starts) -> string(file); list(starts.toList()) { int(it) } }
        list(uses.texts.entries.toList()) { (file, text) -> string(file); string(text) }
    }

    private fun MessageReader.uses(): KotlinUses? {
        if (!boolean()) return null
        val name = string()
        val byFile = list { string() to list { int()..int() } }.toMap()
        val declared = list { string() to list { int() }.toSet() }.toMap()
        val texts = list { string() to string() }.toMap()
        return KotlinUses(name, byFile, declared, texts)
    }

    private fun MessageWriter.parameterInfo(info: ditto.ide.ParameterInfo?) {
        boolean(info != null)
        if (info == null) return
        int(info.chosen)
        list(info.signatures) { signature ->
            string(signature.text)
            list(signature.parameters) { int(it.first); int(it.last) }
            int(signature.active)
        }
    }

    private fun MessageReader.parameterInfo(): ditto.ide.ParameterInfo? {
        if (!boolean()) return null
        val chosen = int()
        val signatures = list { ditto.ide.ParameterInfo.Signature(string(), list { int()..int() }, int()) }
        return ditto.ide.ParameterInfo(signatures, chosen)
    }

    private fun MessageWriter.action(action: KotlinAction) {
        long(action.id)
        string(action.text)
        int(action.kind.ordinal)
        val choice = action.choice
        boolean(choice != null)
        if (choice != null) {
            string(choice.title)
            list(choice.actions) { action(it) }
        }
    }

    private fun MessageReader.action(): KotlinAction {
        val id = long()
        val text = string()
        val kind = KotlinActionKind.entries[int()]
        val choice = if (boolean()) KotlinActionChoice(string(), list { action() }) else null
        return KotlinAction(id, text, kind, choice)
    }

    private fun MessageWriter.change(change: KotlinChange) {
        list(change.edits) { int(it.start); int(it.end); string(it.text) }
        for (value in listOf(change.caret, change.anchor, change.end)) {
            boolean(value != null)
            if (value != null) int(value)
        }
    }

    private fun MessageReader.change(): KotlinChange {
        val edits = list { KotlinEdit(int(), int(), string()) }
        val (caret, anchor, end) = List(3) { if (boolean()) int() else null }
        return KotlinChange(edits, caret, anchor, end)
    }

    private fun MessageWriter.range(range: IntRange) { int(range.first); int(range.last) }

    private fun MessageReader.range(): IntRange = int()..int()

    private fun MessageWriter.ranges(ranges: List<IntRange>) = list(ranges) { range(it) }

    private fun MessageReader.ranges(): List<IntRange> = list { range() }

    private fun MessageWriter.options(options: KotlinIntroduceOptions) {
        boolean(options.all); boolean(options.isVar); boolean(options.explicitType); boolean(options.destructure)
    }

    private fun MessageReader.options() = KotlinIntroduceOptions(boolean(), boolean(), boolean(), boolean())

    private fun MessageWriter.introduced(introduced: KotlinIntroduced) {
        change(introduced.change)
        range(introduced.declared)
        ranges(introduced.uses)
        int(introduced.caret)
        list(introduced.names) { string(it) }
        list(introduced.suggestions) { string(it) }
    }

    private fun MessageReader.introduced() = KotlinIntroduced(change(), range(), ranges(), int(), list { string() }, list { string() })

    private fun MessageWriter.typeWriting(writing: KotlinTypeWriting?) {
        boolean(writing != null)
        if (writing == null) return
        boolean(writing.written)
        for (shift in listOf(writing.before, writing.after)) {
            boolean(shift != null)
            if (shift != null) { int(shift.start); int(shift.end); string(shift.old); string(shift.text) }
        }
        typeWriting(writing.back)
    }

    private fun MessageReader.typeWriting(): KotlinTypeWriting? {
        if (!boolean()) return null
        val written = boolean()
        val (before, after) = List(2) { if (boolean()) KotlinShift(int(), int(), string(), string()) else null }
        return KotlinTypeWriting(written, before, after, typeWriting())
    }

    private fun MessageWriter.place(place: Place) { int(place.line); int(place.column) }

    private fun MessageReader.place() = Place(int(), int())

    private fun MessageWriter.node(node: ditto.ide.StructureNode) {
        string(node.name)
        optional(node.detail)
        string(node.mark)
        long(node.tint.value.toLong())
        place(node.at)
        place(node.start)
        place(node.end)
        list(node.children) { node(it) }
    }

    private fun MessageReader.node(): ditto.ide.StructureNode =
        ditto.ide.StructureNode(string(), optional(), string(), Color(long().toULong()), place(), place(), place(), list { node() })

    private fun MessageWriter.open(open: List<OpenText>) = list(open) { string(it.file); string(it.text) }

    private fun MessageReader.open(): List<OpenText> = list { OpenText(string(), string()) }

    private fun MessageWriter.colours(colours: KotlinAnalysed) {
        val keys = Keys()
        colours.lines.lines.forEach { keys.addLine(it) }
        colours.problems.forEach { problem -> problem.key?.let(keys::add) }
        keys.write(this)
        lines(colours.lines, keys)
        list(colours.problems) { problem ->
            int(problem.start)
            int(problem.end)
            boolean(problem.error)
            string(problem.message)
            int(problem.key?.let(keys::indexOf) ?: -1)
        }
        hints(colours.hints)
    }

    private fun MessageWriter.hints(hints: List<KotlinHint>) = list(hints) { int(it.offset); string(it.text) }

    private fun MessageReader.hints(): List<KotlinHint> = list { KotlinHint(int(), string()) }

    private fun MessageWriter.counts(counts: List<KotlinUsageCount>) = list(counts) { int(it.start); int(it.name); int(it.count) }

    private fun MessageReader.counts(): List<KotlinUsageCount> = list { KotlinUsageCount(int(), int(), int()) }

    private fun MessageReader.colours(): KotlinAnalysed {
        val keys = Keys.read(this)
        val lines = lines(keys)
        val problems = list { KotlinProblem(int(), int(), boolean(), string(), int().let { if (it < 0) null else keys[it] }) }
        return KotlinAnalysed(lines, problems, hints())
    }

    /** Lines whose key ids are written as indices in [keys]. */
    private fun MessageWriter.lines(lines: KotlinLines, keys: Keys) = list(lines.lines) { line ->
        boolean(line != null)
        if (line != null) list(line.indices.toList()) { i -> int(if (i % 3 == 2) keys.indexOf(HighlightKey.byId(line[i])) else line[i]) }
    }

    private fun MessageReader.lines(keys: List<HighlightKey>): KotlinLines = KotlinLines(
        list {
            if (!boolean()) null
            else {
                val values = list { int() }
                IntArray(values.size) { i -> if (i % 3 == 2) keys[values[i]].id else values[i] }
            }
        },
    )

    /** The keys a message names, each after the keys it is made of (its fallback, its layers), so each is made in order. */
    private class Keys {
        private val order = ArrayList<HighlightKey>()
        private val index = HashMap<HighlightKey, Int>()

        fun addLine(line: IntArray?) {
            if (line == null) return
            var i = 2
            while (i < line.size) {
                add(HighlightKey.byId(line[i]))
                i += 3
            }
        }

        fun add(key: HighlightKey) {
            if (key in index) return
            key.fallback?.let(::add)
            key.layers?.forEach(::add)
            index[key] = order.size
            order += key
        }

        fun indexOf(key: HighlightKey): Int = index.getValue(key)

        fun write(writer: MessageWriter) = writer.list(order) { key ->
            val layers = key.layers
            string(key.name)
            int(if (layers == null) 0 else if (key.stacked) 2 else 1)
            if (layers != null) list(layers) { int(indexOf(it)) }
            else int(key.fallback?.let(::indexOf) ?: -1)
        }

        companion object {
            /** The keys a message names, made here in its order. */
            fun read(reader: MessageReader): List<HighlightKey> {
                val made = ArrayList<HighlightKey>()
                reader.list {
                    val name = string()
                    made += when (int()) {
                        0 -> int().let { fallback -> HighlightKey.of(name, if (fallback < 0) null else made[fallback]) }
                        1 -> list { made[int()] }.let { HighlightKey.layered(*it.toTypedArray()) }
                        else -> list { made[int()] }.let { HighlightKey.stacked(*it.toTypedArray()) }
                    }
                }
                return made
            }
        }
    }
}
