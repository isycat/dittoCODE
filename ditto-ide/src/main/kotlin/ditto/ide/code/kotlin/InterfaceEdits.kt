package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.impl.source.tree.LeafPsiElement
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * The edits the interface editor makes to interface code, which is Kotlin: each the smallest change of the text that
 * does it, worked out on the syntax tree, so the formatting, the comments and the code round it stay as they were
 * written, and what it writes reads as if typed by hand.
 */
object InterfaceEdits {
    /** The [change] to make, and where the call it wrote stands in the text once made: [length] characters from [at]. */
    class Written(val change: KotlinIntentions.Change, val at: Int, val length: Int)

    /**
     * Writes [call], a call of a composable function, into [text] (the file [name]) beside the call written as the
     * [length] characters from [start]: inside it, after what it holds, where it takes content in braces, and else
     * after it. With no call given ([start] below 0), at the end of the file's first composable function. [imports]
     * are the full names [call] needs, imported where the file does not have them already.
     *
     * A branch or a loop written without braces is given them to hold both calls. Null where a call cannot be put
     * there: no such call is found, or it is the whole of a function written as one expression.
     *
     * [call] may declare, on lines before the call itself, what the call keeps from one frame to the next, as a
     * field's text (`var text by remember { mutableStateOf("") }`). Those lines are written with it, and what they
     * declare is given another name (`text2`) where the function written into has the name already. [Written.at]
     * is where the call itself stands, after them.
     */
    fun insert(name: String, text: String, start: Int, length: Int, call: String, imports: List<String>): Written? {
        val typed = read(call)
        return KotlinParsing.parse(name, text) { file -> insert(file, text, start, length, typed(typed, namesAt(file, start, length)), imports, null) }
    }

    /** The name of the function [call] calls, as a palette gives it: that of the call itself, after the lines that declare what it keeps. */
    fun called(call: String): String = read(call).let { call.substring(it.at, it.at + it.length) }.substringBefore('(').substringBefore(' ')

    /** A parameter that takes content, [name], and whether it is the function's [last], which is given in braces after the call. */
    class Slot(val name: String, val last: Boolean)

    /**
     * Writes [call] into the content the call written as the [length] characters from [start] gives its parameter
     * [slot], after what that holds: in the braces after the call for the last parameter, or in those given it by
     * name. Where the call gives it none yet, it is given braces holding [call]: after the call for the last
     * parameter, and by name in its parentheses for another.
     */
    fun insertInto(name: String, text: String, start: Int, length: Int, slot: Slot, call: String, imports: List<String>): Written? {
        val typed = read(call)
        return KotlinParsing.parse(name, text) { file -> insert(file, text, start, length, typed(typed, namesAt(file, start, length)), imports, slot) }
    }

    /** Where a call goes by another: on the line before it, on the line after it, or inside it, after what it holds. */
    enum class Place { BEFORE, AFTER, INSIDE }

    /**
     * Writes [call] on a line of its own [before] the call written as the [length] characters from [start], above
     * the comments that are that call's own, or on the line after it, whatever it holds: among what holds that call,
     * at its indent. As [insert] otherwise, and null where that call is no statement with a line to write beside.
     */
    fun insertBeside(name: String, text: String, start: Int, length: Int, before: Boolean, call: String, imports: List<String>): Written? {
        if (start < 0) return null
        val typed = read(call)
        return KotlinParsing.parse(name, text) { file ->
            insert(file, text, start, length, typed(typed, namesAt(file, start, length)), imports, null, if (before) Place.BEFORE else Place.AFTER)
        }
    }

    /**
     * Takes the call written as the [length] characters from [start] out of [text], with all it holds: its lines
     * whole, with the comments written straight above it, and an empty line it leaves doubled or against a brace.
     * One of several on a line goes with what parted it from the next. [Written.at] is where it stood.
     *
     * Null where it is not a statement of its own between braces: the one thing a branch or a loop written without
     * braces does, a value given to something, or the whole of a function written as one expression.
     */
    fun remove(name: String, text: String, start: Int, length: Int): Written? = KotlinParsing.parse(name, text) { file ->
        val run = runAt(file, start, length) ?: return@parse null
        val taken = taken(file, text, run.first, run.last) ?: return@parse null
        Written(KotlinIntentions.Change(listOf(taken), taken.start), taken.start, 0)
    }

    /** Writes the call again after itself, with all it holds, as it is written; [Written.at] is the new one. Null as [remove]'s. */
    fun duplicate(name: String, text: String, start: Int, length: Int): Written? = KotlinParsing.parse(name, text) { file ->
        val run = runAt(file, start, length)?.takeIf { it.first.parent is KtBlockExpression } ?: return@parse null
        insert(file, text, start, length, written(file, text, run.first, run.last, comments = false), emptyList(), null, Place.AFTER, beside = run.last)
    }

    /**
     * How many statements the [length] characters from [start] are, where they are several written one after
     * another between the same braces, from the first's beginning to the last's end: what [remove], [duplicate],
     * [move] and [wrap] then take together, as they take one call. Null where they are not that.
     */
    fun statements(name: String, text: String, start: Int, length: Int): Int? = KotlinParsing.parse(name, text) { file ->
        val run = runAt(file, start, length)?.takeIf { !it.single } ?: return@parse null
        val all = (run.first.parent as KtBlockExpression).statements
        all.indexOf(run.last) - all.indexOf(run.first) + 1
    }

    /**
     * How long, from [start], [count] statements written one after another between the same braces are, where one
     * begins at [start]: from its beginning to the last's end. What [statements] counted is found again by it after
     * a change moved it or wrote it again. Null where no statement begins there, or fewer follow it.
     */
    fun through(name: String, text: String, start: Int, count: Int): Int? = KotlinParsing.parse(name, text) { file ->
        var element: PsiElement? = file.findElementAt(start)
        while (element != null && element !is KtFile && element.textRange.startOffset == start) {
            val all = (element.parent as? KtBlockExpression)?.statements
            val index = all?.indexOf(element) ?: -1
            if (all != null && index >= 0) return@parse all.getOrNull(index + count - 1)?.let { it.textRange.endOffset - start }
            element = element.parent
        }
        null
    }

    /**
     * Moves the call written as the [length] characters from [start], with all it holds and the comments straight
     * above it, to stand by the call written as the [toLength] characters from [toStart] of the same text: [place]d
     * before it, after it, or inside it after what it holds, in its braces, or in those of its parameter [slot]
     * (given braces where the call has none yet). Its lines are indented as its new place is; what a string of
     * several lines holds is left as written. [Written.at] is where it stands then.
     *
     * Null where it cannot be moved so: it is no statement of its own (as [remove]'s), the other call is inside it,
     * it stands there already, or the other call takes nothing in braces and no [slot] is named.
     */
    fun move(name: String, text: String, start: Int, length: Int, toStart: Int, toLength: Int, place: Place, slot: Slot? = null): Written? =
        KotlinParsing.parse(name, text) { file ->
            val moved = runAt(file, start, length)?.takeIf { it.first.parent is KtBlockExpression } ?: return@parse null
            val target = callAt(file, toStart, toLength) ?: return@parse null
            if (target.textRange.startOffset >= moved.from && target.textRange.endOffset <= moved.to) return@parse null
            if (place == Place.INSIDE) {
                if (slot == null && target.lambdaArguments.isEmpty()) return@parse null
            } else if (target.parent === moved.first.parent) {
                val statements = (moved.first.parent as KtBlockExpression).statements
                val from = statements.indexOf(moved.first)
                val through = statements.indexOf(moved.last)
                val to = statements.indexOf(target)
                if (to == if (place == Place.BEFORE) through + 1 else from - 1) return@parse null
                // Among the statements of its own braces: each place takes the text of the one that stands there after.
                if (moved.single) reordered(text, statements, from, if (to > from) (if (place == Place.BEFORE) to - 1 else to) else if (place == Place.BEFORE) to else to + 1)?.let { return@parse it }
            }
            val taken = taken(file, text, moved.first, moved.last) ?: return@parse null
            insert(file, text, toStart, toLength, written(file, text, moved.first, moved.last, comments = true), emptyList(), slot, place, taken)
        }

    /**
     * Puts the call written as the [length] characters from [start] inside a call of [container] (`Box`, `Row`,
     * `Column`), which stands where it stood and holds it, a line further in; on one line where it stood among
     * others on a line. [imports] are the full names [container] needs. [Written.at] is the container's call.
     * Null where the call is not a statement: a value given to something.
     */
    fun wrap(name: String, text: String, start: Int, length: Int, container: String, imports: List<String>): Written? = KotlinParsing.parse(name, text) { file ->
        val run = runAt(file, start, length)?.takeIf { it.first.parent is KtBlockExpression || it.first.parent is KtContainerNodeForControlStructureBody } ?: return@parse null
        val from = run.from
        val to = run.to
        val ownLine = text.substring(lineStart(text, from), from).isBlank() && restOfLineIsFree(file, to, lineEnd(text, to))
        val outer = indentAt(text, from)
        val inside = if (ownLine) "$container {\n$outer$INDENT${reindented(file, text, from, to, outer, outer + INDENT)}\n$outer}" else "$container { ${text.substring(from, to)} }"
        if (!ownLine && '\n' in inside) return@parse null
        val imported = KotlinIntentions.importEdits(file, KotlinIntentions.wantedImports(file, imports))
        val at = from + imported.sumOf { it.text.length - (it.end - it.start) }
        Written(KotlinIntentions.Change(imported + KotlinIntentions.Edit(from, to, inside), at + inside.length), at, inside.length)
    }

    /**
     * What is written into the code, once it is known how far in its lines stand ([indent]): [text], whose further
     * lines begin with [indent], and where in it the call to leave chosen stands, [length] characters from [at].
     */
    private class Piece(val text: String, val at: Int, val length: Int)

    /** The lists whose braces hold items (`item { … }`, `items(…) { … }`) and not elements: Compose's lazy ones. */
    private val LAZY_LISTS = setOf("LazyColumn", "LazyRow")

    /**
     * A palette's code, read: its [text], the call itself the [length] characters from [at] of it, which is its last
     * statement, and the [names] the statements before that declare for the call, each with every place in [text]
     * it is written.
     */
    private class Typed(val text: String, val at: Int, val length: Int, val names: List<Pair<String, List<Int>>>)

    private const val TYPED_INTO = "fun typed() {\n"

    private fun read(call: String): Typed = KotlinParsing.parse("Typed.kt", "$TYPED_INTO$call\n}") { file ->
        val statements = file.collectDescendantsOfType<KtNamedFunction>().firstOrNull()?.bodyBlockExpression?.statements.orEmpty()
        val last = statements.lastOrNull() ?: return@parse Typed(call, 0, call.length, emptyList())
        val names = statements.dropLast(1).filterIsInstance<KtProperty>().mapNotNull { it.name }.distinct().map { name ->
            name to file.collectDescendantsOfType<LeafPsiElement> { it.elementType == KtTokens.IDENTIFIER && it.text == name }.map { it.textRange.startOffset - TYPED_INTO.length }
        }
        Typed(call, last.textRange.startOffset - TYPED_INTO.length, last.textRange.length, names)
    }

    /**
     * The names written in the function that holds the call written as the [length] characters from [start] of
     * [file], the outermost such function; in the file's first composable function with no call given; in the whole
     * file where neither is found.
     */
    private fun namesAt(file: KtFile, start: Int, length: Int): Set<String> {
        var within: PsiElement = file
        if (start < 0) {
            file.collectDescendantsOfType<KtNamedFunction> { it.hasBlockBody() && it.annotationEntries.any { a -> a.shortName?.asString() == "Composable" } }.firstOrNull()?.let { within = it }
        } else {
            var element: PsiElement? = callAt(file, start, length)
            while (element != null && element !is KtFile) {
                if (element is KtNamedFunction) within = element
                element = element.parent
            }
        }
        return within.collectDescendantsOfType<LeafPsiElement> { it.elementType == KtTokens.IDENTIFIER }.mapTo(HashSet()) { it.text }
    }

    /**
     * [call] as it is written where [taken] names are written already: what it declares under one of them is named
     * with the first number after it that is free (`text2`), wherever [call] writes it; its further lines at its
     * first line's indent, and the call itself the one left chosen.
     */
    private fun typed(call: Typed, taken: Set<String>): (String) -> Piece {
        // Each place to write another name, the last first, so that the places before it stay where they are.
        val renamed = call.names.filter { it.first in taken }.flatMap { (name, places) ->
            val free = generateSequence(2) { it + 1 }.map { "$name$it" }.first { it !in taken && call.names.none { other -> other.first == it } }
            places.map { Triple(it, name, free) }
        }.sortedByDescending { it.first }
        var text = call.text
        var at = call.at
        var length = call.length
        for ((place, name, free) in renamed) {
            text = text.replaceRange(place, place + name.length, free)
            if (place < at) at += free.length - name.length else if (place < at + length) length += free.length - name.length
        }
        return { indent ->
            val before = text.substring(0, at).replace("\n", "\n" + indent)
            val itself = text.substring(at, at + length).replace("\n", "\n" + indent)
            Piece(before + itself + text.substring(at + length).replace("\n", "\n" + indent), before.length, itself.length)
        }
    }

    /**
     * What stands from [first] to [last], one statement or several of the same braces, as it is written in [text],
     * to be written elsewhere; with its [comments] if wanted, where it stands on lines of its own: those straight
     * above it, and the one after it on its last line.
     */
    private fun written(file: KtFile, text: String, first: PsiElement, last: PsiElement, comments: Boolean): (String) -> Piece {
        val from = first.textRange.startOffset
        val to = last.textRange.endOffset
        val old = indentAt(text, from)
        val lines = if (comments) linesOf(file, text, first, last) else null
        // From where the first of the comments straight above it begins, after its line's indent.
        val above = lines?.let { (it.from until from).firstOrNull { at -> !text[at].isWhitespace() } }
        val after = lines?.let { text.substring(to, it.to).trimEnd() }.orEmpty()
        return { indent ->
            val lead = if (above == null) "" else reindented(file, text, above, from, old, indent)
            val body = reindented(file, text, from, to, old, indent)
            Piece(lead + body + after, lead.length, body.length)
        }
    }

    /**
     * [text] from [from] to [to], its lines after the first beginning with [indent] where they began with [old]. A
     * line that begins inside a string of several lines is left as it is: its spaces are the string's.
     */
    private fun reindented(file: KtFile, text: String, from: Int, to: Int, old: String, indent: String): String {
        if (old == indent) return text.substring(from, to)
        val out = StringBuilder()
        var at = from
        while (true) {
            val line = text.indexOf('\n', at)
            if (line < 0 || line >= to) {
                out.append(text, at, to)
                return out.toString()
            }
            out.append(text, at, line + 1)
            at = line + 1
            if (inString(file, at)) continue
            var had = 0
            while (had < old.length && at + had < to && text[at + had] == old[had]) had++
            at += had
            if (at < to && text[at] != '\n') out.append(indent)
        }
    }

    /** Whether [offset] is inside a string: after its opening quotes and before its closing ones. */
    private fun inString(file: KtFile, offset: Int): Boolean {
        var element: PsiElement? = file.findElementAt(offset)
        while (element != null && element !is KtFile) {
            if (element is org.jetbrains.kotlin.psi.KtStringTemplateExpression) return element.textRange.startOffset < offset
            element = element.parent
        }
        return false
    }

    /** The whole lines a statement takes: from the start of the first, of the comments straight above it, to the end of its last, before the line's break. */
    private class Lines(val from: Int, val to: Int)

    /**
     * The lines [statement] takes, or those from it to [last] of the same braces, where they stand on lines of
     * their own: nothing before the first but space, nothing after the last but a comment.
     */
    private fun linesOf(file: KtFile, text: String, statement: PsiElement, last: PsiElement = statement): Lines? {
        val begins = statement.textRange.startOffset
        var from = lineStart(text, begins)
        if (text.substring(from, begins).isNotBlank()) return null
        val to = lineEnd(text, last.textRange.endOffset)
        if (!restOfLineIsFree(file, last.textRange.endOffset, to)) return null
        // The comments on the lines straight above it are its own.
        var before: PsiElement? = statement.prevSibling
        while (before is PsiWhiteSpace && before.text.count { it == '\n' } == 1) {
            val comment = before.prevSibling as? PsiComment ?: break
            val line = lineStart(text, comment.textRange.startOffset)
            if (text.substring(line, comment.textRange.startOffset).isNotBlank()) break
            from = line
            before = comment.prevSibling
        }
        return Lines(from, to)
    }

    /**
     * The edit that takes [statement], one of those between braces, out of [text] (see [remove]), or all from it to
     * [last] of the same braces; null where it is not one, or cannot be told from what stands round it.
     */
    private fun taken(file: KtFile, text: String, statement: PsiElement, last: PsiElement = statement): KotlinIntentions.Edit? {
        val braces = Braces.of(statement.parent as? KtBlockExpression ?: return null) ?: return null
        val lines = linesOf(file, text, statement, last)
        if (lines != null) {
            var from = lines.from
            var to = minOf(lines.to + 1, text.length)
            /** The start of the line before [at], a line's start, where that line is empty; -1 otherwise. */
            fun emptyAbove(at: Int): Int = if (at <= 0) -1 else lineStart(text, at - 1).takeIf { text.substring(it, at - 1).isBlank() } ?: -1
            /** The start of the line after the one at [at], where the one at [at] is empty; -1 otherwise. */
            fun emptyBelow(at: Int): Int = if (at >= text.length) -1 else lineEnd(text, at).takeIf { it < text.length && text.substring(at, it).isBlank() }?.let { it + 1 } ?: -1
            val closes = text.substring(to, lineEnd(text, to)).trimStart().startsWith("}")
            val opens = text.substring(braces.contentStart, from).isBlank()
            if (emptyAbove(from) >= 0 && (emptyBelow(to) >= 0 || closes)) {
                while (emptyAbove(from) >= 0) from = emptyAbove(from)
            } else if (emptyBelow(to) >= 0 && opens) {
                while (emptyBelow(to) >= 0) to = emptyBelow(to)
            }
            return KotlinIntentions.Edit(from, to, "")
        }
        // Among others on a line: with what parts it from the next, or from the one before where it is the last.
        if (text.substring(braces.open, braces.close).contains('\n')) return null
        fun free(from: Int, to: Int) = text.substring(from, to).all { it.isWhitespace() || it == ';' }
        val statements = braces.statements
        val index = statements.indexOf(statement)
        val through = statements.indexOf(last)
        val begins = statement.textRange.startOffset
        val ends = last.textRange.endOffset
        return when {
            index < 0 || through < index -> null
            index == 0 && through == statements.lastIndex -> {
                if (!free(braces.contentStart, begins) || !free(ends, braces.close)) return null
                // Empty braces close up; after a lambda's arrow a space stays.
                KotlinIntentions.Edit(braces.contentStart, braces.close, if (braces.contentStart > braces.open + 1) " " else "")
            }
            through < statements.lastIndex -> statements[through + 1].textRange.startOffset.takeIf { free(ends, it) }?.let { KotlinIntentions.Edit(begins, it, "") }
            else -> statements[index - 1].textRange.endOffset.takeIf { free(it, begins) }?.let { KotlinIntentions.Edit(it, ends, "") }
        }
    }

    /**
     * The statement number [from] of [statements], all of one pair of braces, moved to be number [to] of them: each
     * place from one to the other is given the text of the statement that stands there after, so what parts them
     * stays where it is. For statements written together on one line; null for others, which are moved by their
     * lines, their comments with them.
     */
    private fun reordered(text: String, statements: List<KtExpression>, from: Int, to: Int): Written? {
        if (from < 0 || to !in statements.indices || from == to) return null
        val low = minOf(from, to)
        val high = maxOf(from, to)
        if ('\n' in text.substring(statements[low].textRange.startOffset, statements[high].textRange.endOffset)) return null
        val edits = ArrayList<KotlinIntentions.Edit>()
        var at = 0
        var shift = 0
        for (place in low..high) {
            val stands = statements[place]
            val comes = statements[if (place == to) from else if (from < to) place + 1 else place - 1]
            if (place == to) at = stands.textRange.startOffset + shift
            edits += KotlinIntentions.Edit(stands.textRange.startOffset, stands.textRange.endOffset, comes.text)
            shift += comes.textLength - stands.textLength
        }
        val length = statements[from].textLength
        return Written(KotlinIntentions.Change(edits, at + length), at, length)
    }

    /** What a call gives a parameter as content in braces: [parameter]'s name, null for the braces after the call, and how many statements they [hold]. */
    class Content(val parameter: String?, val holds: Int)

    /** The content in braces the call written as the [length] characters from [start] gives: after it, and by name in its parentheses. */
    fun contents(name: String, text: String, start: Int, length: Int): List<Content>? = KotlinParsing.parse(name, text) { file ->
        callAt(file, start, length)?.let { call ->
            val named = call.valueArgumentList?.arguments.orEmpty().mapNotNull { argument ->
                val lambda = argument.getArgumentExpression() as? org.jetbrains.kotlin.psi.KtLambdaExpression ?: return@mapNotNull null
                argument.getArgumentName()?.asName?.asString()?.let { Content(it, lambda.bodyExpression?.statements.orEmpty().size) }
            }
            named + call.lambdaArguments.mapNotNull { it.getLambdaExpression() }.map { Content(null, it.bodyExpression?.statements.orEmpty().size) }
        }
    }

    /**
     * Writes what [call] gives by the call written as the [length] characters from [start]: [where] it says, inside
     * it where it takes content in braces and else after it for [Place.INSIDE]. [also] is an edit to make with it,
     * which takes out what is being moved: null where the two would change the same text. [beside] is the statement
     * to write before or after, where that is not the call's own: the last of several written again after themselves.
     */
    private fun insert(
        file: KtFile, text: String, start: Int, length: Int, call: (String) -> Piece, imports: List<String>, slot: Slot?,
        where: Place = Place.INSIDE, also: KotlinIntentions.Edit? = null, beside: PsiElement? = null,
    ): Written? {
        val edits = ArrayList<KotlinIntentions.Edit>()
        // The edit that holds the call, and where in its text the call begins.
        var holder: KotlinIntentions.Edit? = null
        var within = 0

        var written = 0

        // What is written: the call, or, among a lazy list's items, an item that holds it.
        var writes = call

        fun put(from: Int, to: Int, before: String, indent: String, after: String) {
            val piece = writes(indent)
            val edit = KotlinIntentions.Edit(from, to, before + piece.text + after)
            holder = edit
            within = before.length + piece.at
            written = piece.length
            edits += edit
        }

        /** After [statement], one of [block]'s, or [before] it; at the end of [block] for null. False where that cannot be written. */
        fun into(block: Braces, statement: PsiElement?, before: Boolean = false): Boolean {
            val statements = block.statements
            val after = statement ?: statements.lastOrNull()
            val outer = indentAt(text, block.open)
            val inner = outer + INDENT
            if (after == null) {
                // Nothing in it yet: on a line of its own between the braces, or before the closing one where comments are.
                if (text.substring(block.contentStart, block.close).isBlank()) {
                    put(block.contentStart, block.close, "\n" + inner, inner, "\n" + outer)
                } else {
                    val line = lineStart(text, block.close)
                    if (line <= block.contentStart || text.substring(line, block.close).isNotBlank()) return false
                    put(line, line, inner, inner, "\n")
                }
                return true
            }
            val ownLine = text.substring(lineStart(text, after.textRange.startOffset), after.textRange.startOffset).isBlank()
            val end = lineEnd(text, after.textRange.endOffset)
            if (ownLine && end <= block.close && restOfLineIsFree(file, after.textRange.endOffset, end)) {
                val indent = indentAt(text, after.textRange.startOffset)
                if (before) {
                    // Above it, and above the comments that are its own.
                    val line = linesOf(file, text, after)?.from ?: lineStart(text, after.textRange.startOffset)
                    if (line <= block.contentStart) return false
                    put(line, line, indent, indent, "\n")
                } else {
                    put(end, end, "\n" + indent, indent, "")
                }
                return true
            }
            // Written on one line: each statement gets a line of its own, and the call the line after its place.
            if (text.substring(block.open, block.close).contains('\n')) return false
            // What stands between them goes: only space and the semicolons that part them may.
            fun free(from: Int, to: Int) = text.substring(from, to).all { it.isWhitespace() || it == ';' }
            var from = block.contentStart
            var pending = false
            for (each in statements) {
                val begins = each.textRange.startOffset
                if (!free(from, begins)) return false
                if (pending || before && each === after) put(from, begins, "\n" + inner, inner, "\n" + inner) else edits += KotlinIntentions.Edit(from, begins, "\n" + inner)
                pending = !before && each === after
                from = each.textRange.endOffset
            }
            if (!free(from, block.close)) return false
            if (pending) put(from, block.close, "\n" + inner, inner, "\n" + outer) else edits += KotlinIntentions.Edit(from, block.close, "\n" + outer)
            return true
        }

        val done: Boolean = if (start < 0) {
            val function = file.collectDescendantsOfType<KtNamedFunction> { it.hasBlockBody() && it.annotationEntries.any { a -> a.shortName?.asString() == "Composable" } }
                .firstOrNull() ?: return null
            into(Braces.of(function.bodyBlockExpression ?: return null) ?: return null, null)
        } else {
            val found = callAt(file, start, length) ?: return null
            val trailing = found.lambdaArguments.lastOrNull()?.getLambdaExpression()?.functionLiteral
            val content = when {
                where != Place.INSIDE -> null
                slot == null || slot.last && trailing != null -> trailing
                else -> found.valueArgumentList?.arguments.orEmpty().firstOrNull { it.getArgumentName()?.asName?.asString() == slot.name }
                    ?.let { (it.getArgumentExpression() as? org.jetbrains.kotlin.psi.KtLambdaExpression)?.functionLiteral ?: return null }
            }
            if (where == Place.INSIDE && slot != null && content == null) {
                // The call gives the parameter nothing yet: braces holding the call, after it or by name.
                val outer = indentAt(text, found.textRange.startOffset)
                val inner = outer + INDENT
                val list = found.valueArgumentList
                when {
                    trailing != null -> return null
                    slot.last -> put(found.textRange.endOffset, found.textRange.endOffset, " {\n$inner", inner, "\n$outer}")
                    list == null -> put(found.textRange.endOffset, found.textRange.endOffset, "(${slot.name} = {\n$inner", inner, "\n$outer})")
                    else -> {
                        val close = list.rightParenthesis?.textRange?.startOffset ?: return null
                        val separator = if (list.arguments.isEmpty()) "" else ", "
                        put(close, close, "$separator${slot.name} = {\n$inner", inner, "\n$outer}")
                    }
                }
                true
            } else if (content != null) {
                // A lazy list's braces hold its items, said one by one, and no element: the call is an item's content.
                if (content === trailing && found.calleeExpression?.text in LAZY_LISTS) {
                    writes = { indent ->
                        val inner = call(indent + INDENT)
                        val head = "item {\n$indent$INDENT"
                        Piece(head + inner.text + "\n$indent}", head.length + inner.at, inner.length)
                    }
                }
                into(Braces.of(content) ?: return null, null)
            } else {
                // The statement the call is, or is part of, and what holds it.
                var statement: PsiElement = beside ?: found
                while (true) {
                    val parent = statement.parent ?: return null
                    if (parent is KtBlockExpression || parent is KtContainerNodeForControlStructureBody) break
                    if (parent !is KtExpression || parent is KtNamedFunction || parent is KtFunctionLiteral) return null
                    statement = parent
                }
                val parent = statement.parent
                val above = where == Place.BEFORE
                if (parent is KtBlockExpression) {
                    into(Braces.of(parent) ?: return null, statement, above)
                } else if (above) {
                    // The one statement of a branch or a loop written without braces: braces round the call and it.
                    val outer = indentAt(text, parent.parent.textRange.startOffset)
                    val inner = outer + INDENT
                    var before = statement.textRange.startOffset
                    while (before > 0 && text[before - 1].isWhitespace()) before--
                    put(before, statement.textRange.startOffset, " {\n$inner", inner, "\n$inner")
                    var next = statement.textRange.endOffset
                    while (next < text.length && text[next].isWhitespace()) next++
                    val followed = text.startsWith(KtTokens.ELSE_KEYWORD.value, next) && !text.getOrElse(next + 4) { ' ' }.isJavaIdentifierPart()
                    edits += if (followed) KotlinIntentions.Edit(statement.textRange.endOffset, next, "\n$outer} ")
                    else KotlinIntentions.Edit(statement.textRange.endOffset, statement.textRange.endOffset, "\n$outer}")
                    true
                } else {
                    // The one statement of a branch or a loop written without braces: braces round it and the call.
                    val outer = indentAt(text, parent.parent.textRange.startOffset)
                    val inner = outer + INDENT
                    var before = statement.textRange.startOffset
                    while (before > 0 && text[before - 1].isWhitespace()) before--
                    edits += KotlinIntentions.Edit(before, statement.textRange.startOffset, " {\n$inner")
                    var next = statement.textRange.endOffset
                    while (next < text.length && text[next].isWhitespace()) next++
                    val followed = text.startsWith(KtTokens.ELSE_KEYWORD.value, next) && !text.getOrElse(next + 4) { ' ' }.isJavaIdentifierPart()
                    if (followed) put(statement.textRange.endOffset, next, "\n$inner", inner, "\n$outer} ")
                    else put(statement.textRange.endOffset, statement.textRange.endOffset, "\n$inner", inner, "\n$outer}")
                    true
                }
            }
        }
        val held = holder
        if (!done || held == null) return null
        if (also != null) {
            if (edits.any { it.start < also.end && also.start < it.end }) return null
            edits += also
        }
        val wanted = KotlinIntentions.wantedImports(file, imports)
        val all = KotlinIntentions.importEdits(file, wanted) + edits
        // Where the call stands once every edit before it is made.
        var at = held.start + within
        for (edit in all) if (edit !== held && edit.end <= held.start) at += edit.text.length - (edit.end - edit.start)
        return Written(KotlinIntentions.Change(all, at + written), at, written)
    }

    /** One thing a call is given in its parentheses: [text], which begins at [offset] of the file, named [name] where the code names it. */
    class Argument(val name: String?, val text: String, val offset: Int)

    /**
     * What the call written as the [length] characters from [start] of [text] is given in its parentheses, in the
     * order written; content given in braces after them is not among them. Null where no call is written there.
     */
    fun arguments(name: String, text: String, start: Int, length: Int): List<Argument>? = KotlinParsing.parse(name, text) { file ->
        callAt(file, start, length)?.let { call ->
            call.valueArgumentList?.arguments.orEmpty().map { given ->
                val value = given.getArgumentExpression()
                Argument(given.getArgumentName()?.asName?.asString(), value?.text.orEmpty(), value?.textRange?.startOffset ?: -1)
            }
        }
    }

    /** Where the name of what that call calls begins in [text]; null where no call is written there. */
    fun calleeAt(name: String, text: String, start: Int, length: Int): Int? = KotlinParsing.parse(name, text) { file ->
        callAt(file, start, length)?.calleeExpression?.textRange?.startOffset
    }

    /**
     * Writes [value] as the call's argument number [index] (from 0, of [arguments]), in place of what it was given;
     * [imports] are the full names [value] needs, imported where the file lacks them.
     */
    fun setArgument(name: String, text: String, start: Int, length: Int, index: Int, value: String, imports: List<String> = emptyList()): Written? = KotlinParsing.parse(name, text) { file ->
        val call = callAt(file, start, length) ?: return@parse null
        val expression = call.valueArgumentList?.arguments?.getOrNull(index)?.getArgumentExpression() ?: return@parse null
        rewritten(call, KotlinIntentions.Edit(expression.textRange.startOffset, expression.textRange.endOffset, value), KotlinIntentions.wantedImports(file, imports))
    }

    /** Gives the call [value] for its parameter [parameter], by name, after what it is given already; [imports] as [setArgument]'s. */
    fun addArgument(
        name: String, text: String, start: Int, length: Int, parameter: String, value: String, imports: List<String> = emptyList(),
    ): Written? = KotlinParsing.parse(name, text) { file ->
        val call = callAt(file, start, length) ?: return@parse null
        val list = call.valueArgumentList
        val last = list?.arguments?.lastOrNull()
        val edit = when {
            last != null -> KotlinIntentions.Edit(last.textRange.endOffset, last.textRange.endOffset, ", $parameter = $value")
            list != null -> KotlinIntentions.Edit(list.textRange.startOffset, list.textRange.endOffset, "($parameter = $value)")
            else -> {
                // Given only content in braces: parentheses for it, after its name.
                val after = (call.typeArgumentList ?: call.calleeExpression ?: return@parse null).textRange.endOffset
                KotlinIntentions.Edit(after, after, "($parameter = $value)")
            }
        }
        rewritten(call, edit, KotlinIntentions.wantedImports(file, imports))
    }

    /**
     * Writes [value] as the call's argument number [index] (from 0), given by its place, those from there on one
     * further along: one more of the values a call takes any number of (a colour more in `listOf(…)`). [index] is
     * at most how many it is given by place; [imports] as [setArgument]'s.
     */
    fun addItem(name: String, text: String, start: Int, length: Int, index: Int, value: String, imports: List<String> = emptyList()): Written? = KotlinParsing.parse(name, text) { file ->
        val call = callAt(file, start, length) ?: return@parse null
        val list = call.valueArgumentList ?: return@parse null
        val arguments = list.arguments
        if (index < 0 || index > arguments.takeWhile { !it.isNamed() }.size) return@parse null
        val edit = when {
            index > 0 -> arguments[index - 1].textRange.endOffset.let { KotlinIntentions.Edit(it, it, ", $value") }
            arguments.isNotEmpty() -> arguments[0].textRange.startOffset.let { KotlinIntentions.Edit(it, it, "$value, ") }
            else -> KotlinIntentions.Edit(list.textRange.startOffset, list.textRange.endOffset, "($value)")
        }
        rewritten(call, edit, KotlinIntentions.wantedImports(file, imports))
    }

    /** Takes the call's argument number [index] away, one of the values it takes any number of: those after it are each one place nearer. */
    fun removeItem(name: String, text: String, start: Int, length: Int, index: Int): Written? = KotlinParsing.parse(name, text) { file ->
        val call = callAt(file, start, length) ?: return@parse null
        if (call.valueArgumentList?.arguments?.getOrNull(index)?.isNamed() != false) return@parse null
        removed(call, index)
    }

    /**
     * Takes the call's argument number [index] away, leaving its parameter to its default. Null where that would
     * change what the others mean: one given by its place, with others given by place after it.
     */
    fun removeArgument(name: String, text: String, start: Int, length: Int, index: Int): Written? = KotlinParsing.parse(name, text) { file ->
        val call = callAt(file, start, length) ?: return@parse null
        val arguments = call.valueArgumentList?.arguments ?: return@parse null
        val argument = arguments.getOrNull(index) ?: return@parse null
        if (!argument.isNamed() && arguments.drop(index + 1).any { !it.isNamed() }) return@parse null
        removed(call, index)
    }

    /** [call] without its argument number [index], and the comma that parts it from its neighbour. */
    private fun removed(call: KtCallExpression, index: Int): Written? {
        val list = call.valueArgumentList ?: return null
        val arguments = list.arguments
        val argument = arguments.getOrNull(index) ?: return null
        val edit = when {
            // The last one, of a call given content in braces too: its parentheses go with it.
            arguments.size == 1 && call.lambdaArguments.isNotEmpty() -> {
                KotlinIntentions.Edit(list.textRange.startOffset, list.textRange.endOffset, "")
            }
            arguments.size == 1 -> KotlinIntentions.Edit(list.textRange.startOffset, list.textRange.endOffset, "()")
            index > 0 -> KotlinIntentions.Edit(arguments[index - 1].textRange.endOffset, argument.textRange.endOffset, "")
            else -> KotlinIntentions.Edit(argument.textRange.startOffset, arguments[1].textRange.startOffset, "")
        }
        return rewritten(call, edit)
    }

    /**
     * [edit], made inside [call], with [imports] written among the file's: the call is as much longer as the edit
     * makes it, and as much further down as the imports above it are.
     */
    private fun rewritten(call: KtCallExpression, edit: KotlinIntentions.Edit, imports: List<FqName> = emptyList()): Written {
        val imported = KotlinIntentions.importEdits(call.containingKtFile, imports)
        val start = call.textRange.startOffset + imported.sumOf { it.text.length - (it.end - it.start) }
        val length = call.textLength + edit.text.length - (edit.end - edit.start)
        return Written(KotlinIntentions.Change(imported + edit, start + length), start, length)
    }

    /** One statement, or several written one after another between the same braces: from [first] to [last] of them. */
    internal class Run(val first: PsiElement, val last: PsiElement) {
        val from: Int get() = first.textRange.startOffset
        val to: Int get() = last.textRange.endOffset
        val single: Boolean get() = first === last

        /** The statements it is, in their order. */
        val statements: List<PsiElement>
            get() = if (single) listOf(first) else (first.parent as KtBlockExpression).statements.let { all -> all.subList(all.indexOf(first), all.indexOf(last) + 1) }
    }

    /**
     * What is written as the [length] characters from [start]: the call that begins there and ends there; else the
     * statements of one pair of braces, more than one, of which the first begins there and the last ends there;
     * else the call [callAt] finds there.
     */
    internal fun runAt(file: KtFile, start: Int, length: Int): Run? {
        val call = callAt(file, start, length)
        if (call != null && call.textRange.endOffset == start + length) return Run(call, call)
        var element: PsiElement? = file.findElementAt(start)
        while (element != null && element !is KtFile && element.textRange.startOffset == start) {
            val block = element.parent as? KtBlockExpression
            if (block != null && element is KtExpression) {
                val all = block.statements
                val last = all.drop(all.indexOf(element) + 1).firstOrNull { it.textRange.endOffset == start + length }
                if (last != null) return Run(element, last)
            }
            element = element.parent
        }
        return call?.let { Run(it, it) }
    }

    /** The call written as the [length] characters from [start]: the one that begins there and ends there, or the shortest that begins there. */
    internal fun callAt(file: KtFile, start: Int, length: Int): KtCallExpression? {
        var element: PsiElement? = file.findElementAt(start)
        var first: KtCallExpression? = null
        while (element != null && element !is KtFile) {
            if (element is KtCallExpression && element.textRange.startOffset == start) {
                if (element.textRange.endOffset == start + length) return element
                if (first == null) first = element
            }
            if (element.textRange.startOffset < start) break
            element = element.parent
        }
        return first
    }

    /** Braces with statements between them: a block's, or a lambda's, which begin after its parameters' arrow. */
    private class Braces(val open: Int, val contentStart: Int, val close: Int, val statements: List<PsiElement>) {
        companion object {
            fun of(block: KtBlockExpression): Braces? {
                // A lambda's body has no braces of its own: they are the lambda's.
                (block.parent as? KtFunctionLiteral)?.let { return of(it) }
                val left = block.lBrace ?: return null
                val right = block.rBrace ?: return null
                return Braces(left.textRange.startOffset, left.textRange.endOffset, right.textRange.startOffset, block.statements)
            }

            fun of(literal: KtFunctionLiteral): Braces? {
                val right = literal.rBrace ?: return null
                val begins = (literal.arrow ?: literal.lBrace).textRange.endOffset
                return Braces(literal.lBrace.textRange.startOffset, begins, right.textRange.startOffset, literal.bodyExpression?.statements.orEmpty())
            }
        }
    }

    /** Whether nothing but space and comments is written from [from] to the end of its line, at [end]. */
    private fun restOfLineIsFree(file: KtFile, from: Int, end: Int): Boolean {
        var at = from
        while (at < end) {
            val element = file.findElementAt(at) ?: return false
            if (element !is PsiWhiteSpace && element !is PsiComment) return false
            at = element.textRange.endOffset
        }
        return true
    }

    private fun lineStart(text: String, offset: Int): Int = if (offset <= 0) 0 else text.lastIndexOf('\n', offset - 1) + 1

    private fun lineEnd(text: String, offset: Int): Int = text.indexOf('\n', offset).let { if (it < 0) text.length else it }

    /** The space the line holding [offset] begins with. */
    private fun indentAt(text: String, offset: Int): String {
        val start = lineStart(text, offset)
        var end = start
        while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
        return text.substring(start, end)
    }

    private const val INDENT = "    "
}
