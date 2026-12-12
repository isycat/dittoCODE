@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinExtraction.Output
import ditto.ide.code.kotlin.KotlinExtraction.Replacement
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isNothing
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelector
import org.jetbrains.kotlin.psi.psiUtil.parents
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf
import org.jetbrains.kotlin.psi.psiUtil.siblings

/**
 * The text [KotlinExtraction] writes (`ExtractFunctionGenerator.generateDeclaration` and its `makeCall`): the function,
 * laid out as IntelliJ's formatter lays the declaration it makes, beside the sibling, and the call where the code was.
 */
internal class KotlinExtractionText(
    private val extraction: KotlinExtraction,
    private val resolved: KotlinAnalysis.Resolved,
    private val selection: KotlinExtractFunction.Selection,
    private val typeText: KotlinTypeText,
    private val g: KotlinExtraction.Generated,
    private val name: String,
    private val options: KotlinExtractFunction.Options,
) {
    private val file = resolved.file
    private val text = file.text
    private val elements = selection.elements
    private val start = selection.range.first
    private val end = selection.range.last + 1
    private val flow = g.flow
    private val siblingIndent = KotlinIntentions.indentOf(selection.sibling)
    private val unit = "    "
    private val bodyIndent = siblingIndent + unit

    /** The parameters the call passes, and the context parameters it passes by the context it is in. */
    private val passed = g.parameters.filterNot { it.contextParameter }
    private val contexts = g.parameters.filter { it.contextParameter }

    /** Edits to the file's text, kept apart where they overlap none already made. */
    private class Body(private val text: String) {
        private class E(val start: Int, val end: Int, val text: String)
        private val edits = ArrayList<E>()

        fun replace(start: Int, end: Int, with: String): Boolean {
            if (edits.any { it.end > it.start && start < it.end && it.start < end && !(start == end && (start == it.start || start == it.end)) }) return false
            if (start < end && edits.any { it.start == it.end && it.start > start && it.start < end }) return false
            edits += E(start, end, with)
            return true
        }

        /** Where [offset] of the text is in [render] from [from]: null where an edit replaces what starts there. */
        fun position(offset: Int, from: Int): Int? {
            if (edits.any { it.start <= offset && offset < it.end }) return null
            return offset - from + edits.filter { it.start >= from && it.end <= offset }.sumOf { it.text.length - (it.end - it.start) }
        }

        /** The text from [from] to [to] with the edits inside it. */
        fun render(from: Int, to: Int): String {
            val out = StringBuilder(text.substring(from, to))
            // Later starts first; at one start, the wider first, so what is put before a replacement stays before it.
            for (e in edits.filter { it.start >= from && it.end <= to }.sortedWith(compareByDescending<E> { it.start }.thenByDescending { it.end - it.start }.thenByDescending { edits.indexOf(it) })) {
                out.replace(e.start - from, e.end - from, e.text)
            }
            return out.toString()
        }
    }

    /** Whether the expression body is put in parentheses, a line break before an operator in it. */
    private var parenthesized = false

    /** The code as an expression body, in parentheses where a line break before an operator would end it (`adjustDeclarationBody`). */
    private fun expressionBody(body: Body): String {
        parenthesized = elements.size == 1 && KotlinIntroduceVariable.mustBeParenthesized(elements[0])
        if (parenthesized) {
            body.replace(start, start, "(")
            body.replace(end, end, ")")
        }
        return body.render(start, end)
    }

    /** Whether the call writes the function's type arguments: where they cannot be inferred without (`areTypeArgumentsRedundant`). */
    private var typeArguments = false

    /** Whether the function is `suspend`: where what it calls may only be called from one. */
    private var suspend = false

    /** The function made, and its text as the analysis read it. */
    fun write(): Pair<KotlinExtractFunction.Extracted, KotlinAnalysis.Resolved?> {
        var made = made()
        var after = analyse(made)
        // The function as it is made, read where it is put: a call that suspends makes it suspend.
        val declaration = after?.let { declarationIn(it, made) }
        if (declaration != null && after!!.diagnostics.any { d -> d.name in KotlinExtraction.SUSPEND_ERRORS && d.ranges.any { r -> declaration.textRange.contains(r) } }) {
            suspend = true
            made = made()
            after = analyse(made)
        }
        if (g.typeParameters.isNotEmpty()) {
            // The call without its type arguments, where it is read as it is with them (`areTypeArgumentsRedundant`):
            // with no more inference errors or mismatches at the calls than with them.
            fun atCalls(m: KotlinExtractFunction.Extracted, a: KotlinAnalysis.Resolved?) = a?.diagnostics?.count { d ->
                ("INFER" in d.name || "TYPE_MISMATCH" in d.name) && d.ranges.any { r -> m.calls.any { c -> r.startOffset <= c.last + 1 && r.endOffset >= c.first } }
            }
            // Or where a call infers for a type parameter another type than the one it would be given (`T & Any` for `T`).
            fun inferredOtherwise(m: KotlinExtractFunction.Extracted, a: KotlinAnalysis.Resolved): Boolean {
                val index = KotlinExtraction.Index(a)
                return m.calls.any { c ->
                    val call = a.file.findElementAt(c.first)?.parentsWithSelf?.firstOrNull { it is KtCallExpression } as? KtCallExpression
                    val access = call?.calleeExpression?.let { index.access[it] } ?: return@any false
                    access.typeArguments.zip(g.typeParameters).any { (argument, parameter) ->
                        val type = (argument as? org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance)?.typeRef?.coneType
                        type != null && !(type is org.jetbrains.kotlin.fir.types.ConeTypeParameterType && !type.isMarkedNullable && type.lookupTag.name.asString() == parameter.declaration.name)
                    }
                }
            }
            val without = atCalls(made, after)
            val otherwise = after != null && inferredOtherwise(made, after)
            if (without != 0 || otherwise) {
                typeArguments = true
                val withArguments = made()
                val analysed = analyse(withArguments)
                val with = atCalls(withArguments, analysed)
                if (without == null || with != null && (with < without || otherwise && with <= without)) {
                    made = withArguments
                    after = analysed
                } else {
                    // Made again without them, so what it records of the text is this text's.
                    typeArguments = false
                    made = made()
                }
            }
        }
        val conflicts = after?.let { conflicts(it, made) }.orEmpty()
        return (if (conflicts.isEmpty()) made else KotlinExtractFunction.Extracted(made.change, made.declared, made.calls, made.caret, made.name, made.suggestions, conflicts)) to after
    }

    private fun analyse(made: KotlinExtractFunction.Extracted) = extraction.analyseText(KotlinChanges.apply(this.text, made.change))

    private fun declarationIn(after: KotlinAnalysis.Resolved, made: KotlinExtractFunction.Extracted): KtNamedFunction? =
        after.file.findElementAt(made.declared.first)?.getParentOfType<KtNamedFunction>(false)

    /**
     * `validateTempResult`: what the code reads that the function made cannot, each said once: a name it no longer
     * finds or finds another thing by, a declaration it may not see, or a setter it may not call.
     */
    private fun conflicts(after: KotlinAnalysis.Resolved, made: KotlinExtractFunction.Extracted): List<String> {
        val function = declarationIn(after, made) ?: return emptyList()
        val index = KotlinExtraction.Index(after)
        val out = LinkedHashSet<String>()
        val mirrors = g.parameters.mapNotNull { it.mirrorVarName }.toSet()
        fun diagnosticsAt(e: PsiElement) = after.diagnostics.filter { d -> d.ranges.any { it.startOffset == e.textRange.startOffset } }
        for ((original, at) in moved) {
            val ref = after.file.findElementAt(at)?.parentsWithSelf?.takeWhile { it.textRange.startOffset == at }?.firstOrNull { it is KtSimpleNameExpression } as? KtSimpleNameExpression ?: continue
            if (ref.parent is KtThisExpression || original.parent is KtThisExpression) continue
            val symbol = extraction.symbolAt(original) ?: continue
            val declaration = KotlinExtraction.psiOf(symbol) as? KtNamedDeclaration ?: continue
            val current = KotlinExtraction.symbolOf(after, index, ref)
            val currentPsi = current?.let(KotlinExtraction::psiOf)
            val diagnostics = diagnosticsAt(ref).map { it.name }
            if (currentPsi is KtParameter && currentPsi.parent === function.valueParameterList) continue
            if (currentPsi is KtTypeParameter && currentPsi.parent === function.typeParameterList) continue
            if (currentPsi is KtProperty && currentPsi.isLocal && currentPsi.name in mirrors) continue
            // What the code declares moves with it: a name of it must find the one moved.
            val elsewhere = current != null && if (declaration.textRange.startOffset in start until end) {
                currentPsi == null || !function.textRange.contains(currentPsi.textRange)
            } else {
                KotlinExtraction.key(current, after.file) { originalOffset(made.change, it) } != KotlinExtraction.key(symbol, file) { it }
            }
            when {
                "UNRESOLVED_REFERENCE" in diagnostics || "UNRESOLVED_REFERENCE_WRONG_RECEIVER" in diagnostics || elsewhere ->
                    out += capitalized(describe(declaration)) + " will no longer be accessible after extraction"
                "INVISIBLE_SETTER" in diagnostics -> out += "Setter of " + describe(declaration) + " will become invisible after extraction"
                "INVISIBLE_REFERENCE" in diagnostics -> out += capitalized(describe(declaration)) + " will become invisible after extraction"
            }
        }
        // A function called by convention (`n bar m`, `a[i]`) that the function takes as a parameter: a value of a
        // function type is called so only where it is declared infix or operator, which a parameter cannot be. (A value
        // the code read before that was called so already, and its call is not the extraction's to answer for.)
        function.accept(object : KtTreeVisitorVoid() {
            override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                super.visitSimpleNameExpression(expression)
                if (diagnosticsAt(expression).none { it.name == "INFIX_MODIFIER_REQUIRED" || it.name == "OPERATOR_MODIFIER_REQUIRED" }) return
                val parameter = KotlinExtraction.symbolOf(after, index, expression)?.let(KotlinExtraction::psiOf) as? KtParameter ?: return
                if (parameter.parent !== function.valueParameterList) return
                val declaration = g.parameters.firstOrNull { it.currentName == parameter.name }?.origin as? KtNamedFunction ?: return
                out += capitalized(describe(declaration)) + " will no longer be accessible after extraction"
            }
        })
        // The types it names that it may not see.
        function.accept(object : KtTreeVisitorVoid() {
            override fun visitUserType(type: KtUserType) {
                super.visitUserType(type)
                val ref = type.referenceExpression ?: return
                if (diagnosticsAt(ref).none { it.name == "INVISIBLE_REFERENCE" }) return
                val declaration = KotlinExtraction.symbolOf(after, index, ref)?.let(KotlinExtraction::psiOf) as? KtNamedDeclaration ?: return
                out += capitalized(describe(declaration)) + " will become invisible after extraction"
            }
        })
        return out.toList()
    }

    private fun capitalized(s: String) = s.replaceFirstChar { it.uppercaseChar() }

    /** Where [offset] of the text made was in the text before: null in what the change put there. */
    private fun originalOffset(change: KotlinChange, offset: Int): Int? {
        var shift = 0
        for (e in change.edits) {
            val at = e.start + shift
            if (offset < at) break
            if (offset < at + e.text.length) return null
            shift += e.text.length - (e.end - e.start)
        }
        return offset - shift
    }

    /**
     * A declaration as IntelliJ's refactoring messages name it (`RefactoringUIUtil.getDescription` with its parent):
     * its kind, then its container's name and its own, a function's parameter types and receiver after.
     */
    private fun describe(declaration: KtNamedDeclaration): String {
        val kind = when (declaration) {
            is KtNamedFunction -> "function"
            is KtParameter -> return "parameter ${declaration.name}"
            is KtProperty -> if (declaration.isLocal) return "variable ${declaration.name}" else "property"
            is KtObjectDeclaration -> if (declaration.isCompanion()) "companion object" else "object"
            is KtClass -> when {
                declaration.isInterface() -> "interface"
                declaration.isEnum() -> "enum class"
                else -> "class"
            }
            is KtTypeAlias -> "type alias"
            else -> return declaration.name ?: declaration.text
        }
        val container = containerName(declaration)
        val name = (container?.let { "$it." } ?: "") + declaration.name
        if (declaration !is KtNamedFunction) return "$kind $name"
        val parameters = declaration.valueParameters.joinToString(", ", "(", ")") { it.typeReference?.text ?: "" }
        return "$kind $name$parameters" + (declaration.receiverTypeReference?.let { " on ${it.text}" } ?: "")
    }

    /** The name of what [declaration] is declared in: a class, an object (an anonymous one has none), or a function. */
    private fun containerName(declaration: KtNamedDeclaration): String? {
        val container = declaration.parents.firstOrNull { it is KtClassOrObject || it is KtNamedFunction || it is KtFile } ?: return null
        return when (container) {
            is KtObjectDeclaration -> when {
                container.isObjectLiteral() -> "<no name provided>"
                container.isCompanion() -> listOfNotNull(container.containingClassOrObject?.name, container.name).joinToString(".")
                else -> container.name
            }
            is KtClassOrObject -> container.name
            is KtNamedFunction -> container.name
            else -> null
        }
    }

    private fun made(): KotlinExtractFunction.Extracted {
        val body = Body(text)
        parenthesized = false
        val receiver = g.receiver
        // Jumps out of the code return from the function instead.
        val jump = flow.jump
        val jumpReplaced = HashSet<KtExpression>()
        jump?.expressions?.forEach { e -> if (body.replace(e.textRange.startOffset, e.textRange.endOffset, if (jump.conditional) "return true" else "return")) jumpReplaced += e }
        // A value returned from the code's own function returns from the new one: its label goes.
        for (o in flow.outputs) for (r in o.expressions.filterIsInstance<KtReturnExpression>()) {
            r.getTargetLabel()?.let { body.replace(it.textRange.startOffset, it.textRange.endOffset, "") }
        }
        // References that the code reads from elsewhere: parameters, the receiver, qualified names.
        for ((ref, replacements) in g.replacements.entries.sortedByDescending { it.key.textRange.startOffset }) {
            when (val r = replacements.first()) {
                is Replacement.Rename -> {
                    val target = (ref.parent as? KtThisExpression ?: ref).let { it.getQualifiedExpressionForSelector() ?: it }
                    val written = if (r.parameter === receiver) "this" else quoted(r.parameter.nameForRef, ref.text.startsWith("`"))
                    body.replace(target.textRange.startOffset, target.textRange.endOffset, written)
                }
                is Replacement.AddPrefix -> if (r.parameter !== receiver) {
                    val selector = (ref.parent as? KtCallExpression)?.takeIf { it.calleeExpression == ref } ?: ref
                    body.replace(selector.textRange.startOffset, selector.textRange.startOffset, quoted(r.parameter.nameForRef, false) + ".")
                }
                is Replacement.Qualify -> {
                    val thisExpr = ref.parent as? KtThisExpression
                    val target = thisExpr ?: ref
                    // `bindToFqName`: a name a value qualifies (`foo.Inner()`) keeps it; one a class or a package
                    // qualifies is written in full in its place, the qualifier with it (`P.Q`).
                    val selector = (ref.parent as? KtCallExpression)?.takeIf { it.calleeExpression === ref } ?: ref
                    val qualified = selector.getQualifiedExpressionForSelector()
                    val type = (ref.parent as? KtUserType)?.takeIf { it.referenceExpression === ref && it.qualifier != null }
                    val from = type?.textRange?.startOffset ?: target.textRange.startOffset
                    when {
                        thisExpr != null || qualified == null -> body.replace(from, target.textRange.endOffset, r.text)
                        KotlinIntroduceVariable.nonExtractableQualifier(resolved, qualified.receiverExpression) ->
                            body.replace(qualified.textRange.startOffset, ref.textRange.endOffset, r.text)
                    }
                }
            }
        }
        reformat(body)
        shortenPackages(body)
        val last = elements.last()
        val mirrors = g.parameters.mapNotNull { p -> p.mirrorVarName?.let { "var $it = ${p.name}" } }
        val lastIsReturn = last is KtReturnExpression || last in jumpReplaced
        var collapsed: String? = null
        val trailing = ArrayList<String>()
        if (!lastIsReturn) {
            val default = flow.default
            val arguments = flow.outputs.mapNotNull {
                when (it) {
                    is Output.Value -> "\u0000"
                    is Output.Jump -> if (it.conditional) "false" else null
                    is Output.ParameterUpdate -> it.parameter.nameForRef
                    is Output.Initializer -> quoted(it.declaration.name!!, false)
                }
            }
            val boxed = flow.box(arguments)
            if (boxed != null) {
                if (default == null) trailing += "return $boxed"
                else if (!default.callSiteReturn || default.hasImplicitReturn) {
                    val lastStart = last.textRange.startOffset
                    val lastEnd = last.textRange.endOffset
                    if (flow.boxingRequired && text.substring(lastStart, lastEnd).contains('\n')) {
                        val names = KotlinIntroduceVariable.typeNames(resolved, default.type)
                        val validator = KotlinIntroduceVariable.Validator(resolved, last)
                        val result = KotlinIntroduceVariable.byName(names.firstOrNull() ?: "result") { validator.valid(it) }
                        body.replace(lastStart, lastStart, "val $result = ")
                        trailing += "return " + boxed.replace("\u0000", result)
                    } else {
                        val (before, after) = boxed.split("\u0000").let { it[0] to it.getOrElse(1) { "" } }
                        if (options.allowExpressionBody && elements.size == 1 && mirrors.isEmpty() && !hasComments()) {
                            body.replace(lastStart, lastStart, before)
                            body.replace(lastEnd, lastEnd, after)
                            collapsed = expressionBody(body)
                        } else {
                            body.replace(lastStart, lastStart, "return $before")
                            body.replace(lastEnd, lastEnd, after)
                        }
                    }
                }
            }
        }
        // A body of one statement that never completes (`throw`, a call returning `Nothing`) is an expression body too
        // (`isConvertableToExpressionBody`).
        if (collapsed == null && options.allowExpressionBody && elements.size == 1 && last !is KtReturnExpression && last !in jumpReplaced &&
            mirrors.isEmpty() && trailing.isEmpty() && !hasComments() && last !is KtDeclaration && last !is KtThrowExpression && !exitsDirectly(last) &&
            extraction.typeAt(last)?.isNothing == true
        ) collapsed = expressionBody(body)
        // IntelliJ formats the declaration with its types written in full, before they are shortened: a signature
        // that runs past the right margin so has its parameters one to a line. An expression body that runs past it
        // starts on the next line.
        val long = signature(typeText::renderQualified, false)
        val chop = passed.isNotEmpty() && siblingIndent.length + long.length + 2 > RIGHT_MARGIN
        // The opt-ins and markers the code needs, each on a line before the declaration (`optInAnnotation`).
        val annotations = extraction.experimentalAnnotations().joinToString("") { "$it\n$siblingIndent" } +
            (if (contexts.isEmpty()) "" else contexts.joinToString(", ", "context(", ")\n$siblingIndent") { "${it.name}: ${typeText.render(it.type)}" })
        val signature = annotations + signature(typeText::render, chop)
        nameInSignature += annotations.length
        val code = collapsed ?: body.render(start, end)
        val laid: String
        val bodyAt: Int
        val declaration = if (collapsed != null) {
            // The body is made an expression after the types are shortened: the line it is measured on is the short one.
            val line = signature.substringAfterLast('\n').let { if (chop) it else siblingIndent + it }
            val wrap = line.length + 3 + collapsed.substringBefore('\n').length > RIGHT_MARGIN
            val head = if (wrap) "$signature =\n$siblingIndent$CONTINUATION" else "$signature = "
            laid = if (parenthesized) {
                // Continuation lines, as the formatter indents a binary expression's in parentheses: eight in from the declaration.
                collapsed.split('\n').let { lines -> lines.first() + lines.drop(1).joinToString("") { "\n" + siblingIndent + CONTINUATION + CONTINUATION + it.trimStart() } }
            } else reindent(collapsed, if (wrap) siblingIndent + CONTINUATION else siblingIndent)
            bodyAt = head.length
            head + laid
        } else {
            laid = reindent(code, bodyIndent)
            val head = "$signature {\n" + mirrors.joinToString("") { "$bodyIndent$it\n" } + bodyIndent
            bodyAt = head.length
            head + laid + trailing.joinToString("") { "\n$bodyIndent$it" } + "\n" + siblingIndent + "}"
        }
        val edits = ArrayList<KotlinEdit>()
        val declarationAt: Int
        val anchor = anchor()
        val insertion = if (selection.insertBefore) {
            declarationAt = 0
            KotlinEdit(anchor.textRange.startOffset, anchor.textRange.startOffset, declaration + "\n\n" + siblingIndent)
        } else if (anchor is KtEnumEntry) {
            // After the entries: after their semicolon, which is put there where there is none.
            val semicolon = PsiTreeUtil.skipWhitespacesAndCommentsForward(anchor)?.takeIf { it.node.elementType == KtTokens.SEMICOLON }
            val before = (if (semicolon == null) ";" else "") + "\n\n" + siblingIndent
            declarationAt = before.length
            val at = (semicolon ?: anchor).textRange.endOffset
            KotlinEdit(at, at, before + declaration)
        } else {
            val enum = (anchor.parent as? KtClassBody)?.parent.let { it is KtClass && it.isEnum() }
            val before = (if (enum) "\n" else "\n\n") + siblingIndent
            declarationAt = before.length
            KotlinEdit(anchor.textRange.endOffset, anchor.textRange.endOffset, before + declaration)
        }
        edits += insertion
        // Each call, in the order of the text: the blanks between two are the first's to lay out.
        val callSite = ArrayList<KotlinEdit>()
        val sites = g.duplicates.map { Triple(it.start, it.elements, it) } + Triple(start, elements, null)
        for ((_, siteElements, d) in sites.sortedBy { it.first }) {
            val floor = callSite.maxOfOrNull { it.end } ?: 0
            val site = if (d == null) Site(siteElements, start, end, flow, passed.map { it.argumentText }, floor)
            else Site(siteElements, d.start, d.end, d.flow, d.arguments, floor)
            callSite += site.callEdits(site.callText())
        }
        edits += callSite
        edits += KotlinIntentions.importEdits(file, typeText.imports)
        val change = KotlinChange(edits.sortedBy { it.start })
        val declaredAt = located(change, insertion, declarationAt + nameInSignature)
        val callsAt = callNameOffsets(change, callSite)
        // Where each name of the code is in the function made, for what it then reads.
        moved.clear()
        for (e in elements) e.accept(object : KtTreeVisitorVoid() {
            override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                // A name written qualified in its place is at the end of what it is written as.
                val qualified = (g.replacements[expression]?.firstOrNull() as? Replacement.Qualify)?.takeIf { it.text.endsWith(".${expression.text}") }
                val at = if (qualified == null) body.position(expression.textRange.startOffset, start)
                else body.position(expression.textRange.endOffset, start)?.minus(expression.textLength)
                if (expression !is KtLabelReferenceExpression && at != null) moved[expression] = located(change, insertion, declarationAt + bodyAt + laidOffset(code, laid, at))
                super.visitSimpleNameExpression(expression)
            }
        })
        return KotlinExtractFunction.Extracted(
            change, declaredAt until declaredAt + quotedName.length, callsAt.map { it until it + quotedName.length },
            callsAt.firstOrNull() ?: declaredAt, name, g.names,
        )
    }

    /**
     * The file's own package qualifying a name in the code goes (the reference shortener's `p.q.foo()` to `foo()`):
     * the function is in that package too.
     */
    private fun shortenPackages(body: Body) {
        val own = file.packageFqName.asString().takeIf { it.isNotEmpty() } ?: return
        for (e in elements) e.accept(object : KtTreeVisitorVoid() {
            override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
                val receiver = expression.receiverExpression
                val selector = expression.selectorExpression
                if (selector != null && receiver.text.filterNot { it.isWhitespace() } == own && KotlinIntroduceVariable.nonExtractableQualifier(resolved, receiver)) {
                    body.replace(receiver.textRange.startOffset, selector.textRange.startOffset, "")
                    return
                }
                super.visitDotQualifiedExpression(expression)
            }
        })
    }

    /**
     * What IntelliJ's formatter changes in the code it moves, as its Kotlin code style has it: a space between a
     * keyword and its parenthesis (`if (`), after `object` before its supertypes' colon and before a lambda after a
     * call, `} else` on the line of the brace, a loop's empty body's brace on a line of its own, and a blank line
     * after a `when` entry of more than one line.
     */
    private fun reformat(body: Body) {
        // A loop's empty body on one line has its brace on a line of its own (simple blocks are not kept on one line).
        fun emptyBody(loop: KtLoopExpression) {
            val block = loop.body as? KtBlockExpression ?: return
            val open = block.lBrace ?: return
            val close = block.rBrace ?: return
            if (block.statements.isNotEmpty() || '\n' in block.text || PsiTreeUtil.findChildOfType(block, PsiComment::class.java) != null) return
            body.replace(open.textRange.endOffset, close.textRange.startOffset, "\n" + KotlinIntentions.indentOf(loop))
        }
        fun spaceAfter(keyword: PsiElement?) {
            val next = keyword?.nextSibling ?: return
            if (next !is PsiWhiteSpace) body.replace(keyword.textRange.endOffset, keyword.textRange.endOffset, " ")
        }
        for (e in elements) e.accept(object : KtTreeVisitorVoid() {
            override fun visitIfExpression(expression: KtIfExpression) {
                spaceAfter(expression.ifKeyword)
                val elseKeyword = expression.elseKeyword
                if (elseKeyword != null && expression.then is KtBlockExpression) {
                    val before = elseKeyword.prevSibling
                    if (before !is PsiWhiteSpace) body.replace(elseKeyword.textRange.startOffset, elseKeyword.textRange.startOffset, " ")
                    else if (before.text != " " && PsiTreeUtil.prevLeaf(before) !is PsiComment) body.replace(before.textRange.startOffset, before.textRange.endOffset, " ")
                }
                super.visitIfExpression(expression)
            }
            override fun visitWhileExpression(expression: KtWhileExpression) { spaceAfter(expression.node.findChildByType(KtTokens.WHILE_KEYWORD)?.psi); emptyBody(expression); super.visitWhileExpression(expression) }
            override fun visitDoWhileExpression(expression: KtDoWhileExpression) { spaceAfter(expression.node.findChildByType(KtTokens.WHILE_KEYWORD)?.psi); super.visitDoWhileExpression(expression) }
            override fun visitForExpression(expression: KtForExpression) { spaceAfter(expression.node.findChildByType(KtTokens.FOR_KEYWORD)?.psi); emptyBody(expression); super.visitForExpression(expression) }
            override fun visitCatchSection(catchClause: KtCatchClause) { spaceAfter(catchClause.node.findChildByType(KtTokens.CATCH_KEYWORD)?.psi); super.visitCatchSection(catchClause) }
            override fun visitWhenExpression(expression: KtWhenExpression) {
                if (expression.subjectExpression != null || expression.subjectVariable != null) spaceAfter(expression.whenKeyword)
                for ((entry, next) in expression.entries.zipWithNext()) {
                    val between = entry.nextSibling as? PsiWhiteSpace ?: continue
                    if (between.nextSibling === next && '\n' in entry.text && between.text.count { it == '\n' } == 1) {
                        body.replace(between.textRange.startOffset, between.textRange.startOffset, "\n")
                    }
                }
                super.visitWhenExpression(expression)
            }
            override fun visitBinaryExpression(expression: KtBinaryExpression) {
                // An operator, a named infix function's too, a space either side (a range's `..` none).
                val op = expression.operationReference
                if (op.getReferencedNameElementType() != KtTokens.RANGE && op.getReferencedNameElementType() != KtTokens.RANGE_UNTIL) {
                    for (blank in listOf(op.prevSibling, op.nextSibling)) {
                        if (blank is PsiWhiteSpace) {
                            if ('\n' !in blank.text && blank.text != " ") body.replace(blank.textRange.startOffset, blank.textRange.endOffset, " ")
                        } else if (blank === op.prevSibling) body.replace(op.textRange.startOffset, op.textRange.startOffset, " ")
                        else body.replace(op.textRange.endOffset, op.textRange.endOffset, " ")
                    }
                }
                super.visitBinaryExpression(expression)
            }
            override fun visitObjectDeclaration(declaration: KtObjectDeclaration) {
                if (declaration.isObjectLiteral() && declaration.getColon() != null) spaceAfter(declaration.getObjectKeyword())
                super.visitObjectDeclaration(declaration)
            }
            // A space before a lambda after a call's name or parentheses (`check {`).
            override fun visitCallExpression(expression: KtCallExpression) {
                for (argument in expression.lambdaArguments) if (argument.prevSibling !is PsiWhiteSpace) spaceAfter(argument.prevSibling)
                super.visitCallExpression(expression)
            }
        })
    }

    /** Whether [e] returns, throws or jumps other than from inside a lambda or a local function of its own. */
    private fun exitsDirectly(e: KtExpression): Boolean {
        var found = false
        e.accept(object : KtTreeVisitorVoid() {
            override fun visitElement(element: PsiElement) {
                if (found || element is KtFunctionLiteral || element is KtNamedFunction) return
                if (element is KtReturnExpression || element is KtThrowExpression || element is KtBreakExpression || element is KtContinueExpression) { found = true; return }
                super.visitElement(element)
            }
        })
        return found
    }

    private fun hasComments(): Boolean = elements.any { PsiTreeUtil.findChildOfType(it, PsiComment::class.java) != null } ||
        PsiTreeUtil.findChildrenOfType(file, PsiComment::class.java).any { it.textRange.startOffset >= start && it.textRange.endOffset <= end }

    private val quotedName = quoted(name, false)

    private fun quoted(name: String, force: Boolean): String {
        val bare = name.removeSurrounding("`")
        return if (force || !KotlinIntroduceVariable.isIdentifier(bare)) "`$bare`" else bare
    }

    // --- The declaration ----------------------------------------------------------------------------------------------

    private var nameInSignature = 0

    /** The names of the code, at where they are in the text once the function is made. */
    private val moved = LinkedHashMap<KtSimpleNameExpression, Int>()

    private fun signature(render: (ConeKotlinType) -> String, chop: Boolean): String {
        val out = StringBuilder()
        val modifiers = ArrayList<String>()
        extraction.defaultVisibility?.let { modifiers += it }
        if (suspend) modifiers += "suspend"
        if (g.typeParameters.any { it.declaration.hasModifier(KtTokens.REIFIED_KEYWORD) }) modifiers += "inline"
        if (modifiers.isNotEmpty()) out.append(modifiers.joinToString(" ")).append(' ')
        out.append("fun ")
        if (g.typeParameters.isNotEmpty()) {
            out.append(g.typeParameters.joinToString(", ", "<", "> ") { p ->
                (if (p.declaration.hasModifier(KtTokens.REIFIED_KEYWORD)) "reified " else "") + p.declaration.name + (p.declaration.extendsBound?.let { " : ${it.text}" } ?: "")
            })
        }
        g.receiver?.let { r ->
            val t = render(r.type)
            out.append(if (isFunctionType(r.type)) "($t)" else t).append('.')
        }
        nameInSignature = out.length
        out.append(quotedName)
        val parameters = passed.map { "${it.name}: ${render(it.type)}" }
        if (chop) out.append(parameters.joinToString(",\n", "(\n", "\n$siblingIndent)") { "$siblingIndent    $it" })
        else out.append(parameters.joinToString(", ", "(", ")"))
        val returnType = g.returnType
        if (!returnType.isUnit && returnType !is ConeErrorType) out.append(": ").append(render(returnType))
        val constraints = g.typeParameters.flatMap { it.constraints }.map { "${it.subjectTypeParameterName?.text} : ${it.boundTypeReference?.text}" }
        if (constraints.isNotEmpty()) out.append(" where ").append(constraints.joinToString(", "))
        return out.toString()
    }

    private fun isFunctionType(t: ConeKotlinType): Boolean {
        val id = (t as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId ?: return false
        return (id.packageFqName.asString() == "kotlin" || id.packageFqName.asString() == "kotlin.coroutines") && Regex("(Suspend)?Function[0-9]+").matches(id.shortClassName.asString())
    }

    /**
     * The code's lines laid out at [indent] for its first line's own: each line as far in from it as it was from the
     * line the code starts on, blank lines empty, lines inside a string left as they are.
     */
    private fun reindent(code: String, indent: String): String {
        // The code's own indent: in a lambda, where its first line is (it is laid out again from there).
        val first = elements.first()
        val base = (if ((first.parent as? KtBlockExpression)?.lBrace == null) KotlinIntentions.indentOf(first) else formattedIndent(first)).length
        val strings = elements.flatMap { PsiTreeUtil.findChildrenOfType(it, KtStringTemplateExpression::class.java) + listOfNotNull(it as? KtStringTemplateExpression) }
            .filter { it.text.contains('\n') }.map { it.text }
        val lines = code.split('\n')
        val out = StringBuilder(lines[0])
        var inString = false
        var quotes = countTriple(lines[0])
        for (line in lines.drop(1)) {
            out.append('\n')
            inString = quotes % 2 == 1
            quotes += countTriple(line)
            if (inString && strings.isNotEmpty()) { out.append(line); continue }
            if (line.isBlank()) continue
            val own = line.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 4 else 1 as Int }
            out.append(indent).append(" ".repeat(maxOf(0, own - base))).append(line.trimStart(' ', '\t'))
        }
        return out.toString()
    }

    /** Where [offset] of [code] is once it is [laid] out by [reindent]: on its line, as far from the line's text. */
    private fun laidOffset(code: String, laid: String, offset: Int): Int {
        val line = code.substring(0, offset).count { it == '\n' }
        val from = code.lastIndexOf('\n', offset - 1) + 1
        val codeLine = code.substring(from).substringBefore('\n')
        val laidLines = laid.split('\n')
        val laidLine = laidLines[line]
        fun lead(l: String) = l.length - l.trimStart(' ', '\t').length
        return laidLines.take(line).sumOf { it.length + 1 } + (offset - from) - lead(codeLine) + lead(laidLine)
    }

    private fun countTriple(line: String): Int = Regex("\"\"\"").findAll(line).count()

    /**
     * What the function is put beside: the sibling, or where duplicates of the code are before it (after it, where
     * it goes after the sibling), the declaration round the first (last) of them at the sibling's level.
     */
    private fun anchor(): PsiElement {
        val sibling = selection.sibling
        val candidates = ArrayList<PsiElement>()
        g.duplicates.mapTo(candidates) { it.elements.first() }
        candidates += sibling
        if (sibling is KtEnumEntry) candidates += sibling.siblings().last { it is KtEnumEntry }
        val marginal = if (selection.insertBefore) candidates.minBy { it.textRange.startOffset } else candidates.maxBy { it.textRange.startOffset }
        return marginal.parentsWithSelf.first { it.parent == sibling.parent }
    }

    // --- The call (`makeCall`) ----------------------------------------------------------------------------------------

    /**
     * A place the function is called from: the code's own ([elements], from [start] to [end]), or a duplicate of it
     * (`DuplicateInfo`), with its own control flow and the arguments it passes.
     */
    inner class Site(
        val elements: List<KtElement>, val start: Int, val end: Int, val flow: KotlinExtraction.Flow, val arguments: List<String>,
        /** Where the call before this one ends: the blanks before this one go back no further. */
        private val floor: Int = 0,
    ) {
        fun callText(): String {
            val typeArguments = if (g.typeParameters.isEmpty() || !typeArguments) "" else g.typeParameters.joinToString(", ", "<", ">") { it.declaration.name ?: "" }
            return quotedName + typeArguments + arguments.joinToString(", ", "(", ")")
        }

        /** The edits that put the call where the code was, with what goes before the statement it is in. */
        fun callEdits(call: String): List<KotlinEdit> {
            val anchor = elements.first()
            val inBlock = anchor.parentsWithSelfOrNull { it.parent is KtBlockExpression }
            val statement = inBlock ?: anchor
            val statementStart = statement.textRange.startOffset
            val indent = formattedIndent(statement)
            val nl = "\n" + indent
            // Statements put before the one the code is in, and what takes the code's place (null: nothing).
            val head = ArrayList<String>()
            fun edits(replacement: String?): List<KotlinEdit> {
                val before = head.joinToString("") { it + nl }
                trailingLambda(replacement)?.let { moved ->
                    return listOfNotNull(KotlinEdit(statementStart, statementStart, before).takeIf { before.isNotEmpty() }) + moved
                }
                return if (statementStart >= start) listOf(formatted(if (replacement == null) before.removeSuffix(nl) else before + replacement, indent))
                else listOfNotNull(KotlinEdit(statementStart, statementStart, before).takeIf { before.isNotEmpty() }, if (replacement == null) KotlinEdit(start, end, "") else formatted(replacement, indent))
            }
            val outputs = flow.outputs
            // Values that are all declarations of one kind: one destructuring declaration.
            if (outputs.size > 1 && !flow.asList && outputs.all { it is Output.Initializer }) {
                val merged = outputs.map { (it as Output.Initializer).declaration }
                val isVar = merged.first().isVar
                if (merged.all { it.isVar == isVar }) {
                    flow.toCopy.filter { it !in merged }.forEach { head += it.text }
                    val entries = merged.joinToString(", ") { p -> p.name + (p.typeReference?.let { ": ${it.text}" } ?: "") }
                    return edits("${if (isVar) "var" else "val"} ($entries) = $call")
                }
            }
            val unboxing: Map<Output, String> = if (outputs.size <= 1) flow.unboxing(call) else {
                val names = if (g.returnType.isUnit) emptyList() else KotlinIntroduceVariable.typeNames(resolved, g.returnType)
                val validator = KotlinIntroduceVariable.Validator(resolved, inBlock ?: anchor)
                val result = KotlinIntroduceVariable.byName(names.firstOrNull() ?: "result") { validator.valid(it) }
                head += "val $result = $call"
                flow.unboxing(result)
            }
            for (d in flow.toCopy) {
                val initializer = outputs.firstOrNull { it is Output.Initializer && it.declaration == d }?.let { unboxing[it] }
                head += copied(d, initializer)
            }
            if (outputs.isEmpty()) return edits(call)
            val default = flow.default
            val wrapped = outputs.filter { it != default }.flatMap { wrap(it, unboxing.getValue(it), arguments) }
            val needBraces = anchor.parent !is KtBlockExpression && anchor.parent !is KtClassBody && anchor.parent !is KtFile
            if (outputs.size < 2 && wrapped.size > 1 && needBraces) return edits("{" + wrapped.joinToString("") { "$nl$unit$it" } + nl + "}")
            if (wrapped.isNotEmpty()) head += wrapped.joinToString(nl)
            return edits(default?.let { wrap(it, unboxing.getValue(it), arguments).first() })
        }

        /**
         * A lambda after a call's parentheses that the call takes the place of goes inside them
         * (`moveInsideParenthesesAndReplaceWith`), by its parameter's name where the arguments before it are named.
         */
        private fun trailingLambda(replacement: String?): List<KotlinEdit>? {
            if (replacement == null) return null
            val lambda = elements.singleOrNull() as? KtLambdaExpression ?: return null
            val argument = lambda.parent as? KtLambdaArgument ?: return null
            val call = argument.parent as? KtCallExpression ?: return null
            val list = call.valueArgumentList
            val named = list?.arguments?.any { it.isNamed() } == true
            val text = (if (named) extraction.parameterNameOf(argument)?.let { "$it = " } ?: "" else "") + replacement
            if (list == null) {
                val callee = call.calleeExpression ?: return null
                return listOf(KotlinEdit(callee.textRange.endOffset, argument.textRange.endOffset, "($text)"))
            }
            val close = list.rightParenthesis ?: return null
            return listOf(
                KotlinEdit(close.textRange.startOffset, close.textRange.startOffset, (if (list.arguments.isNotEmpty()) ", " else "") + text),
                KotlinEdit(list.textRange.endOffset, argument.textRange.endOffset, ""),
            )
        }

        /**
         * The call put in the code's place, with the blanks round it as IntelliJ's formatter leaves them: the line it
         * starts at [indent], a single space between it and code before it on its line, no blanks after it on its line,
         * and the blank lines round it empty.
         */
        private fun formatted(replacement: String, indent: String): KotlinEdit {
            // In a string's entry, the call is all there is to lay out: a `$x` is made a `${...}` for it.
            (elements.singleOrNull()?.parent as? KtStringTemplateEntryWithExpression)?.let { entry ->
                if (entry !is KtSimpleNameStringTemplateEntry) return KotlinEdit(start, end, replacement)
                val dollar = entry.text.substring(0, start - entry.textRange.startOffset)
                return KotlinEdit(entry.textRange.startOffset, entry.textRange.endOffset, "$dollar{$replacement}")
            }
            var from = start
            while (from > floor && text[from - 1].isWhitespace()) from--
            var to = end
            while (to < text.length && text[to].isWhitespace()) to++
            val left = text.substring(from, start)
            val right = text.substring(end, to)
            val before = when {
                // A statement's own line starts at its indent; a part of one that starts a line keeps its continuation.
                '\n' in left -> "\n".repeat(left.count { it == '\n' }) + when {
                    start == statementStartOf() -> indent
                    // An argument on its own line: a continuation in from the line the call starts on.
                    elements.size == 1 && elements[0].parent is KtValueArgument ->
                        KotlinIntentions.indentOf(elements[0].parent.parent.parent) + CONTINUATION
                    else -> left.substringAfterLast('\n')
                }
                left.isEmpty() || from == 0 -> left
                else -> " "
            }
            val after = if ('\n' in right && to < text.length) "\n".repeat(right.count { it == '\n' }) + right.substringAfterLast('\n') else right
            return KotlinEdit(from, to, before + replacement + after)
        }

        private fun statementStartOf(): Int = (elements.first().parentsWithSelfOrNull { it.parent is KtBlockExpression } ?: elements.first()).textRange.startOffset
    }

    /** The indent the formatter gives [statement]: a step in from the line of the brace of the block it is in. */
    private fun formattedIndent(statement: PsiElement): String {
        val block = statement.parent as? KtBlockExpression ?: return KotlinIntentions.indentOf(statement)
        // A lambda's block has no brace of its own: the lambda's.
        val brace = block.lBrace ?: (block.parent as? KtFunctionLiteral)?.lBrace ?: return KotlinIntentions.indentOf(statement)
        return KotlinIntentions.indentOf(brace) + unit
    }

    private fun PsiElement.parentsWithSelfOrNull(predicate: (PsiElement) -> Boolean): PsiElement? {
        var e: PsiElement? = this
        while (e != null && e !is KtFile) { if (predicate(e)) return e; e = e.parent }
        return null
    }

    private fun copied(d: KtProperty, initializer: String?): String {
        if (initializer == null) return d.text
        val i = d.initializer
        val dStart = d.textRange.startOffset
        return if (i != null) d.text.substring(0, i.textRange.startOffset - dStart) + initializer + d.text.substring(i.textRange.endOffset - dStart)
        else d.text + " = " + initializer
    }

    /** What the call is written as for [o], a variable [arguments] passes for a parameter it changes assigned. */
    private fun wrap(o: Output, call: String, arguments: List<String>): List<String> = when (o) {
        is Output.Value -> listOf(if (o.callSiteReturn) {
            val label = o.expressions.filterIsInstance<KtReturnExpression>().firstOrNull()?.getTargetLabel()?.text ?: ""
            "return$label $call"
        } else call)
        is Output.ParameterUpdate -> listOf("${arguments.getOrNull(passed.indexOf(o.parameter)) ?: o.parameter.argumentText} = $call")
        is Output.Jump -> when {
            o.after == null -> listOf(call)
            o.conditional -> listOf("if ($call) ${o.after.text}")
            else -> listOf(call, o.after.text)
        }
        is Output.Initializer -> emptyList()
    }

    // --- Where the names end up ----------------------------------------------------------------------------------------

    /** Where [offset] of [edit]'s text is in the text the change makes. */
    private fun located(change: KotlinChange, edit: KotlinEdit, offset: Int): Int {
        var shift = 0
        for (e in change.edits) {
            if (e === edit) break
            shift += e.text.length - (e.end - e.start)
        }
        return edit.start + shift + offset
    }

    /** Where the function's name is called in the edits that put the call. */
    private fun callNameOffsets(change: KotlinChange, edits: List<KotlinEdit>): List<Int> = edits.flatMap { e ->
        Regex("(?<![\\w`])" + Regex.escape(quotedName) + "(?=[(<])").findAll(e.text).map { located(change, e, it.range.first) }.toList()
    }

    companion object {
        /** IntelliJ's right margin and continuation indent, as its Kotlin code style has them. */
        private const val RIGHT_MARGIN = 120
        private const val CONTINUATION = "    "

        /** A declaration as IntelliJ's messages write it (`KaDeclarationRendererForSource.WITH_SHORT_NAMES`). */
        fun render(resolved: KotlinAnalysis.Resolved, declaration: PsiElement?): String {
            val text = KotlinTypeText(resolved)
            fun type(t: ConeKotlinType?) = t?.let { text.render(it) } ?: "???"
            val symbol = declaration?.let { resolved.declarations[it] }?.firstOrNull()
            return when (declaration) {
                is KtProperty -> {
                    val modifiers = declaration.modifierList?.text?.let { "$it " } ?: ""
                    modifiers + (if (declaration.isVar) "var " else "val ") + (declaration.receiverTypeReference?.let { it.text + "." } ?: "") + declaration.name + ": " +
                        type((symbol as? FirCallableSymbol<*>)?.resolvedReturnType)
                }
                is KtNamedFunction -> {
                    val modifiers = declaration.modifierList?.text?.let { "$it " } ?: ""
                    val f = symbol as? FirFunctionSymbol<*>
                    modifiers + "fun " + (declaration.receiverTypeReference?.let { it.text + "." } ?: "") + declaration.name +
                        declaration.valueParameters.withIndex().joinToString(", ", "(", ")") { (i, p) -> p.name + ": " + type(f?.valueParameterSymbols?.getOrNull(i)?.resolvedReturnType) } +
                        ": " + type(f?.resolvedReturnType)
                }
                is KtParameter -> declaration.name + ": " + type((symbol as? FirCallableSymbol<*>)?.resolvedReturnType)
                is KtConstructor<*> -> "constructor" + declaration.valueParameters.joinToString(", ", "(", ")") { p ->
                    p.name + ": " + type((resolved.declarations[p]?.firstOrNull() as? FirCallableSymbol<*>)?.resolvedReturnType)
                }
                is KtDestructuringDeclarationEntry -> "val " + declaration.name + ": " + type((symbol as? FirCallableSymbol<*>)?.resolvedReturnType)
                is KtClassOrObject -> {
                    val keyword = when {
                        declaration is KtObjectDeclaration -> "object"
                        (declaration as KtClass).isInterface() -> "interface"
                        else -> "class"
                    }
                    keyword + " " + declaration.name + (declaration.primaryConstructor?.valueParameters?.joinToString(", ", "(", ")") { p: KtParameter ->
                        p.name + ": " + type((resolved.declarations[p]?.firstOrNull() as? FirCallableSymbol<*>)?.resolvedReturnType)
                    } ?: "")
                }
                is KtNamedDeclaration -> declaration.name ?: declaration.text
                null -> "???"
                else -> declaration.text
            }
        }
    }
}
