@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.resolve.typeParameterSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.fir.types.isExtensionFunctionType
import org.jetbrains.kotlin.fir.scopes.impl.typeAliasConstructorInfo
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.getAssignmentByLHS
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelector
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelectorOrThis
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject
import org.jetbrains.kotlin.psi.psiUtil.parents
import org.jetbrains.kotlin.types.expressions.OperatorConventions

/**
 * Inline (IntelliJ's Refactor > Inline, Ctrl+Alt+N) for Kotlin, a port of the K2 Kotlin plugin's (IntelliJ IDEA
 * 2025.3, Apache 2.0: `KotlinInlinePropertyHandler`, `KotlinInlineFunctionHandler`, `AbstractKotlinInlinePropertyProcessor`,
 * `CodeToInlineBuilder`, `CodeInliner`, `ReplacementPerformer`, `InlinePostProcessor`): the declaration the caret is on
 * or names, its value (a variable's or property's initializer, a function's body) put in place of each of its uses, the
 * receiver and the arguments of each put in place of `this` and the parameters, and the declaration then deleted, as one
 * change across the module's files. IntelliJ edits its tree and reformats what it put; this writes the same text as
 * edits.
 */
object KotlinInline {
    /**
     * IntelliJ's choices in its dialog: whether the declaration is kept once its uses are inlined (`INLINE_PROPERTY_KEEP`),
     * or only the use it was asked at is inlined ([only], "Inline this only and keep"), the declaration then kept.
     */
    class Options(val keep: Boolean = false, val only: Boolean = false)

    /** What is inlined: a declaration of the module's file [file], or a lambda or anonymous function called where it is written. */
    class Target internal constructor(
        internal val declaration: KtDeclaration, internal val file: Int,
        /** The use it was asked at, where it was asked at one: that file and where the name begins. */
        internal val reference: Pair<Int, Int>?,
        /**
         * A library's declaration: its source's analysis, which [file] names past the module's files, and the compiled
         * declaration the module's uses name. A library is inlined into its uses and kept, as it is read-only.
         */
        internal val library: KotlinAnalysis.Resolved? = null,
        internal val compiled: FirBasedSymbol<*>? = null,
    ) {
        internal val onReference: Boolean get() = reference != null

        /** Where the declaration's name is (or, unnamed, the declaration). */
        internal val declarationAt: Int get() = ((declaration as? KtNamedDeclaration)?.nameIdentifier ?: declaration).textRange.startOffset
        /** What the refactoring is called for it, as IntelliJ's dialog and messages call it. */
        val title: String get() = refactoringName(declaration)
    }

    /** How IntelliJ's dialog offers to inline [Target]: as [Options] each of [choices] makes (none: inlined at once), [uses] by file and range, [declared] where. */
    class Offer(val choices: List<Pair<String, Options>>, val uses: List<Pair<Int, IntRange>>, val declared: Pair<Int, IntRange>?)

    /** What the dialog offers for [target] (`KotlinInlinePropertyDialog`, `KotlinInlineFunctionDialog`). */
    fun offer(module: List<KotlinAnalysis.Resolved>, target: Target): Offer {
        val declaration = target.declaration
        val name = (declaration as? KtNamedDeclaration)?.nameIdentifier
        val declared = name?.let { target.file to (it.textRange.startOffset until it.textRange.endOffset) }
        if (declaration is KtFunctionLiteral || declaration is KtNamedFunction && name == null) {
            val call = lambdaCall(declaration as KtFunction)?.element
            return Offer(emptyList(), listOfNotNull(call?.let { target.file to (it.textRange.startOffset until it.textRange.endOffset) }), null)
        }
        val library = target.library
        val symbols = if (library != null) setOfNotNull(target.compiled) else module[target.file].declarations[declaration].orEmpty().map(KotlinUsages::original).toSet()
        // Its uses but its imports and its own name.
        val uses = KotlinUsages.usages(module, symbols)
            .filter { module[it.file].file.findElementAt(it.start)?.getStrictParentOfType<KtImportDirective>() == null }
            .map { it.file to (it.start until it.end) }.filter { it != declared }
        val kind = when {
            declaration is KtProperty && declaration.isLocal -> "variable"
            declaration is KtProperty -> "property"
            declaration is KtTypeAlias -> "type alias"
            else -> "function"
        }
        val property = declaration as? KtProperty
        // A local variable used once, or inlined from its declaration, is inlined at once (`simpleLocal`).
        if (property != null && property.isLocal && (!target.onReference || uses.size == 1)) return Offer(emptyList(), uses, declared)
        // A library's, which is read-only: its uses inlined, it kept.
        if (library != null) return Offer(listOf("Inline all and keep the $kind" to Options(keep = true), "Inline this only and keep the $kind" to Options(only = true)), uses, null)
        if (declaration is KtNamedFunction && recursive(module[target.file], declaration)) return Offer(listOf("Inline this only and keep the $kind" to Options(only = true)), uses, declared)
        val choices = ArrayList<Pair<String, Options>>()
        choices += "Inline all and remove the $kind" to Options()
        choices += "Inline all and keep the $kind" to Options(keep = true)
        if (target.onReference && uses.size > 1) choices += "Inline this only and keep the $kind" to Options(only = true)
        return Offer(choices, uses, declared)
    }

    /** What [find] found, or [why] it cannot be inlined; neither where there is nothing there to inline. */
    class Found(val target: Target?, val why: String?)

    /** What inlining made: each of the module's files' changes (null where it does not change), or [why] it cannot be made. */
    class Result(val changes: List<KotlinChange?>?, val texts: List<String>?, val why: String?) {
        /** Where in each of [texts] the code inlining wrote is. */
        internal var written: List<List<IntRange>> = emptyList()
    }

    /** The declaration to inline at [offset] of the module's file [file]: the one declared there, or the one named there. */
    fun find(
        module: List<KotlinAnalysis.Resolved>, file: Int, offset: Int,
        /** A library declaration's source, analysed ([KotlinAnalysis.librarySource]), where one is named. */
        library: (FirBasedSymbol<*>) -> Pair<KotlinAnalysis.Resolved, KtDeclaration>? = { null },
    ): Found {
        val resolved = module[file]
        lambdaAt(resolved.file, offset)?.let { function ->
            val why = if (lambdaCall(function) != null) null
            else "Inline Function refactoring cannot be applied to ${if (function is KtFunctionLiteral) "lambda expression" else "anonymous function"} without invocation"
            return Found(if (why == null) Target(function, file, null) else null, why)
        }
        val declared = declarationAt(resolved, offset)
        val name = if (declared == null) nameAt(resolved.file, offset) else null
        var source: Pair<KotlinAnalysis.Resolved, KtDeclaration>? = null
        var compiled: FirBasedSymbol<*>? = null
        val declaration = declared ?: run {
            name ?: return Found(null, null)
            val symbol = KotlinUsages.symbolOf(resolved, name) ?: return Found(null, null)
            (symbol.source as? KtPsiSourceElement)?.psi as? KtNamedDeclaration ?: run {
                // A library's, inlined from its source (`also`, `println`), as IntelliJ inlines a declaration with sources attached.
                source = library(KotlinUsages.original(symbol))
                compiled = KotlinUsages.original(symbol)
                source?.second as? KtNamedDeclaration
            } ?: return Found(null, null)
        }
        val index = source?.let { module.size } ?: module.indexOfFirst { it.file === declaration.containingFile }
        if (index < 0) return Found(null, null)
        val home = source?.first ?: module[index]
        val why = when (declaration) {
            is KtProperty -> if (declaration.name == null) return Found(null, null) else propertyRefusal(declaration)
            is KtNamedFunction -> if (declaration.nameIdentifier == null) return Found(null, null) else functionRefusal(home, declaration, declared == null)
            is KtTypeAlias -> if (declaration.getTypeReference()?.typeElement == null) return Found(null, null) else null
            else -> return Found(null, null)
        }
        return Found(if (why == null) Target(declaration, index, name?.let { file to it.textRange.startOffset }, source?.first, compiled) else null, why)
    }

    private fun declarationAt(resolved: KotlinAnalysis.Resolved, offset: Int): KtNamedDeclaration? {
        for (at in listOf(offset, offset - 1)) {
            val leaf = resolved.file.findElementAt(at) ?: continue
            if (leaf.node.elementType != KtTokens.IDENTIFIER) continue
            val declared = leaf.parent as? KtNamedDeclaration
            if (declared != null && declared.nameIdentifier === leaf) return declared
        }
        return null
    }

    /** The lambda whose `{` is at [offset], or the anonymous function whose `fun` is. */
    private fun lambdaAt(file: KtFile, offset: Int): KtFunction? {
        for (at in listOf(offset, offset - 1)) {
            val leaf = file.findElementAt(at) ?: continue
            val parent = leaf.parent
            if (leaf.node.elementType == KtTokens.LBRACE && parent is KtFunctionLiteral && parent.lBrace === leaf) return parent
            if (leaf.node.elementType == KtTokens.FUN_KEYWORD && parent is KtNamedFunction && parent.nameIdentifier == null) return parent
        }
        return null
    }

    /** A call of a lambda or anonymous function where it is written: [element] made of [call], the receiver written before it, the arguments. */
    internal class LambdaCall(val element: KtExpression, val call: KtCallExpression, val receiver: KtExpression?, val arguments: List<KtExpression>)

    /** The call of [function] where it is written (`(f)(a)`, `r.(f)(a)`, `(f).invoke(a)`; `KotlinInlineAnonymousFunctionProcessor.findCallExpression`), if it is called there. */
    internal fun lambdaCall(function: KtFunction): LambdaCall? {
        var outer: KtExpression = if (function is KtFunctionLiteral) function.parent as? KtLambdaExpression ?: return null else function
        while (outer.parent is KtParenthesizedExpression) outer = outer.parent as KtExpression
        fun arguments(call: KtCallExpression) = call.valueArguments.mapNotNull { it.getArgumentExpression() }
        val parent = outer.parent
        if (parent is KtCallExpression && parent.calleeExpression === outer) {
            val qualified = parent.getQualifiedExpressionForSelector()?.takeIf { it is KtDotQualifiedExpression }
            return LambdaCall(qualified ?: parent, parent, qualified?.receiverExpression, arguments(parent))
        }
        if (parent is KtDotQualifiedExpression && parent.receiverExpression === outer) {
            val call = parent.selectorExpression as? KtCallExpression ?: return null
            if ((call.calleeExpression as? KtSimpleNameExpression)?.getReferencedName() == "invoke") return LambdaCall(parent, call, null, arguments(call))
        }
        return null
    }

    private fun nameAt(file: KtFile, offset: Int): KtSimpleNameExpression? {
        for (at in listOf(offset, offset - 1)) {
            val leaf = file.findElementAt(at) ?: continue
            if (leaf.node.elementType != KtTokens.IDENTIFIER) continue
            (leaf.parent as? KtSimpleNameExpression)?.let { return it }
        }
        return null
    }

    private fun refactoringName(declaration: KtDeclaration) = when (declaration) {
        is KtProperty -> "Inline Property"
        is KtTypeAlias -> "Inline Type Alias"
        else -> "Inline Function"
    }

    /** Why IntelliJ's `AbstractKotlinInlinePropertyHandler` refuses [property] before looking at its uses. */
    private fun propertyRefusal(property: KtProperty): String? {
        val getter = property.getter?.takeIf { it.hasBody() }
        val setter = property.setter?.takeIf { it.hasBody() }
        val hasBody = property.hasDelegateExpressionOrInitializer() || getter != null || setter != null
        if (!hasBody) {
            if (property.hasModifier(KtTokens.ABSTRACT_KEYWORD) || (property.containingClassOrObject as? KtClass)?.isInterface() == true && property.getter?.hasBody() != true) return "Inline Property refactoring cannot be applied to abstract declaration"
            if (property.hasModifier(KtTokens.EXPECT_KEYWORD) || property.containingClassOrObject?.hasModifier(KtTokens.EXPECT_KEYWORD) == true) {
                return "Inline Property refactoring cannot be applied to expect declaration"
            }
        }
        if ((getter != null || setter != null) && property.initializer != null) return "Cannot inline property with accessor(s) and backing field"
        return null
    }

    /** Why IntelliJ's `KotlinInlineFunctionHandler` refuses [function] before looking at its uses. */
    private fun functionRefusal(resolved: KotlinAnalysis.Resolved, function: KtNamedFunction, onReference: Boolean): String? {
        if (!function.hasBody()) {
            return when {
                function.hasModifier(KtTokens.ABSTRACT_KEYWORD) || (function.containingClassOrObject as? KtClass)?.isInterface() == true -> "Inline Function refactoring cannot be applied to abstract declaration"
                function.hasModifier(KtTokens.EXPECT_KEYWORD) || function.containingClassOrObject?.hasModifier(KtTokens.EXPECT_KEYWORD) == true -> "Inline Function refactoring cannot be applied to expect declaration"
                else -> "Inline Function refactoring cannot be applied: no sources attached"
            }
        }
        if (!onReference && recursive(resolved, function)) return CANNOT + "Inline recursive function is supported only on references"
        return null
    }

    /** Whether [function]'s body calls it. */
    private fun recursive(resolved: KotlinAnalysis.Resolved, function: KtNamedFunction): Boolean {
        val own = resolved.declarations[function].orEmpty().map(KotlinUsages::original).toSet()
        var found = false
        function.bodyExpression?.accept(object : KtTreeVisitorVoid() {
            override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                if (KotlinUsages.symbolOf(resolved, expression) in own) found = true
                super.visitSimpleNameExpression(expression)
            }
        })
        return found
    }

    /**
     * Inlines [target] into each of its uses, as IntelliJ's test inlines it (every use, the declaration then deleted
     * unless [Options.keep]); then each lambda or anonymous function the inlined code calls where it is written
     * (`InlinePostProcessor`'s `removeRedundantLambdasAndAnonymousFunctions`), the files [reanalyse]d after each.
     */
    fun inline(
        module: List<KotlinAnalysis.Resolved>, target: Target, options: Options = Options(),
        reanalyse: (List<String>) -> List<KotlinAnalysis.Resolved>? = { null },
    ): Result {
        // A library's declaration: inlined with its source's analysis after the module's files, that source kept as it is.
        target.library?.let { library ->
            val inner = Target(target.declaration, module.size, target.reference, null, target.compiled)
            val made = inline(module + library, inner, Options(keep = true, only = options.only)) { texts -> reanalyse(texts.dropLast(1))?.plus(library) }
            return Result(made.changes?.take(module.size), made.texts?.take(module.size), made.why).also { it.written = made.written.take(module.size) }
        }
        val originals = module.map { it.file.text }
        val (first, converted) = inlined(module, target, options, reanalyse)
        var texts = first.texts ?: return first
        var written = if (converted == null) first.written
        else first.written.indices.map { i -> converted[i].map { moved(it, first.changes!![i]) } + first.written[i] }
        var cachedTexts: List<String>? = null
        var cachedResolved: List<KotlinAnalysis.Resolved>? = null
        fun current(): List<KotlinAnalysis.Resolved>? {
            if (cachedTexts == texts) return cachedResolved
            val built = reanalyse(texts) ?: return null
            cachedTexts = texts.toList()
            cachedResolved = built
            return built
        }
        // Each pass inlines one call, as each changes the code the others are in; a lambda's calls are as many as the code has.
        while (true) {
            val again = current() ?: break
            val next = calledLambdaIn(again, written) ?: break
            val made = Inliner(again, next, Options()).run()
            texts = made.texts ?: break
            written = written.indices.map { i -> written[i].map { moved(it, made.changes!![i]) } + made.written[i] }
        }
        // Each type argument list the code has that a call infers the same without (`RemoveExplicitTypeArgumentsIntention`), left out.
        val kept = HashSet<Pair<Int, Int>>()
        while (true) {
            val again = current() ?: break
            val (i, list) = typeArgumentsIn(again, written, kept) ?: break
            val call = list.parent as KtCallExpression
            val before = typeArgumentsOf(again[i], call)
            val start = list.textRange.startOffset
            val end = list.textRange.endOffset
            val without = texts.toMutableList().also { it[i] = it[i].removeRange(start, end) }
            val after = if (before == null) null else reanalyse(without)
            val same = after?.get(i)?.file?.findElementAt(start - 1)?.getStrictParentOfType<KtCallExpression>()?.let { typeArgumentsOf(after[i], it) }
            if (before == null || same != before) { kept += i to start; continue }
            val change = KotlinChange(listOf(KotlinEdit(start, end, "")))
            written = written.indices.map { f -> if (f == i) written[f].map { moved(it, change) } else written[f] }
            val shifted = kept.map { (f, at) -> if (f == i && at > start) f to at - (end - start) else f to at }
            kept.clear()
            kept += shifted
            texts = without
            cachedTexts = without.toList()
            cachedResolved = after
        }
        // Each lambda the code gives a call as its last argument, after the parentheses (`moveLambdaOutsideParentheses`).
        while (true) {
            val again = current() ?: break
            val (i, edit) = lambdaToMove(again, written) ?: break
            val change = KotlinChange(listOf(edit))
            texts = texts.toMutableList().also { it[i] = KotlinChanges.apply(it[i], change) }
            written = written.indices.map { f -> if (f == i) written[f].map { moved(it, change) } else written[f] }
        }
        // Each `this.` / `this@label.` the code was given that the call names the same without, left out.
        current()?.let { again ->
            val candidates = labelledReceivers(again, written)
            if (candidates.all { it.isEmpty() }) return@let
            val all = candidates.map { list -> if (list.isEmpty()) null else KotlinChange(list.map { it.edit }) }
            val without = texts.mapIndexed { i, t -> all[i]?.let { KotlinChanges.apply(t, it) } ?: t }
            val after = reanalyse(without) ?: return@let
            val kept = keptOut(after, candidates, all).map { list -> if (list.isEmpty()) null else KotlinChange(list.map { it.edit }) }
            texts = texts.mapIndexed { i, t -> kept[i]?.let { KotlinChanges.apply(t, it) } ?: t }
            written = written.indices.map { f -> written[f].map { moved(it, kept[f]) } }
            if (texts == without) {
                cachedTexts = without.toList()
                cachedResolved = after
            }
        }
        if (texts.any { '@' in it }) current()?.let { again ->
            val labels = redundantLabels(again, written)
            texts = texts.mapIndexed { i, t -> labels[i]?.let { KotlinChanges.apply(t, it) } ?: t }
            written = written.indices.map { f -> written[f].map { moved(it, labels[f]) } }
        }
        if (converted == null && texts == first.texts) return first
        // One change for each file: what lies between what its text begins and ends with unchanged.
        val changes = originals.indices.map { i ->
            val old = originals[i]
            val new = texts[i]
            if (old == new) return@map null
            val prefix = old.commonPrefixWith(new).length
            val suffix = minOf(old.length, new.length).let { n -> var k = 0; while (k < n - prefix && old[old.length - 1 - k] == new[new.length - 1 - k]) k++; k }
            KotlinChange(listOf(KotlinEdit(prefix, old.length - suffix, new.substring(prefix, new.length - suffix))))
        }
        return Result(changes, texts, null)
    }

    /**
     * [target] inlined into its uses, its callable references made lambdas first (`ConvertReferenceToLambda`), whose calls
     * are then inlined as any; and where in the texts before it those lambdas were, where there are any. Apart, so nothing
     * of the module analysed for it is held while the ones after are.
     */
    private fun inlined(
        module: List<KotlinAnalysis.Resolved>, target: Target, options: Options, reanalyse: (List<String>) -> List<KotlinAnalysis.Resolved>?,
    ): Pair<Result, List<List<IntRange>>?> {
        val (texts, ranges, moved) = referencesAsLambdas(module, target, options) ?: return Inliner(module, target, options).run() to null
        val converted = reanalyse(texts)?.let { again ->
            val declaration = moved(target.declarationAt)?.let { declarationAt(again[target.file], it) } ?: return@let null
            val reference = target.reference?.let { (file, at) -> file to (moved(at) ?: return@let null) }
            Inliner(again, Target(declaration, target.file, reference, null, target.compiled), options)
        } ?: return Inliner(module, target, options).run() to null
        return converted.run() to ranges
    }

    /**
     * The texts with each callable reference to [target] that a lambda can stand for (`::f`, `a::f`, `A::p`) made one,
     * as IntelliJ's inline converts them (`ConvertReferenceToLambdaIntention`): `{ f(it) }` where it is given a type, else
     * `{ x: Int -> f(x) }`; where in each text the lambdas are; and where an offset of the target's file is once they
     * are (null inside one). Its `a[i]`, `a[i] = v` and `a(x)` uses, where it is that `get`, `set` or `invoke`, are made calls by its name
     * the same way. Null where there is none.
     */
    private fun referencesAsLambdas(module: List<KotlinAnalysis.Resolved>, target: Target, options: Options): Triple<List<String>, List<List<IntRange>>, (Int) -> Int?>? {
        val declaration = target.declaration as? KtCallableDeclaration ?: return null
        if (declaration !is KtNamedFunction && declaration !is KtProperty) return null
        val home = module[target.file]
        val symbols = home.declarations[declaration].orEmpty().map(KotlinUsages::original).toSet()
        val symbol = symbols.firstNotNullOfOrNull { it as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> } ?: return null
        val edits = module.map { ArrayList<KotlinEdit>() }
        for (usage in KotlinUsages.usages(module, symbols)) {
            if (options.only && target.reference != (usage.file to usage.start)) continue
            val resolved = module[usage.file]
            val name = resolved.file.findElementAt(usage.start)?.parent as? KtSimpleNameExpression ?: continue
            val reference = name.parent as? KtCallableReferenceExpression ?: continue
            if (reference.callableReference !== name || expectsReflection(resolved, reference)) continue
            val text = lambdaFor(resolved, reference, declaration, symbol) ?: continue
            edits[usage.file] += KotlinEdit(reference.textRange.startOffset, reference.textRange.endOffset, text)
        }
        // Its uses as `a[i]` and `a[i] = v` made calls by its name (`OperatorToFunctionConverter`), inlined as any.
        if (declaration is KtNamedFunction && declaration.name.let { it == "get" || it == "set" || it == "invoke" }) for ((i, resolved) in module.withIndex()) {
            for ((use, used) in resolved.operatorUses) {
                if (used.none { KotlinUsages.original(it) in symbols }) continue
                if (options.only && target.reference != (i to use.textRange.startOffset)) continue
                // `a(x)` made `a.invoke(x)`.
                if (declaration.name == "invoke") {
                    val call = use as? KtCallExpression ?: use.parent as? KtCallExpression ?: use.parent?.parent as? KtCallExpression ?: continue
                    val callee = call.calleeExpression ?: continue
                    val at = callee.textRange.endOffset
                    if (edits[i].none { it.start < at && at < it.end }) edits[i] += KotlinEdit(at, at, ".invoke")
                    continue
                }
                val assignment = (use.parent as? KtBinaryExpression)?.takeIf { it.operationToken == KtTokens.EQ && it.left is KtArrayAccessExpression }
                val access = assignment?.left as? KtArrayAccessExpression ?: use.parent as? KtArrayAccessExpression ?: continue
                val array = access.arrayExpression ?: continue
                val setter = access.parent is KtBinaryExpression && (access.parent as KtBinaryExpression).let { it.left === access && it.operationToken == KtTokens.EQ }
                val arguments = access.indexExpressions.map { it.text } + listOfNotNull(if (setter) ((assignment ?: access.parent as KtBinaryExpression).right?.text ?: continue) else null)
                val receiver = if (array is KtSimpleNameExpression || array is KtQualifiedExpression || array is KtCallExpression || array is KtArrayAccessExpression ||
                    array is KtParenthesizedExpression || array is KtThisExpression || array is KtConstantExpression || array is KtStringTemplateExpression) array.text else "(${array.text})"
                val whole: KtExpression = if (setter) access.parent as KtBinaryExpression else access
                if (edits[i].any { it.start < whole.textRange.endOffset && whole.textRange.startOffset < it.end }) continue
                edits[i] += KotlinEdit(whole.textRange.startOffset, whole.textRange.endOffset, "$receiver.${if (setter) "set" else "get"}(${arguments.joinToString(", ")})")
            }
        }
        if (edits.all { it.isEmpty() }) return null
        val texts = module.indices.map { i -> if (edits[i].isEmpty()) module[i].file.text else KotlinChanges.apply(module[i].file.text, KotlinChange(edits[i].sortedBy(KotlinEdit::start))) }
        val ranges = edits.map { list ->
            var delta = 0
            list.sortedBy(KotlinEdit::start).map { e -> ((e.start + delta) until (e.start + delta + e.text.length)).also { delta += e.text.length - (e.end - e.start) } }
        }
        val own = edits[target.file].sortedBy(KotlinEdit::start)
        val moved = { at: Int ->
            if (own.any { at > it.start && at < it.end }) null
            else at + own.filter { it.end <= at }.sumOf { it.text.length - (it.end - it.start) }
        }
        return Triple(texts, ranges, moved)
    }

    /** The lambda that stands for [reference] to [declaration] ([referencesAsLambdas]); null where its types are not known. */
    private fun lambdaFor(resolved: KotlinAnalysis.Resolved, reference: KtCallableReferenceExpression, declaration: KtCallableDeclaration, symbol: org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>): String? {
        val types = KotlinTypeText(resolved)
        fun text(type: org.jetbrains.kotlin.fir.types.ConeKotlinType?): String? =
            type?.takeIf { it !is org.jetbrains.kotlin.fir.types.ConeErrorType }?.let { types.render(types.approximate(it)) }
        val receiver = reference.receiverExpression
        // A class named before `::`: what it is called on is the lambda's first parameter, but for an object (a companion's
        // class) or an expression, which is what it is called on.
        val receiverSymbol = (receiver as? KtNameReferenceExpression ?: (receiver as? KtDotQualifiedExpression)?.selectorExpression as? KtNameReferenceExpression)?.let { resolved.references[it] }
        val unbound = receiver != null && receiverSymbol is org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol &&
            receiverSymbol.classKind != org.jetbrains.kotlin.descriptors.ClassKind.OBJECT && receiver !in resolved.companionQualifiers
        val parameters = ArrayList<Pair<String, String?>>()
        if (unbound) parameters += ((receiverSymbol as org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol).name.asString().replaceFirstChar { it.lowercase() }) to receiver!!.text
        val function = declaration as? KtNamedFunction
        if (function != null) for ((i, p) in function.valueParameters.withIndex()) {
            val type = (symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol<*>)?.valueParameterSymbols?.getOrNull(i)?.resolvedReturnType
            parameters += (p.name ?: return null) to (text(type) ?: return null)
        }
        val expected = reference.parent is KtValueArgument || (reference.parent as? KtProperty)?.typeReference != null
        // Given where a function with a receiver is expected (`apply(::f)`), its first parameter is that receiver, `this`.
        val call = (reference.parent as? KtValueArgument)?.getStrictParentOfType<KtCallElement>()
        val mapping = (call?.let { resolved.argumentCalls[it] }?.argumentList as? org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList)?.mapping
        val expectedType = mapping?.entries?.firstOrNull { (it.key.source as? KtPsiSourceElement)?.psi === reference }?.value?.returnTypeRef
            ?.let { (it as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType }
        val withReceiver = expectedType != null && expectedType.isExtensionFunctionType && parameters.isNotEmpty()
        val single = expected && parameters.size == 1 && !withReceiver
        val names = when {
            withReceiver -> listOf("this") + parameters.drop(1).let { rest -> if (rest.size == 1) listOf("it") else rest.map { it.first } }
            single -> listOf("it")
            else -> parameters.map { it.first }
        }
        val name = reference.callableReference.text
        val target = when {
            unbound -> "${names.first()}."
            receiver != null -> "${receiver.text}."
            else -> ""
        }
        val arguments = if (unbound) names.drop(1) else names
        val body = target + name + if (function != null) arguments.joinToString(", ", "(", ")") else ""
        val head = when {
            single || parameters.isEmpty() || withReceiver && parameters.size <= 2 -> ""
            withReceiver -> names.drop(1).joinToString(", ") + " -> "
            expected -> names.joinToString(", ") + " -> "
            else -> parameters.joinToString(", ") { "${it.first}: ${it.second}" } + " -> "
        }
        return "{ $head$body }"
    }

    /** Whether [reference] is given where a `kotlin.reflect` type is expected, which a lambda cannot stand for (`findCallableConflictForUsage`). */
    private fun expectsReflection(resolved: KotlinAnalysis.Resolved, reference: KtCallableReferenceExpression): Boolean {
        val call = reference.getStrictParentOfType<KtValueArgument>()?.getStrictParentOfType<KtCallElement>() ?: return false
        val fir = resolved.argumentCalls[call] ?: return false
        val mapping = (fir.argumentList as? org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList)?.mapping ?: return false
        val parameter = mapping.entries.firstOrNull { (it.key.source as? KtPsiSourceElement)?.psi === reference }?.value ?: return false
        val type = (parameter.returnTypeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType as? org.jetbrains.kotlin.fir.types.ConeClassLikeType ?: return false
        return type.lookupTag.classId.packageFqName.asString() == "kotlin.reflect"
    }

    /** A lambda within [written] given as a call's last argument in its parentheses, and the edit that puts it after them. */
    private fun lambdaToMove(module: List<KotlinAnalysis.Resolved>, written: List<List<IntRange>>): Pair<Int, KotlinEdit>? {
        for ((i, resolved) in module.withIndex()) {
            val ranges = written.getOrNull(i).orEmpty()
            if (ranges.isEmpty()) continue
            var found: KotlinEdit? = null
            resolved.file.accept(object : KtTreeVisitorVoid() {
                override fun visitCallExpression(call: KtCallExpression) {
                    if (found != null) return
                    val list = call.valueArgumentList
                    val last = list?.arguments?.lastOrNull()
                    val lambda = last?.getArgumentExpression() as? KtLambdaExpression
                    // Not where another argument is a lambda too, nor in a delegation's expression (`run({ })`, as IntelliJ writes it there).
                    if (list != null && lambda != null && !last.isNamed() && call.lambdaArguments.isEmpty() &&
                        list.arguments.dropLast(1).none { it.getArgumentExpression() is KtLambdaExpression } && call.getStrictParentOfType<KtDelegatedSuperTypeEntry>() == null && functionExpected(resolved, call, lambda) &&
                        ranges.any { lambda.textRange.startOffset >= it.first && lambda.textRange.endOffset <= it.last + 1 }) {
                        val previous = list.arguments.getOrNull(list.arguments.size - 2)
                        found = if (previous == null) KotlinEdit(list.textRange.startOffset, list.textRange.endOffset, " ${lambda.text}")
                        else KotlinEdit(previous.textRange.endOffset, list.textRange.endOffset, ") ${lambda.text}")
                        return
                    }
                    super.visitCallExpression(call)
                }
            })
            found?.let { return i to it }
        }
        return null
    }

    /** Whether [argument], given to [call], goes to a parameter of a function type, or one not known (`println({ 4 })` keeps its parentheses, as `canMoveLambdaOutsideParentheses`). */
    internal fun functionExpected(resolved: KotlinAnalysis.Resolved, call: KtCallExpression, argument: KtExpression): Boolean {
        val mapping = (resolved.argumentCalls[call]?.argumentList as? org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList)?.mapping ?: return true
        val parameter = mapping.entries.firstOrNull { (it.key.source as? KtPsiSourceElement)?.psi.let { psi -> psi === argument || argument is KtLambdaExpression && psi === argument.functionLiteral } }?.value ?: return true
        val type = (parameter.returnTypeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType ?: return true
        if (type is org.jetbrains.kotlin.fir.types.ConeTypeParameterType) return true
        val id = (type as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId ?: return true
        return id.packageFqName.asString().let { it == "kotlin" || it == "kotlin.coroutines" } && Regex("(Suspend)?Function[0-9]+").matches(id.shortClassName.asString())
    }

    /**
     * How `this` bound to [bound] (a class, or a function's, property's or lambda's receiver) is written at [at]: `this`
     * where it is the receiver nearest (unless [labelled]), else with the label of what it is (`this@foo`); null where [at] is not inside it.
     */
    internal fun thisText(resolved: KotlinAnalysis.Resolved, at: PsiElement, bound: FirBasedSymbol<*>, labelled: Boolean = false): String? {
        val target = (bound as? org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol)?.containingDeclarationSymbol ?: bound
        var nearest = true
        for (p in at.parents) {
            val symbol = when (p) {
                is KtFunctionLiteral -> (resolved.declarations[p].orEmpty() + resolved.declarations[p.parent].orEmpty())
                    .firstOrNull { it is org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol && it.fir.receiverParameter != null }
                is KtNamedFunction, is KtProperty -> if ((p as KtCallableDeclaration).receiverTypeReference != null) resolved.declarations[p]?.firstOrNull() else null
                is KtClassOrObject -> resolved.declarations[p]?.firstOrNull()
                else -> null
            } ?: continue
            if (symbol === target || symbol is org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol && (symbol.getterSymbol === target || symbol.setterSymbol === target)) {
                if (nearest && !labelled) return "this"
                val label = when (p) {
                    is KtFunctionLiteral -> (p.parent.parent as? KtLabeledExpression)?.getLabelName()
                        ?: ((p.parent.parent as? KtValueArgument ?: p.parent.parent as? KtLambdaArgument)?.parent?.let { it as? KtCallExpression ?: it.parent as? KtCallExpression })?.calleeExpression?.text
                    is KtNamedDeclaration -> p.name
                    else -> null
                } ?: return null
                return "this@$label"
            }
            nearest = false
        }
        return null
    }

    /** The edits that leave out a `this` label within [written] that names the receiver nearest (`RemoveRedundantLabel`), by file. */
    private fun redundantLabels(module: List<KotlinAnalysis.Resolved>, written: List<List<IntRange>>): List<KotlinChange?> = module.mapIndexed { i, resolved ->
        val ranges = written.getOrNull(i).orEmpty()
        val edits = ArrayList<KotlinEdit>()
        if (ranges.isNotEmpty()) resolved.file.accept(object : KtTreeVisitorVoid() {
            override fun visitThisExpression(expression: KtThisExpression) {
                val label = expression.getTargetLabel()
                val bound = resolved.thisBound[expression]
                if (label != null && bound != null && ranges.any { expression.textRange.startOffset >= it.first && expression.textRange.endOffset <= it.last + 1 } &&
                    thisText(resolved, expression, bound) == "this") edits += KotlinEdit(label.textRange.startOffset, label.textRange.endOffset, "")
                super.visitThisExpression(expression)
            }
        })
        if (edits.isEmpty()) null else KotlinChange(edits.sortedBy(KotlinEdit::start))
    }

    /**
     * The `this@label.` within [written] before a member that, left out, still names it on the same
     * receiver (the reference shortener's `this@foo.baz()` to `baz()`): what to leave out, by file, and for each, where
     * the name is, what it names and where what the receiver is bound to is declared.
     */
    private class LabelledReceiver(val edit: KotlinEdit, val name: Int, val names: String, val bound: Int)

    private fun labelledReceivers(module: List<KotlinAnalysis.Resolved>, written: List<List<IntRange>>): List<List<LabelledReceiver>> = module.mapIndexed { i, resolved ->
        val ranges = written.getOrNull(i).orEmpty()
        val out = ArrayList<LabelledReceiver>()
        if (ranges.isNotEmpty()) resolved.file.accept(object : KtTreeVisitorVoid() {
            override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
                val receiver = expression.receiverExpression as? KtThisExpression
                val selector = expression.selectorExpression
                val name = (selector as? KtCallExpression)?.calleeExpression as? KtSimpleNameExpression ?: selector as? KtSimpleNameExpression
                // A `this` labelled before a member; one without a label before anything it calls on it that is seen there
                // (a superclass's private member is read on `this` only, the reference shortener leaves that one).
                if (receiver != null && name != null && seen(resolved, name) && (receiver.getTargetLabel() == null || member(resolved, name)) && ranges.any { expression.textRange.startOffset >= it.first && expression.textRange.endOffset <= it.last + 1 }) {
                    val names = described(resolved, name)
                    val bound = resolved.thisBound[receiver]?.let(::declaredAt)
                    if (names != null && bound != null) out += LabelledReceiver(KotlinEdit(receiver.textRange.startOffset, selector!!.textRange.startOffset, ""), selector.textRange.startOffset, names, bound)
                }
                super.visitDotQualifiedExpression(expression)
            }
        })
        out
    }

    /** Whether what [name] names is seen where it is: not private, or private to a class (or file) it is in. */
    private fun seen(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): Boolean {
        val symbol = resolved.calls[name.parent as? KtCallExpression ?: name] ?: resolved.calls[name] ?: resolved.references[name]
        val declaration = (symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.fir ?: return true
        if (declaration.status.visibility != org.jetbrains.kotlin.descriptors.Visibilities.Private) return true
        val psi = (symbol.source as? KtPsiSourceElement)?.psi ?: return false
        val owner = (psi as? KtDeclaration)?.containingClassOrObject ?: return psi.containingFile == name.containingFile
        return PsiTreeUtil.isAncestor(owner, name, false)
    }

    /** Whether [name] names a member (not an extension), which the reference shortener reads without its receiver. */
    private fun member(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): Boolean {
        // A value called (`builder()`, its `invoke`): the value, not what it calls.
        val symbol = resolved.references[name] as? org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol<*>
            ?: resolved.calls[name.parent as? KtCallExpression ?: name] ?: resolved.calls[name] ?: resolved.references[name]
        return (symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.let { it.receiverParameterSymbol == null && it.dispatchReceiverType != null } == true
    }

    /** What [name] names, as a text that stays the same once the code is analysed again. */
    private fun described(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): String? {
        val symbol = resolved.calls[name.parent as? KtCallExpression ?: name] ?: resolved.calls[name] ?: resolved.references[name] ?: return null
        return (symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.callableId?.toString()?.plus("@" + declaredAt(symbol))
    }

    /** Where [symbol] is declared in its file, or -1 where it is not in source. */
    private fun declaredAt(symbol: FirBasedSymbol<*>): Int {
        val owner = (symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol)?.containingDeclarationSymbol ?: symbol
        return (owner.source as? KtPsiSourceElement)?.psi?.textRange?.startOffset ?: -1
    }

    /** Of [candidates] in the texts made, the ones that, left out in [again] (the texts with all of them left out), name the same on the same receiver. */
    private fun keptOut(again: List<KotlinAnalysis.Resolved>, candidates: List<List<LabelledReceiver>>, changes: List<KotlinChange?>): List<List<LabelledReceiver>> = candidates.mapIndexed { i, list ->
        list.filter { c ->
            val at = moved(c.name..c.name, changes[i]).first
            val leaf = again[i].file.findElementAt(at) ?: return@filter false
            val name = leaf.parent as? KtSimpleNameExpression ?: return@filter false
            val receivers = again[i].implicitReceivers[name].orEmpty() + again[i].implicitReceivers[name.parent].orEmpty()
            val bound = receivers.map { declaredAt(it.calleeReference.boundSymbol ?: return@map -2) }
            described(again[i], name)?.substringBefore('@') == c.names.substringBefore('@') && moved(c.bound..c.bound, changes[i]).first in bound
        }
    }

    /** The first lambda or anonymous function called where it is written within [written], the code inlining wrote. */
    private fun calledLambdaIn(module: List<KotlinAnalysis.Resolved>, written: List<List<IntRange>>): Target? {
        for ((i, resolved) in module.withIndex()) {
            val ranges = written.getOrNull(i).orEmpty()
            if (ranges.isEmpty()) continue
            var found: KtFunction? = null
            resolved.file.accept(object : KtTreeVisitorVoid() {
                override fun visitElement(element: PsiElement) {
                    if (found != null) return
                    val function = element as? KtFunction
                    if (function != null && (function is KtFunctionLiteral || function is KtNamedFunction && function.nameIdentifier == null && function.hasBody())) {
                        val call = lambdaCall(function)?.element?.textRange
                        if (call != null && ranges.any { call.startOffset >= it.first && call.endOffset <= it.last + 1 }) { found = function; return }
                    }
                    super.visitElement(element)
                }
            })
            found?.let { return Target(it, i, null) }
        }
        return null
    }

    /** The last type argument list of a call within [written] that is not one [kept], inner before outer as IntelliJ goes through them (`listOf<String>()` in `Foo<List<String>>(...)`). */
    private fun typeArgumentsIn(module: List<KotlinAnalysis.Resolved>, written: List<List<IntRange>>, kept: Set<Pair<Int, Int>>): Pair<Int, KtTypeArgumentList>? {
        for ((i, resolved) in module.withIndex()) {
            val ranges = written.getOrNull(i).orEmpty()
            if (ranges.isEmpty()) continue
            var found: KtTypeArgumentList? = null
            resolved.file.accept(object : KtTreeVisitorVoid() {
                override fun visitTypeArgumentList(list: KtTypeArgumentList) {
                    val range = list.textRange
                    if (list.parent is KtCallExpression && (i to range.startOffset) !in kept &&
                        ranges.any { range.startOffset >= it.first && range.endOffset <= it.last + 1 }) found = list
                    super.visitTypeArgumentList(list)
                }
            })
            found?.let { return i to it }
        }
        return null
    }

    /** The type arguments [call] is resolved with (written or inferred), as code; null where one is not known. */
    /** Whether [type] is or holds a type inference could not give. */
    private fun failed(type: org.jetbrains.kotlin.fir.types.ConeKotlinType): Boolean =
        type is org.jetbrains.kotlin.fir.types.ConeErrorType || type is org.jetbrains.kotlin.fir.types.ConeTypeVariableType ||
            type.typeArguments.any { (it as? org.jetbrains.kotlin.fir.types.ConeKotlinType ?: (it as? org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection)?.type)?.let(::failed) == true }

    private fun typeArgumentsOf(resolved: KotlinAnalysis.Resolved, call: KtCallExpression): List<String>? {
        val fir = resolved.functionCalls[call] ?: return null
        val text = KotlinTypeText(resolved)
        return fir.typeArguments.map { a ->
            val type = ((a as? org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance)?.typeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType ?: return null
            if (failed(type)) return null
            text.render(type)
        }
    }

    /** Where [range] of a text is once [change] is made to it: what a change replaces part of it grows it to the change's text. */
    private fun moved(range: IntRange, change: KotlinChange?): IntRange {
        if (change == null) return range
        fun at(position: Int, end: Boolean): Int {
            var delta = 0
            for (edit in change.edits) {
                if (edit.end <= position && !(end && edit.start == position && edit.end == position)) delta += edit.text.length - (edit.end - edit.start)
                else if (edit.start < position) return edit.start + delta + if (end) edit.text.length else 0
            }
            return position + delta
        }
        return at(range.first, false) until at(range.last + 1, true)
    }

    private class Inliner(val module: List<KotlinAnalysis.Resolved>, val target: Target, val options: Options) {
        val declaration = target.declaration
        val home = module[target.file]
        val factory = KtPsiFactory(declaration.project, markGenerated = false)
        val edits = module.map { ArrayList<KotlinEdit>() }
        val imports = module.map { LinkedHashSet<org.jetbrains.kotlin.name.FqName>() }
        val aliasImports = module.map { LinkedHashSet<String>() }
        val deletedImports = module.map { ArrayList<KtImportDirective>() }
        val symbols: Set<FirBasedSymbol<*>> = home.declarations[declaration].orEmpty().map(KotlinUsages::original).toSet() + setOfNotNull(target.compiled)

        /** Whether what is inlined is a lambda or an anonymous function, called where it is written. */
        val lambda = declaration is KtFunctionLiteral || declaration is KtNamedFunction && declaration.nameIdentifier == null
        val anonymous = symbols.firstNotNullOfOrNull { it as? org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol }

        /** The class whose `this` the declaration's code reads where it has no receiver of its own: the one it is a member of (none for a lambda, whose code stays where it is). */
        val owner: KtClassOrObject? = if (lambda) null else declaration.containingClassOrObject
        val ownerSymbol: FirBasedSymbol<*>? = owner?.let { home.declarations[it]?.firstOrNull() }

        /** Whether the declaration has a receiver of its own (an extension, a lambda with a receiver), which a use's receiver is. */
        val extension = if (anonymous != null) anonymous.fir.receiverParameter != null else (declaration as? KtCallableDeclaration)?.receiverTypeReference != null

        fun run(): Result = when {
            lambda -> runLambda(declaration as KtFunction)
            declaration is KtNamedFunction -> runFunction(declaration)
            declaration is KtTypeAlias -> runTypeAlias(declaration)
            else -> runProperty(declaration as KtProperty)
        }

        /**
         * Inlines a type alias (`KotlinInlineTypeAliasHandler`): the type it stands for in place of each use, its type
         * parameters given the use's arguments; where it is called (a constructor, `A()`) or names a class otherwise, the
         * class the type is; what the type names imported where a use is in another package.
         */
        fun runTypeAlias(alias: KtTypeAlias): Result {
            val type = alias.getTypeReference()!!.typeElement!!
            val parameters = alias.typeParameters.mapNotNull { it.name }
            // Its own type parameters' uses in the type.
            val parameterUses = ArrayList<Pair<KtUserType, Int>>()
            type.accept(object : KtTreeVisitorVoid() {
                override fun visitUserType(userType: KtUserType) {
                    val i = parameters.indexOf(userType.referencedName)
                    if (userType.qualifier == null && userType.typeArgumentList == null && i >= 0) parameterUses += userType to i
                    super.visitUserType(userType)
                }
            })
            val cone = home.types[alias.getTypeReference()]
            /** The type's text, its parameters given [arguments] (left as they are where there are none). */
            fun expanded(arguments: List<String>?): String {
                val start = type.textRange.startOffset
                val out = StringBuilder(type.text)
                for ((use, i) in parameterUses.sortedByDescending { it.first.textRange.startOffset }) {
                    val argument = arguments?.getOrNull(i) ?: continue
                    out.replace(use.textRange.startOffset - start, use.textRange.endOffset - start, argument)
                }
                return out.toString()
            }
            // The class a call or a name stands for: the type's, without its arguments.
            val head = (type as? KtUserType)?.let { t -> t.referenceExpression?.let { r -> t.text.substring(0, r.textRange.endOffset - t.textRange.startOffset) } }
            val function = type is KtFunctionType
            // Its uses as a constructor (`X()`), which name the class's constructor, through it.
            val constructed = module.indices.flatMap { index ->
                val resolved = module[index]
                val out = ArrayList<Pair<Int, KtSimpleNameExpression>>()
                resolved.file.accept(object : KtTreeVisitorVoid() {
                    override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                        if (expression.getReferencedName() == alias.name) {
                            val call = (expression.parent as? KtCallExpression)?.takeIf { it.calleeExpression === expression }
                            val symbol = resolved.calls[call ?: expression] ?: resolved.references[expression]
                            if ((symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol)?.typeAliasConstructorInfo?.typeAliasSymbol?.let { it in symbols } == true) out += index to expression
                        }
                        super.visitSimpleNameExpression(expression)
                    }
                })
                out
            }
            val uses = references()
            for ((index, name) in uses + constructed.filter { c -> uses.none { it.second === c.second } }) {
                if (name.getStrictParentOfType<KtImportDirective>() != null) continue
                if (options.only && target.reference != (index to name.textRange.startOffset)) continue
                val userType = name.parent as? KtUserType
                if (userType != null) {
                    val text = expanded(userType.typeArguments.map { it.text })
                    // A function type where it is made nullable, or where it is a function type's receiver, in parentheses.
                    val holder = userType.parent
                    val wrapped = function && (holder is KtNullableType || holder is KtTypeReference && holder.parent is KtFunctionTypeReceiver)
                    edits[index] += KotlinEdit(userType.textRange.startOffset, userType.textRange.endOffset, if (wrapped) "($text)" else text)
                } else {
                    edits[index] += KotlinEdit(name.textRange.startOffset, name.textRange.endOffset, head ?: continue)
                }
                // What the type names, imported where the file does not see it.
                if (cone != null && module[index].file !== home.file) imports[index] += KotlinTypeText(module[index]).also { it.render(cone) }.imports
            }
            if (!options.only && !options.keep) {
                deleteImports()
                deleteDeclaration(alias)
            }
            return result()
        }

        /** Inlines a function: its body's code in place of each call (`KotlinInlineFunctionProcessor`). */
        fun runFunction(function: KtNamedFunction): Result {
            val references = references()
            val code = Code.ofFunction(this, function) ?: return refused(why!!)
            nullTyped(code, function.typeReference?.text ?: returnTypeText(home, function))
            // A lambda it gives has its parameters' types written, as it may go where none is expected (`{ it: Int -> it }`).
            (code.main?.let(KtPsiUtil::safeDeparenthesize) as? KtLambdaExpression)?.let { explicitEdits(home, it) }?.let { code.extra += it }
            val conflicts = ArrayList<String>()
            for ((index, name) in references) {
                val reference = name.parent as? KtCallableReferenceExpression ?: continue
                if (reference.callableReference === name && expectsReflection(module[index], reference)) conflicts += "The reference cannot be converted to a lambda"
            }
            val recursive = recursive(home, function)
            val delete = !recursive && !options.only
            if (delete) for (superMember in KotlinUsages.overriddenOf(home, symbols.first() as org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)) {
                val fq = (superMember as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.callableId?.asSingleFqName()?.asString() ?: continue
                conflicts += "Inlined function overrides function $fq"
            }
            if (conflicts.isNotEmpty()) return refused(conflicts.distinct().sorted().joinToString("\n"))
            for ((index, name) in references) {
                if (name.getStrictParentOfType<KtImportDirective>() != null) continue
                if (!recursive && index == target.file && PsiTreeUtil.isAncestor(function, name, false)) continue
                // A recursive function is inlined at the use it was asked at only.
                if ((recursive || options.only) && target.reference != (index to name.textRange.startOffset)) continue
                replaceCall(index, name, code)
            }
            if (delete) {
                deleteImports()
                deleteDeclaration(function)
            }
            return result()
        }

        /** Inlines a lambda or anonymous function into the call of it where it is written (`KotlinInlineAnonymousFunctionProcessor`). */
        fun runLambda(function: KtFunction): Result {
            val call = lambdaCall(function) ?: return refused("Inline Function refactoring cannot be applied to anonymous function without invocation")
            val parameters = anonymous?.fir?.valueParameters?.map { (it.source as? KtPsiSourceElement)?.psi ?: it.symbol }.orEmpty()
            val code = if (function is KtFunctionLiteral) Code.ofLambda(this, function, returnsUnit = anonymous?.let(::givesUnit) ?: false)
            else Code.ofFunction(this, function as KtNamedFunction) ?: return refused(why!!)
            // A receiver is the one written before the call, else its first argument (`(f)(r, a)`, `(f).invoke(r, a)`).
            var given = call.arguments
            var written = call.receiver
            if (extension && written == null) { written = given.firstOrNull(); given = given.drop(1) }
            val arguments = LinkedHashMap<Any, Argument>()
            for ((parameter, argument) in parameters.zip(given)) arguments[parameter] = Argument(argumentText(argument, code), argument)
            val receiver = if (extension) written?.let { Receiver(it.text, it) } else null
            inlineCall(target.file, call.element, written, receiver, null, arguments, code, safe = false)
            return result()
        }

        /** Whether [expression] of the declaration's code is of type Unit (not `Unit?`). */
        fun givesUnit(expression: KtExpression): Boolean {
            // A jump gives no value at all, which wants none after it.
            if (expression is KtBreakExpression || expression is KtContinueExpression || expression is KtReturnExpression || expression is KtThrowExpression) return true
            val type = home.expressionTypes[expression] as? org.jetbrains.kotlin.fir.types.ConeClassLikeType ?: return false
            return type.lookupTag.classId == org.jetbrains.kotlin.name.StandardClassIds.Unit && !type.isMarkedNullable
        }

        /** Whether [function] gives Unit, as a lambda that does then has no value. */
        fun givesUnit(function: org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol): Boolean {
            val type = runCatching { function.resolvedReturnType }.getOrNull() ?: return false
            return (type as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId == org.jetbrains.kotlin.name.StandardClassIds.Unit
        }

        /** Why the code cannot be built, once [Code.ofFunction] says. */
        var why: String? = null

        /** Inlines a property or variable: its initializer, or its accessors' code, in place of each use (`KotlinInlinePropertyProcessor`). */
        fun runProperty(property: KtProperty): Result {
            val references = references()
            val writes = references.filter { (index, name) -> writes(module[index], name) }
            val local = writes.filter { (_, name) -> PsiTreeUtil.isAncestor(property.parent, name, true) }
            val getter = property.getter?.takeIf { it.hasBody() }
            val setter = property.setter?.takeIf { it.hasBody() }
            // The assignment that initializes it, where it is written once (`extractInitialization`).
            val assignment = if (property.initializer == null) local.singleOrNull()?.second?.getQualifiedExpressionForSelectorOrThis()?.getAssignmentByLHS()?.takeIf { it.operationToken == KtTokens.EQ } else null
            val read: Code?
            val write: Code?
            if (getter == null && setter == null) {
                val initializer = property.initializer
                val value = if (initializer != null) {
                    if (local.isNotEmpty()) return refused(CANNOT + "Cannot find a single definition to inline")
                    initializer
                } else assignment?.right ?: return refused(
                    CANNOT + if (local.isEmpty()) "Variable ${property.name} has no initializer" else "Cannot find a single definition to inline",
                )
                read = Code(this, null, value)
                nullTyped(read, property.typeReference?.text)
                // A lambda given as the value has its parameters' types written, as it may go where none is expected.
                (KtPsiUtil.safeDeparenthesize(value) as? KtLambdaExpression)?.let { explicitEdits(home, it) }?.let { read.extra += it }
                write = null
            } else {
                read = getter?.let { Code.ofBody(this, it) }
                write = setter?.let { Code.ofBody(this, it) }
            }
            val conflicts = ArrayList<String>()
            for ((_, name) in writes) {
                val expression = name.getQualifiedExpressionForSelectorOrThis()
                if (assignment == null || expression != assignment.left) conflicts += "Unsupported usage: ${expression.parent.text}"
            }
            for ((index, name) in references) {
                val reference = name.parent as? KtCallableReferenceExpression ?: continue
                if (reference.callableReference === name && expectsReflection(module[index], reference)) conflicts += "The reference cannot be converted to a lambda"
            }
            if (conflicts.isNotEmpty()) return refused(conflicts.distinct().sorted().joinToString("\n"))
            // A local variable used once, or inlined from its declaration, is never kept (`simpleLocal`); one inlined
            // from its only use offers no such choice.
            val simpleLocal = property.isLocal && (!target.onReference || references.size == 1)
            val keepOffered = references.size > 1 || !target.onReference
            val delete = !options.only && !(options.keep && !simpleLocal && keepOffered)
            for ((index, name) in references) {
                if (name.getStrictParentOfType<KtImportDirective>() != null) continue
                if (options.only && target.reference != (index to name.textRange.startOffset)) continue
                if (writes.any { it.second === name }) {
                    if (write != null) replaceWrite(index, name, write)
                    continue
                }
                if (read != null) replace(index, name, read)
            }
            if (delete) {
                deleteImports()
                deleteDeclaration(property)
                if (assignment != null && write == null) delete(module.indexOfFirst { it.file === assignment.containingFile }, assignment)
            }
            return result()
        }

        fun refused(why: String) = Result(null, null, why)


        fun result(): Result {
            for (list in edits) list.removeAll { it in carried }
            // A block's `}` that the code put in ends against, on a line of its own, as the formatter puts it (`val a = 8 + 9\n}`).
            for (i in module.indices) {
                val text = module[i].file.text
                for (edit in edits[i].toList()) {
                    if (edit.end >= text.length || text[edit.end] != '}' || edit.text.isBlank() || edit.text.last() == '\n') continue
                    val brace = module[i].file.findElementAt(edit.end) ?: continue
                    val block = brace.parent as? KtBlockExpression ?: continue
                    if (block.rBrace !== brace || '\n' !in block.text || edit.start <= block.textRange.startOffset) continue
                    if (edits[i].any { it !== edit && it.start == edit.end }) continue
                    edits[i] += KotlinEdit(edit.end, edit.end, "\n" + KotlinIntentions.indentOf(block.parent as? KtElement ?: block))
                }
            }
            // An import each use of which the inlining replaced at the uses, and which the code put in does not read,
            // deleted (`Foo.bar()` made `HELLO`).
            for (i in module.indices) {
                val made = edits[i]
                if (made.isEmpty()) continue
                val file = module[i].file
                val names = PsiTreeUtil.collectElementsOfType(file, KtNameReferenceExpression::class.java)
                    .filter { it.getStrictParentOfType<KtImportDirective>() == null && it.getStrictParentOfType<KtPackageDirective>() == null }.groupBy { it.getReferencedName() }
                for (import in file.importDirectives) {
                    if (import.isAllUnder || import in deletedImports[i]) continue
                    val name = import.aliasName ?: import.importedFqName?.shortName()?.asString() ?: continue
                    val uses = names[name].orEmpty()
                    // One the declaration deleted read stays, as IntelliJ leaves it.
                    if (uses.isEmpty() || imports[i].any { it.shortName().asString() == name } || uses.any { PsiTreeUtil.isAncestor(declaration, it, false) }) continue
                    val word = Regex("\\b${Regex.escape(name)}\\b")
                    if (uses.all { u -> made.any { it.end > it.start && it.start <= u.textRange.startOffset && u.textRange.endOffset <= it.end } } && made.none { word.containsMatchIn(it.text) }) deletedImports[i] += import
                }
            }
            for (i in module.indices) {
                val list = module[i].file.importList
                val deleted = deletedImports[i]
                if (list != null && deleted.isNotEmpty() && deleted.size == list.imports.size) {
                    // The list emptied: what it is to import in its place, or it deleted.
                    if (imports[i].isEmpty()) delete(i, list)
                    else edits[i] += KotlinEdit(list.textRange.startOffset, list.textRange.endOffset, imports[i].map { it.asString() }.sorted().joinToString("\n") { "import $it" })
                    continue
                }
                for (import in deleted) delete(i, import)
                if (imports[i].isNotEmpty() || aliasImports[i].isNotEmpty()) edits[i] += KotlinIntentions.importLineEdits(module[i].file, imports[i].map { it.asString() } + aliasImports[i])
            }
            val changes = edits.map { if (it.isEmpty()) null else KotlinChange(it.sortedBy(KotlinEdit::start)) }
            val texts = module.indices.map { i -> changes[i]?.let { KotlinChanges.apply(module[i].file.text, it) } ?: module[i].file.text }
            return Result(changes, texts, null).also { result ->
                // Each edit's text, where it lands in the text made.
                result.written = changes.map { change ->
                    var delta = 0
                    change?.edits.orEmpty().map { edit -> ((edit.start + delta) until (edit.start + delta + edit.text.length)).also { delta += edit.text.length - (edit.end - edit.start) } }
                }
            }
        }

        /** Every name in the module that refers to the declaration, by its file. */
        fun references(): List<Pair<Int, KtSimpleNameExpression>> {
            val out = ArrayList<Pair<Int, KtSimpleNameExpression>>()
            for (usage in KotlinUsages.usages(module, symbols)) {
                val leaf = module[usage.file].file.findElementAt(usage.start) ?: continue
                val name = leaf.parent as? KtSimpleNameExpression ?: continue
                out += usage.file to name
            }
            // A use inside another (in its receiver or an argument) first, as its text then goes in the other's.
            fun extent(name: KtSimpleNameExpression): PsiElement = (name.parent as? KtCallExpression)?.takeIf { it.calleeExpression === name }?.getQualifiedExpressionForSelectorOrThis() ?: name.getQualifiedExpressionForSelectorOrThis()
            return out.sortedWith(compareBy({ it.first }, { extent(it.second).textRange.endOffset }, { -extent(it.second).textRange.startOffset }))
        }

        /** The imports of the declaration by name, which go with it where they import nothing else (a function of its name). */
        fun deleteImports() {
            if (target.compiled != null) return
            val declaration = declaration as? KtNamedDeclaration ?: return
            val fq = declaration.fqName ?: return
            val siblings = when (val parent = declaration.parent) {
                is KtFile -> module.filter { it.file.packageFqName == fq.parent() }.flatMap { it.file.declarations }
                is KtClassBody -> parent.declarations
                else -> return
            }
            if (siblings.any { it !== declaration && (it as? KtNamedDeclaration)?.name == declaration.name }) return
            for ((index, resolved) in module.withIndex()) for (import in resolved.file.importDirectives) {
                if (!import.isAllUnder && import.importedFqName == fq) deletedImports[index] += import
            }
        }

        /** Whether [name] is written (or read and written), as `readWriteAccess(useResolveForReadWrite = true)` tells. */
        fun writes(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): Boolean {
            var expression: KtExpression = name.getQualifiedExpressionForSelectorOrThis()
            while (true) {
                val parent = expression.parent
                if (parent is KtParenthesizedExpression || parent is KtAnnotatedExpression || parent is KtLabeledExpression) expression = parent as KtExpression else break
            }
            val assignment = expression.getAssignmentByLHS()
            if (assignment != null) {
                if (assignment.operationToken == KtTokens.EQ) return true
                val operator = resolved.assignmentOperators[assignment] ?: resolved.references[assignment.operationReference]
                val called = (operator as? FirNamedFunctionSymbol)?.name
                return called == null || called !in OperatorConventions.ASSIGNMENT_OPERATIONS.values
            }
            val parent = expression.parent
            return parent is KtUnaryExpression && (parent.operationToken == KtTokens.PLUSPLUS || parent.operationToken == KtTokens.MINUSMINUS)
        }

        /**
         * A receiver at a use: its text, its expression where the use writes it, and, where it is `this`, `this` with its
         * label, as the code writes it where a receiver of its own is nearer (`this@foo` in a lambda with a receiver).
         */
        class Receiver(val text: String, val written: KtExpression?, val labelled: String? = null)

        /** [written], a receiver the use writes, as a [Receiver]. */
        fun writtenReceiver(resolved: KotlinAnalysis.Resolved, written: KtExpression): Receiver =
            Receiver(current(written), written, (written as? KtThisExpression)?.takeIf { it.getTargetLabel() == null }?.let { t -> resolved.thisBound[t]?.let { thisText(resolved, t, it, labelled = true) } })

        /** The receiver the use [name] leaves out (see [implicitReceiverText]), as a [Receiver]. */
        fun implicitReceiver(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): Receiver? = implicitReceiverText(resolved, name)?.let { text ->
            Receiver(text, null, if (text == "this") implicitBound(resolved, name)?.let { thisText(resolved, name, it, labelled = true) } else null)
        }

        /** The receivers of the use [name]: the extension's (or member's) written one, and the dispatch one it leaves out. */
        fun receiversAt(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression, receiver: KtExpression? = name.getQualifiedExpressionForSelector()?.receiverExpression): Pair<Receiver?, Receiver?> {
            val written = receiver?.let { writtenReceiver(resolved, it) }
            val implicit = implicitReceiver(resolved, name)
            // An extension's receiver is the one written (or left out); a member's dispatch receiver then is the one left out.
            return if (extension) (written ?: implicit) to (if (written != null) implicit else null) else null to (written ?: implicit)
        }

        /** Puts [code] in place of the use [name] of the module's file [index] (`CodeInliner.doInline`). */
        fun replace(index: Int, name: KtSimpleNameExpression, code: Code) {
            val resolved = module[index]
            val qualified = name.getQualifiedExpressionForSelector()
            val element: KtExpression = qualified ?: name
            // A value called (`a.p(x)`): the value called in its place, the receiver left out where the code reads none.
            val call = (name.parent as? KtCallExpression)?.takeIf { it.calleeExpression === name }
            val calledOn = call?.getQualifiedExpressionForSelector()
            // Only a member read on the receiver written (`declaration.p()`), not a value whose type takes that receiver (`x.p()`, `p: String.() -> Unit`).
            val member = (declaration as? KtProperty)?.let { !it.isLocal && it.containingClassOrObject != null && it.receiverTypeReference == null } == true &&
                resolved.implicitReceivers[name].isNullOrEmpty() && (call == null || resolved.implicitReceivers[call as PsiElement].isNullOrEmpty())
            if (calledOn is KtDotQualifiedExpression && member && code.statements.isEmpty() && code.receiverUses.isEmpty() && code.main != null && !keepsValue(calledOn.receiverExpression, 0)) {
                val (_, main) = code.texts(null, null, contextArguments(resolved, name).mapValues { it.value.text }, safe = false, types = typesAt(index, emptyMap()))
                importsFor(index, code)
                // One edit for the whole call, so the lambda's call is the code inlining wrote, and is inlined after.
                val value = placed(name, reindent(main!!, code.indent, KotlinIntentions.indentOf(name))).single().text
                edits[index] += KotlinEdit(calledOn.textRange.startOffset, calledOn.textRange.endOffset, value + call.text.substring(name.textRange.endOffset - call.textRange.startOffset))
                return
            }
            val (ext, disp) = receiversAt(resolved, name)
            val written = qualified?.receiverExpression
            val before = ArrayList<String>()
            val uses = code.receiverUses(extensionReceiver = extension)
            if (written != null && uses == 0 && keepsValue(written, 0)) before += current(written)
            val safe = qualified is KtSafeQualifiedExpression
            var (statements, main) = code.texts(ext, disp, contextArguments(resolved, name).mapValues { it.value.text }, safe = safe, types = typesAt(index, emptyMap()))
            if (main != null && !usedAsExpression(element) && !keepsMade(main, code)) main = null
            importsFor(index, code)
            place(index, element, before + statements, main, code.indent)
        }

        /**
         * The declaration's context parameters, as the use [name] gives them: the context parameter of where it is by its
         * name, or unnamed (`_`), by `contextOf<T>()`.
         */
        fun contextArguments(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): Map<KtParameter, Argument> {
            val own = declaration.modifierList?.contextParameterList?.contextParameters.orEmpty()
            if (own.isEmpty()) return emptyMap()
            val given = resolved.contextArguments[name] ?: return emptyMap()
            val out = LinkedHashMap<KtParameter, Argument>()
            for ((parameter, argument) in own.zip(given)) {
                val symbol = ((argument as? org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression)?.calleeReference as? org.jetbrains.kotlin.fir.references.FirResolvedNamedReference)?.resolvedSymbol
                val psi = (symbol?.source as? KtPsiSourceElement)?.psi as? KtParameter ?: continue
                val text = if (psi.name == null || psi.name == "_") "contextOf<${psi.typeReference?.text ?: continue}>()" else psi.name!!
                out[parameter] = Argument(text, null)
            }
            return out
        }

        /** An argument of a call, for the parameter it goes to: its text, its expression where the call writes one. */
        class Argument(val text: String, val expression: KtExpression?, val named: Boolean = false, val default: Boolean = false, val elements: List<String>? = null)

        /** Puts the function's [code] in place of the call the use [name] makes (`CodeInliner.doInline`). */
        fun replaceCall(index: Int, name: KtSimpleNameExpression, code: Code) {
            val resolved = module[index]
            val parent = name.parent
            val call: KtExpression = when {
                parent is KtCallExpression && parent.calleeExpression === name -> parent
                parent is KtBinaryExpression && parent.operationReference === name -> parent
                else -> return
            }
            val qualified = (call as? KtCallExpression)?.getQualifiedExpressionForSelector()
            val element: KtExpression = qualified ?: call
            val written: KtExpression? = qualified?.receiverExpression ?: (call as? KtBinaryExpression)?.left
            val (ext, disp) = if (call is KtBinaryExpression) {
                val r = writtenReceiver(resolved, written!!)
                if (extension) r to implicitReceiver(resolved, name) else null to r
            } else receiversAt(resolved, name, written)
            val function = declaration as KtNamedFunction
            // Each parameter's argument (`argumentForParameter`), the default value where the call gives none.
            val given = argumentsOf(resolved, call)
            val arguments = LinkedHashMap<KtParameter, Argument>()
            for (parameter in function.valueParameters) {
                val expressions = given[parameter].orEmpty()
                arguments[parameter] = when {
                    parameter.isVarArg -> varargOf(resolved, parameter, expressions)
                    expressions.isNotEmpty() -> Argument(labelJumps(index, element, expressions.first(), parameter, code).let { argumentText(expressions.first(), code) }, expressions.first(), named = (expressions.first().parent as? KtValueArgument)?.isNamed() == true)
                    // A default value reads the parameters before it, and the receivers, as the call gives them.
                    else -> parameter.defaultValue?.let { Argument(Code(this, it, it).also { c -> if (c.parameterUses.isEmpty() && c.receiverUses.isEmpty()) typed(it, it.text).takeIf { t -> t != it.text }?.let { t -> c.extra += KotlinEdit(it.textRange.startOffset, it.textRange.endOffset, t) } }.texts(ext, disp, arguments.mapValues { a -> a.value.text }, safe = false).second!!, it, default = true) } ?: continue
                }
            }
            arguments += contextArguments(resolved, name)
            // The function's type parameters, as the call gives (or infers) them.
            val typeParameters = (symbols.firstOrNull() as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.typeParameterSymbols.orEmpty()
            val inferred = (call as? KtCallExpression)?.let { resolved.functionCalls[it] }?.typeArguments.orEmpty().map { ((it as? org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance)?.typeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType }
            val typeArguments = if (inferred.size == typeParameters.size && inferred.all { it != null }) typeParameters.zip(inferred.map { it!! }).toMap() else emptyMap()
            inlineCall(index, element, written, ext, disp, arguments, code, qualified is KtSafeQualifiedExpression, typeArguments)
        }

        /**
         * Puts [code] in place of [element], a call with the receiver [written] there and [extension] and [dispatch] for
         * the declaration's receivers, each of the code's parameters (by its declaration) given [arguments].
         */
        fun inlineCall(
            index: Int, element: KtExpression, written: KtExpression?, extension: Receiver?, dispatch: Receiver?, arguments: Map<out Any, Argument>, code: Code, safe: Boolean,
            typeArguments: Map<org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol, org.jetbrains.kotlin.fir.types.ConeKotlinType> = emptyMap(),
        ) {
            // A value read more than once (or never) that must be computed once: a variable for it before the code.
            val introduced = ArrayList<String>()
            val names = takenNames(element, code)
            val values = LinkedHashMap<Any, Argument>()
            // The parameters given a variable made for their value, which a string reads braced (`"${p}"`), as IntelliJ writes the variable in.
            val variables = HashSet<Any>()
            val explicit = LinkedHashMap<Any, String>()
            for ((parameter, argument) in arguments) {
                val expression = argument.expression ?: continue
                if (expression.containingFile === module[index].file) explicitText(module[index], expression)?.let { explicit[parameter] = reindent(it, KotlinIntentions.indentOf(expression), code.indent) }
            }
            // A value not used that does nothing is left out first, its parameters' uses with it (`f(g())` of `println(p); return p > 0`: `println(g())`).
            // The receiver is put in first: one that does something, read by it, keeps it (`KotlinClass().extension`).
            val mainDropped = code.main != null && !usedAsExpression(element) && !keepsValue(code.main, 0) &&
                !(written != null && keepsValue(written, 0) && code.receiverUses.any { PsiTreeUtil.isAncestor(code.main, it.at, false) })
            for ((parameter, argument) in arguments) {
                val uses = code.parameterUses.count { it.second == parameter && !(mainDropped && PsiTreeUtil.isAncestor(code.main, it.first, false)) }
                val expression = argument.expression
                if (expression != null && keepsValue(expression, uses)) {
                    if (uses == 0) introduced += argument.text
                    else {
                        // From the name the last use gave it: IntelliJ renames the parameter in the code it inlines at each use.
                        val chosen = unique(parameterNames[parameter] ?: valueName(parameter), names).also { introduce(element, it) }
                        parameterNames[parameter] = chosen
                        introduced += "val $chosen = ${explicit[parameter] ?: argument.text}"
                        values[parameter] = Argument(chosen, null)
                        variables += parameter
                        continue
                    }
                }
                values[parameter] = argument
            }
            var extReceiver = extension
            var dispReceiver = dispatch
            // A safe call on a receiver that is never null is an ordinary one (`RedundantSafeCall`).
            val safeCall = safe && written != null && nullable(module[index], written)
            val receiverUses = code.receiverUses(extensionReceiver = this.extension)
            if (written != null && keepsValue(written, receiverUses) && !safeCall) {
                if (receiverUses == 0) introduced += current(written)
                else {
                    val chosen = unique(KotlinIntroduceVariable.expressionName(written) ?: "receiver", names).also { introduce(element, it) }
                    introduced += "val $chosen = ${current(written)}"
                    if (this.extension) extReceiver = Receiver(chosen, null) else dispReceiver = Receiver(chosen, null)
                }
            }
            val texts = values.mapValues { it.value.text }
            val explicitTexts = explicit.filterKeys { values[it]?.expression != null }
            if (safeCall && !code.safeQualifiable(this.extension)) {
                safeWrapped(index, element, written!!, introduced, code, texts, explicitTexts, if (this.extension) dispReceiver else extReceiver, typeArguments)
                return
            }
            val renamed = localNames(element, code, names)
            val defaults = values.filterValues { it.default }.keys
            val named = values.filterValues { it.named }.keys
            val elements = values.mapNotNull { (k, v) -> v.elements?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
            var (statements, main) = code.texts(extReceiver, dispReceiver, texts, safe = safeCall, explicit = explicitTexts, types = typesAt(index, typeArguments), renamed = renamed, defaults = defaults, named = named, elements = elements, thisKept = code.privateOutside(element), boundReferences = boundReferences(index, values), braced = variables, companions = code.companionsAt(element, takenNames(element, code, withCode = false)))
            if (main != null && (mainDropped || !usedAsExpression(element) && !keepsMade(main, code))) main = null
            // No value where one is used: Unit, unless the last statement gives Unit itself, a lambda's only statement
            // (`RedundantUnitExpression`), or a function's body that gives Unit.
            val lambdaEnd = element.parent is KtBlockExpression && element.parent.parent is KtFunctionLiteral
            val unitBody = statements.isNotEmpty() && (element.parent as? KtDeclarationWithBody)?.let { it.bodyExpression === element && returnsUnit(module[index], it) } == true
            // Nor where the statements go in a `run { }` of their own, its last statement's value Unit (`run { println() }`).
            val runEnd = statements.isNotEmpty() && code.statements.isNotEmpty() && hostOf(element).second == Host.RUN && code.statements.last().let { it !is KtExpressionWithLabel && it !is KtThrowExpression && givesUnit(it) }
            if (main == null && usedAsExpression(element) && !unitBody && !runEnd && (!lambdaEnd || statements.isNotEmpty() && !givesUnit(code.statements.last()))) main = "Unit"
            // The value's comments: with it where it ends a line of its own or a variable's, else on lines of their own where it goes nowhere.
            val comments = code.valueComments
            if (comments.isNotEmpty()) {
                val initializer = (element.parent as? KtProperty)?.initializer === element
                if (main == null || code.main == null) statements += comments
                else if (endsLine(element) && (element.parent is KtBlockExpression || initializer)) main = code.commented(main)
            }
            importsFor(index, code)
            place(index, element, introduced + statements, main, code.indent)
        }

        /** How the code's types are written in the module's file [index], the declaration's type parameters given [arguments]; what that writes imported. */
        fun typesAt(index: Int, arguments: Map<org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol, org.jetbrains.kotlin.fir.types.ConeKotlinType>): Code.Types {
            val text = KotlinTypeText(module[index])
            return Code.Types(text, arguments) { imports[index] += text.imports }
        }

        /** Whether [expression] may be null, as its type says (where it is not known, it may). */
        fun nullable(resolved: KotlinAnalysis.Resolved, expression: KtExpression): Boolean {
            val type = resolved.expressionTypes[expression] ?: return true
            return type is org.jetbrains.kotlin.fir.types.ConeFlexibleType || type.isMarkedNullable
        }

        /**
         * Puts [code] in place of the safe call [element] on [written] (`wrapCodeForSafeCall`): its value then
         * `r?.let { }` (the parameter `it`, or named for the receiver where the code reads an `it`), else
         * `if (r != null) { }`, the receiver a variable first where it is not a name.
         */
        fun safeWrapped(index: Int, element: KtExpression, written: KtExpression, introduced: List<String>, code: Code, arguments: Map<Any, String>, explicit: Map<Any, String>, other: Receiver?, typeArguments: Map<org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol, org.jetbrains.kotlin.fir.types.ConeKotlinType>) {
            val used = usedAsExpression(element)
            val let = code.statements.isEmpty() || used
            val suggested = KotlinIntroduceVariable.expressionName(written) ?: "receiver"
            var before: String? = null
            // The names the arguments read, which the lambda's parameter must not hide (`O.x?.let { t -> it.newFun(t, x.c) }`).
            val read = HashSet<String>()
            for (text in arguments.values) runCatching { factory.createExpression(text) }.getOrNull()?.accept(object : KtTreeVisitorVoid() {
                override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) { read += expression.getReferencedName() }
            })
            val name = when {
                let -> when {
                    "it" !in code.readNames && "it" !in read -> "it"
                    suggested !in read -> suggested
                    else -> unique("t", takenNames(element, code).apply { addAll(read) })
                }
                written is KtSimpleNameExpression -> written.text
                else -> unique(suggested, takenNames(element, code)).also { before = "val $it = ${current(written)}" }
            }
            val receiver = Receiver(name, null)
            val types = typesAt(index, typeArguments)
            val (statements, main) = if (extension) code.texts(receiver, other, arguments, safe = false, explicit = explicit, types = types) else code.texts(null, receiver, arguments, safe = false, explicit = explicit, types = types)
            val base = code.indent
            val step = "$base    "
            val lines = if (main != null) statements + code.commented(main) else statements + code.valueComments
            val body = lines.map { reindent(it, base, step) }
            importsFor(index, code)
            if (let) {
                val head = if (name == "it") "" else " $name ->"
                val text = if (statements.isEmpty()) "${current(written)}?.let {$head ${main.orEmpty()} }"
                else "${current(written)}?.let {$head\n$step${body.joinToString("\n$step")}\n$base}"
                place(index, element, introduced, text, base)
            } else {
                place(index, element, introduced + listOfNotNull(before) + "if ($name != null) {\n$step${body.joinToString("\n$step")}\n$base}", null, base)
            }
        }

        /**
         * The arguments that are references bound to what is before their `::` (an object, a companion by its class's
         * name, a value), as the call on that each stands for where it is called: `Foo.myToInt`.
         */
        fun boundReferences(index: Int, values: Map<Any, Argument>): Map<Any, String> {
            val resolved = module[index]
            val out = HashMap<Any, String>()
            for ((parameter, argument) in values) {
                val reference = argument.expression?.let(KtPsiUtil::safeDeparenthesize) as? KtCallableReferenceExpression ?: continue
                val receiver = reference.receiverExpression ?: continue
                val name = receiver as? KtNameReferenceExpression ?: (receiver as? KtDotQualifiedExpression)?.selectorExpression as? KtNameReferenceExpression
                val symbol = name?.let { resolved.references[it] }
                val bound = receiver in resolved.companionQualifiers ||
                    symbol !is org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol<*> ||
                    (symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol)?.classKind == org.jetbrains.kotlin.descriptors.ClassKind.OBJECT
                if (bound) out[parameter] = "${current(receiver)}.${reference.callableReference.text}"
            }
            return out
        }

        /** [expression]'s text, the lambda it is (or is in parentheses) with its types written ([explicitEdits]); null where they are not. */
        fun explicitText(resolved: KotlinAnalysis.Resolved, expression: KtExpression): String? {
            val lambda = KtPsiUtil.safeDeparenthesize(expression) as? KtLambdaExpression ?: return null
            val edits = explicitEdits(resolved, lambda) ?: return null
            return current(expression, edits)
        }

        /**
         * The edits that write [lambda]'s types, where it goes where none is expected (`specifyFunctionLiteralTypesExplicitly`):
         * its parameters' (`{ it: Int -> it }`, `{ -> 1 }`), or with a receiver, it made an anonymous function
         * (`fun Chain.(): Chain { return this }`); null where a type is not known.
         */
        fun explicitEdits(resolved: KotlinAnalysis.Resolved, lambda: KtLambdaExpression): List<KotlinEdit>? {
            val literal = lambda.functionLiteral
            val function = resolved.declarations[literal].orEmpty().firstNotNullOfOrNull { it as? org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol }?.fir ?: return null
            val types = KotlinTypeText(resolved)
            fun text(type: org.jetbrains.kotlin.fir.types.FirTypeRef): String? {
                val cone = (type as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType ?: return null
                if (cone is org.jetbrains.kotlin.fir.types.ConeErrorType) return null
                return types.render(types.approximate(cone))
            }
            val receiver = function.receiverParameter
            if (receiver != null) {
                val receiverType = text(receiver.typeRef) ?: return null
                val returns = text(function.returnTypeRef) ?: return null
                val parameters = function.valueParameters.map { p -> "${p.name}: ${text(p.returnTypeRef) ?: return null}" }
                val statements = literal.bodyExpression?.statements.orEmpty()
                val base = KotlinIntentions.indentOf(lambda)
                val step = "$base    "
                val lines = statements.mapIndexed { i, statement ->
                    (if (i == statements.lastIndex && returns != "Unit") "return " else "") + reindent(current(statement), KotlinIntentions.indentOf(statement), step)
                }
                val type = if (returns == "Unit") "" else ": $returns"
                return listOf(KotlinEdit(lambda.textRange.startOffset, lambda.textRange.endOffset, "fun $receiverType.(${parameters.joinToString(", ")})$type {\n$step${lines.joinToString("\n$step")}\n$base}"))
            }
            val brace = literal.lBrace.textRange.endOffset
            if (!literal.hasParameterSpecification()) {
                val parameter = function.valueParameters.singleOrNull() ?: return if (function.valueParameters.isEmpty()) listOf(KotlinEdit(brace, brace, " ->")) else null
                return listOf(KotlinEdit(brace, brace, " it: ${text(parameter.returnTypeRef) ?: return null} ->"))
            }
            val edits = ArrayList<KotlinEdit>()
            for ((i, parameter) in literal.valueParameters.withIndex()) {
                if (parameter.typeReference != null || parameter.destructuringDeclaration != null) continue
                val type = text(function.valueParameters.getOrNull(i)?.returnTypeRef ?: return null) ?: return null
                edits += KotlinEdit(parameter.textRange.endOffset, parameter.textRange.endOffset, ": $type")
            }
            return edits.ifEmpty { null }
        }

        /** [argument]'s text, its lines indented as [code]'s are, where it goes. */
        fun argumentText(argument: KtExpression, code: Code) = reindent(typed(argument, current(argument)), KotlinIntentions.indentOf(argument), code.indent)

        /**
         * [text], [expression]'s, a call whose type arguments are inferred given them written (`insertExplicitTypeArguments`),
         * as where it goes may give it no type to infer them from; those inferred the same without are left out after.
         */
        fun typed(expression: KtExpression, text: String): String {
            if (text != expression.text) return text
            val call = expression as? KtCallExpression ?: (expression as? KtQualifiedExpression)?.selectorExpression as? KtCallExpression ?: return text
            if (call.typeArgumentList != null) return text
            val resolved = module.firstOrNull { it.file === expression.containingFile } ?: return text
            val arguments = typeArgumentsOf(resolved, call)?.takeIf { it.isNotEmpty() } ?: return text
            val at = (call.calleeExpression ?: return text).textRange.endOffset - expression.textRange.startOffset
            return text.substring(0, at) + arguments.joinToString(", ", "<", ">") + text.substring(at)
        }

        /**
         * Labels the lambda [argument]'s (given [parameter]) `break` and `continue` that leave it for the loop the use
         * [element] is in with that loop's label, where the code, an inline function's, calls it in a loop of its own,
         * which they would leave instead; the loop given a label (`loop@`, numbered past those around it and in it) where
         * it has none. The edits go in the argument's text with it.
         */
        fun labelJumps(index: Int, element: KtExpression, argument: KtExpression, parameter: KtParameter, code: Code) {
            val lambda = KtPsiUtil.safeDeparenthesize(argument) as? KtLambdaExpression ?: return
            if (!declaration.hasModifier(KtTokens.INLINE_KEYWORD)) return
            val body = code.body ?: return
            val inLoop = code.parameterUses.any { (use, p) -> p === parameter && use.parents.takeWhile { it !== body }.any { it is KtLoopExpression } }
            if (!inLoop) return
            val jumps = ArrayList<KtExpressionWithLabel>()
            lambda.bodyExpression?.accept(object : KtTreeVisitorVoid() {
                override fun visitLoopExpression(loopExpression: KtLoopExpression) {}
                override fun visitNamedFunction(function: KtNamedFunction) {}
                override fun visitClassOrObject(classOrObject: KtClassOrObject) {}
                override fun visitExpressionWithLabel(expression: KtExpressionWithLabel) {
                    if ((expression is KtBreakExpression || expression is KtContinueExpression) && expression.getTargetLabel() == null) jumps += expression
                    super.visitExpressionWithLabel(expression)
                }
            })
            if (jumps.isEmpty()) return
            // The loop around the use, within the function or class it is in.
            val loop = element.parents.takeWhile { it !is KtDeclaration || it is KtFunctionLiteral }.firstOrNull { it is KtLoopExpression } as? KtLoopExpression ?: return
            val label = (loop.parent as? KtLabeledExpression)?.getLabelName() ?: loopLabels.getOrPut(loop) {
                val taken = HashSet<String>()
                loop.accept(object : KtTreeVisitorVoid() {
                    override fun visitLabeledExpression(expression: KtLabeledExpression) {
                        expression.getLabelName()?.let(taken::add)
                        super.visitLabeledExpression(expression)
                    }
                })
                loop.parents.forEach { (it as? KtLabeledExpression)?.getLabelName()?.let(taken::add) }
                val name = unique("loop", taken)
                edits[index] += KotlinEdit(loop.textRange.startOffset, loop.textRange.startOffset, "$name@ ")
                name
            }
            for (jump in jumps) edits[index] += KotlinEdit(jump.firstChild.textRange.endOffset, jump.firstChild.textRange.endOffset, "@$label")
        }

        /** The loops [labelJumps] gave a label, and the label. */
        val loopLabels = HashMap<KtLoopExpression, String>()

        /** The edits uses inlined before made inside one inlined since, which its texts carry: left out of the change. */
        val carried: MutableSet<KotlinEdit> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

        /**
         * [element]'s text with what uses inlined before made in it (a use in a use's receiver or argument, inlined
         * first), as the use's code takes it.
         */
        fun current(element: PsiElement, more: List<KotlinEdit> = emptyList()): String {
            val index = module.indexOfFirst { it.file === element.containingFile }
            if (index < 0) return element.text
            val start = element.textRange.startOffset
            val end = element.textRange.endOffset
            val inner = edits[index].filter { it.start >= start && it.end <= end && !(it.start == it.end && (it.start == start || it.start == end)) }
            if (inner.isEmpty() && more.isEmpty()) return element.text
            carried += inner
            // An inner edit a further one rewrites the whole of is in that one's text already.
            val kept = inner.filter { e -> more.none { m -> m.end > m.start && m.start <= e.start && e.end <= m.end } }
            val out = StringBuilder(element.text)
            for (e in (kept + more).sortedByDescending { it.start }) out.replace(e.start - start, e.end - start, e.text)
            return out.toString()
        }

        /** Which expressions [call] gives each of the function's parameters, as the compiler maps them. */
        fun argumentsOf(resolved: KotlinAnalysis.Resolved, call: KtExpression): Map<KtParameter, List<KtExpression>> {
            val fir = resolved.argumentCalls[call] ?: return emptyMap()
            val mapping = (fir.argumentList as? org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList)?.mapping ?: return emptyMap()
            val out = LinkedHashMap<KtParameter, MutableList<KtExpression>>()
            for ((argument, parameter) in mapping) {
                // A library's compiled parameter: the source's, by its name.
                val psi = (parameter.source as? KtPsiSourceElement)?.psi as? KtParameter
                    ?: (declaration as? KtCallableDeclaration)?.takeIf { target.compiled != null }?.valueParameters?.firstOrNull { it.name == parameter.name.asString() } ?: continue
                val unwrapped = (argument as? org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression)?.arguments ?: listOf(argument)
                for (a in unwrapped) {
                    val source = ((a as? org.jetbrains.kotlin.fir.expressions.FirSpreadArgumentExpression)?.expression ?: a).source
                    val expression = ((source as? KtPsiSourceElement)?.psi as? KtExpression) ?: continue
                    out.getOrPut(psi) { ArrayList() } += expression
                }
            }
            return out
        }

        /** A vararg's arguments as the array they make (`argumentForVarargParameter`): one spread as it is, else `arrayOf(...)`. */
        fun varargOf(resolved: KotlinAnalysis.Resolved, parameter: KtParameter, expressions: List<KtExpression>): Argument {
            val single = expressions.singleOrNull()?.parent as? KtValueArgument
            if (single?.getSpreadElement() != null) {
                // An array made where it is spread (`*arrayOf(a, b)`): its elements, as they would be given one by one.
                val made = expressions.first() as? KtCallExpression
                val factory = made?.let { resolved.calls[it] ?: resolved.calls[it.calleeExpression ?: it] } as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>
                val id = factory?.callableId
                val elements = if (id?.packageName?.asString() == "kotlin" && id.callableName.asString().let { it == "arrayOf" || it.endsWith("ArrayOf") } &&
                    made.lambdaArguments.isEmpty() && made.valueArguments.none { it.getSpreadElement() != null || it.isNamed() }) made.valueArguments.mapNotNull { it.getArgumentExpression()?.let(::current) } else null
                return Argument(current(expressions.first()), expressions.first(), named = single.isNamed(), elements = elements)
            }
            val element = parameter.typeReference?.text ?: ""
            val function = when (element) {
                "Int" -> "intArrayOf"; "Long" -> "longArrayOf"; "Short" -> "shortArrayOf"; "Char" -> "charArrayOf"
                "Boolean" -> "booleanArrayOf"; "Byte" -> "byteArrayOf"; "Double" -> "doubleArrayOf"; "Float" -> "floatArrayOf"
                else -> "arrayOf<$element>"
            }
            val text = "$function(" + expressions.joinToString(", ") { e -> ((e.parent as? KtValueArgument)?.getSpreadElement()?.let { "*" } ?: "") + current(e) } + ")"
            // None given: as a default value, which a call in the code left out then leaves out.
            return Argument(text, factory.createExpression(text), default = expressions.isEmpty(), elements = expressions.map { e -> ((e.parent as? KtValueArgument)?.getSpreadElement()?.let { "*" } ?: "") + current(e) })
        }

        /**
         * The names the code's own variables take where it is put in place of [element]: each its own, or where [taken]
         * has it, the first with a number after it that is free (`CodeInliner`'s `renameDuplicates`). They are taken in
         * what [element] is in, for the code put there next.
         */
        fun localNames(element: KtExpression, code: Code, taken: MutableSet<String>): Map<KtNamedDeclaration, String> {
            val out = HashMap<KtNamedDeclaration, String>()
            for (local in code.locals) {
                val name = local.name ?: continue
                val chosen = unique(name, taken)
                introduce(element, chosen)
                if (chosen != name) out[local] = chosen
            }
            return out
        }

        /** The names each declaration's code put in it took, which code put in it next must not take (as IntelliJ's validator sees the code put before). */
        val introducedIn = HashMap<PsiElement, MutableSet<String>>()

        /** The name each parameter's variable took at the last use, which the next one starts from. */
        val parameterNames = HashMap<Any, String>()

        /**
         * The name a value given [parameter] is kept in: the parameter's, but for a lambda or anonymous function called,
         * the name of the `invoke` parameter it is given to (`p2`), as IntelliJ names it from the call.
         */
        private fun valueName(parameter: Any): String {
            val own = parameter as? KtParameter
            val function = declaration
            val called = function is KtFunctionLiteral || function is KtNamedFunction && function.nameIdentifier == null
            if (!called) return own?.name ?: "it"
            val index = own?.let { (function as KtFunction).valueParameters.indexOf(it) } ?: 0
            return "p${index + 1}"
        }

        /** Takes [name], declared where [element] is, from code put in what it is in next. */
        fun introduce(element: KtExpression, name: String) {
            introducedIn.getOrPut(containerOf(element)) { HashSet() } += name
        }

        /** The declaration a use is in, whose names code put there must not take. */
        fun containerOf(element: KtExpression): PsiElement =
            element.parents.firstOrNull { it is KtDeclaration && it !is KtFunctionLiteral && it.parent !is KtBlockExpression } ?: element.containingFile

        /** Whether [element] is the last thing on its line. */
        fun endsLine(element: KtExpression): Boolean {
            val next = PsiTreeUtil.nextLeaf(element) ?: return true
            return next is PsiWhiteSpace && '\n' in next.text || next.node.elementType == KtTokens.RBRACE
        }

        /** The names a variable put before [element] must not take: those declared around it, those code put in what it is in took, and those [code] reads. */
        fun takenNames(element: KtExpression, code: Code, withCode: Boolean = true): MutableSet<String> {
            val out = HashSet<String>()
            introducedIn[containerOf(element)]?.let(out::addAll)
            for (p in element.parents) {
                when (p) {
                    is KtBlockExpression -> p.statements.forEach { (it as? KtProperty)?.name?.let(out::add); (it as? KtDestructuringDeclaration)?.entries?.forEach { e -> e.name?.let(out::add) } }
                    is KtFunction -> p.valueParameters.forEach { it.name?.let(out::add) }
                    is KtClassOrObject -> p.declarations.forEach { (it as? KtProperty)?.name?.let(out::add) }
                    is KtFunctionLiteral -> if (!p.hasParameterSpecification()) out += "it"
                }
                if (p is KtClassOrObject) (p as? KtClass)?.primaryConstructorParameters?.forEach { it.name?.let(out::add) }
            }
            if (withCode) out += code.readNames - code.parameterUses.map { it.first.getReferencedName() }.toSet()
            return out
        }

        /** [name], or with the first number after it that [taken] lacks (`KotlinNameSuggester.suggestNameByName`); taken then. */
        fun unique(name: String, taken: MutableSet<String>): String {
            var chosen = name
            var i = 1
            while (chosen in taken) chosen = name + i++
            taken += chosen
            return chosen
        }

        /** Puts the setter's [code] in place of the assignment the use [name] is written by. */
        fun replaceWrite(index: Int, name: KtSimpleNameExpression, code: Code) {
            val resolved = module[index]
            val assignment = name.getQualifiedExpressionForSelectorOrThis().getAssignmentByLHS() ?: return
            val (ext, disp) = receiversAt(resolved, name)
            val value = assignment.right ?: return
            val parameter = (declaration as KtProperty).setter?.parameter
            val (statements, main) = code.texts(ext, disp, if (parameter != null) mapOf(parameter to value.text) else emptyMap(), safe = false, types = typesAt(index, emptyMap()))
            importsFor(index, code)
            place(index, assignment, statements, main, code.indent)
        }

        /** Puts [statements] before the statement [element] is in, and [main] in place of [element] (`ExpressionReplacementPerformer`). */
        fun place(index: Int, element: KtExpression, statements: List<String>, main: String?, indent: String) {
            val out = edits[index]
            val here = KotlinIntentions.indentOf(element)
            if (main == null && statements.isEmpty()) {
                deleteStatement(index, element)
                return
            }
            if (main == null && element.parent is KtBlockExpression && (element.parent.parent !is KtFunctionLiteral || '\n' in element.parent.parent.text)) {
                out += KotlinEdit(element.textRange.startOffset, element.textRange.endOffset, statements.joinToString("\n$here") { reindent(it, indent, here) })
                return
            }
            // No value where one is used: Unit, where there is none, dropped. A value with comments before it, a variable's,
            // on the lines after the `=`.
            val equals = (element.parent as? KtProperty)?.takeIf { it.initializer === element }?.equalsToken
            val placedMain = when {
                main != null && equals != null && (main.startsWith("//") || main.startsWith("/*")) ->
                    listOf(KotlinEdit(equals.textRange.endOffset, element.textRange.endOffset, "\n$here    " + reindent(main, indent, "$here    ")))
                // A statement, which needs no parentheses (and may have comments, which are no expression).
                main != null && element.parent is KtBlockExpression -> listOf(KotlinEdit(element.textRange.startOffset, element.textRange.endOffset, reindent(main, indent, here)))
                main != null -> placed(element, reindent(main, indent, inCondition(element)?.let { "$here    " } ?: here))
                else -> listOf(KotlinEdit(element.textRange.startOffset, element.textRange.endOffset, ""))
            }
            if (statements.isEmpty()) {
                out += placedMain
                return
            }
            // Where the statements can go (`findOrCreateBlockToInsertStatement`): before the statement of the block the use
            // is in; else a block made of a branch or an expression body; else the expression wrapped in `run { }`.
            val (host, kind) = hostOf(element)
            val start = host.textRange.startOffset
            val inner = StringBuilder(host.text)
            for (edit in placedMain.sortedByDescending { it.start }) inner.replace(edit.start - start, edit.end - start, edit.text)
            val base = KotlinIntentions.indentOf(host)
            val step = "$base    "
            val lines = statements.map { reindent(it, indent, step) }
            when (kind) {
                Host.STATEMENT -> {
                    val block = host.parent as KtBlockExpression
                    val literal = block.parent as? KtFunctionLiteral
                    if (literal != null && '\n' !in literal.text) {
                        // A lambda on one line given more statements: one on each line of it, as the formatter puts them.
                        val lbase = KotlinIntentions.indentOf(literal)
                        val lstep = "$lbase    "
                        val all = block.statements.flatMap { s ->
                            if (s === host) statements.map { reindent(it, indent, lstep) } + listOfNotNull(inner.toString().takeIf { it.isNotBlank() }) else listOf(s.text)
                        }
                        val (from, to) = lambdaInside(literal)
                        out += KotlinEdit(from, to, "\n$lstep" + all.joinToString("\n$lstep") + "\n$lbase")
                        return
                    }
                    // A class keeps a blank line before it, as the formatter puts one there.
                    val kept = listOfNotNull(inner.toString().takeIf { it.isNotBlank() })
                    val before = statements.map { reindent(it, indent, base) }
                    val text = if (host is KtClassOrObject && before.isNotEmpty() && kept.isNotEmpty()) before.joinToString("\n$base") + "\n\n$base" + kept.single()
                        else (before + kept).joinToString("\n$base")
                    out += KotlinEdit(start, host.textRange.endOffset, text)
                }
                Host.RUN -> {
                    // The value the block ends on, with no parentheses its place outside the block would want (`run { …; 33 + 33 }`).
                    val value = if (host === element && main != null) reindent(main, indent, here) else inner.toString()
                    val body = (lines + listOfNotNull(reindent(value, base, step).takeIf { it.isNotBlank() })).joinToString("\n$step")
                    // In a delegation's expression, the lambda in parentheses (`run({ })`), as IntelliJ writes it there.
                    val delegated = host.getStrictParentOfType<KtDelegatedSuperTypeEntry>() != null
                    // A parameter list's last default value made lines: its `)` on a line of its own, as the formatter puts it.
                    val parameter = host.parent as? KtParameter
                    val list = parameter?.parent as? KtParameterList
                    val close = if (list != null && list.parameters.lastOrNull() === parameter && parameter.nextSibling === list.rightParenthesis) "\n${KotlinIntentions.indentOf(list)}" else ""
                    out += KotlinEdit(start, host.textRange.endOffset, (if (delegated) "run({\n$step$body\n$base})" else "run {\n$step$body\n$base}") + close)
                }
                Host.BRANCH -> {
                    // A branch made a block, its brace on the line of what it belongs to.
                    val owner = host.parent.let { if (it is KtWhenEntry) it else it.parent }
                    val obase = KotlinIntentions.indentOf(owner)
                    val ostep = "$obase    "
                    val body = (statements.map { reindent(it, indent, ostep) } + listOfNotNull(reindent(inner.toString(), base, ostep).takeIf { it.isNotBlank() })).joinToString("\n$ostep")
                    val blank = PsiTreeUtil.prevLeaf(host) as? PsiWhiteSpace
                    out += KotlinEdit(blank?.textRange?.startOffset ?: start, host.textRange.endOffset, " {\n$ostep$body\n$obase}")
                }
                Host.BODY -> {
                    val function = host.parent as KtDeclarationWithBody
                    val fbase = KotlinIntentions.indentOf(function)
                    val fstep = "$fbase    "
                    val unit = returnsUnit(module[index], function)
                    val last = (if (unit) "" else "return ") + reindent(inner.toString(), fbase, fstep)
                    // No value left (a Unit function's): its statements only, no blank line after them.
                    val body = (statements.map { reindent(it, indent, fstep) } + listOfNotNull(last.takeIf { it.isNotBlank() })).joinToString("\n$fstep")
                    val from = (function as? KtCallableDeclaration)?.typeReference ?: (function as? KtFunction)?.valueParameterList
                        ?: function.equalsToken?.let { PsiTreeUtil.prevLeaf(it)?.let { l -> if (l is PsiWhiteSpace) PsiTreeUtil.prevLeaf(l) else l } } ?: host
                    val type = if (!unit && function is KtNamedFunction && function.typeReference == null) returnTypeText(module[index], function)?.let { ": $it" } ?: "" else ""
                    out += KotlinEdit(from.textRange.endOffset, host.textRange.endOffset, "$type {\n$fstep$body\n$fbase}")
                }
            }
        }

        enum class Host { STATEMENT, BRANCH, BODY, RUN }

        /** Whether [function] gives Unit, as an expression body converted to a block then writes no `return`. */
        fun returnsUnit(resolved: KotlinAnalysis.Resolved, function: KtDeclarationWithBody): Boolean {
            val symbol = resolved.declarations[function]?.firstOrNull() as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> ?: return false
            val type = runCatching { symbol.resolvedReturnType }.getOrNull() ?: return false
            return (type as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId == org.jetbrains.kotlin.name.StandardClassIds.Unit
        }

        /** [function]'s return type as code, which a body converted to a block declares. */
        fun returnTypeText(resolved: KotlinAnalysis.Resolved, function: KtDeclarationWithBody): String? {
            val symbol = resolved.declarations[function]?.firstOrNull() as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> ?: return null
            val type = runCatching { symbol.resolvedReturnType }.getOrNull() ?: return null
            val text = KotlinTypeText(resolved)
            return text.render(text.approximate(type))
        }

        /** A `null` the code gives, given the declaration's [type] (`null as Int?`), which a use may need to call on it, as `CodeToInlineBuilder` writes it. */
        fun nullTyped(code: Code, type: String?) {
            val main = code.main ?: return
            if (type == null || type == "Nothing?" || main.node.elementType != org.jetbrains.kotlin.KtNodeTypes.NULL) return
            code.extra += KotlinEdit(main.textRange.startOffset, main.textRange.endOffset, "null as $type")
        }

        /** The edits that put [text] in place of [old]: parenthesised where what is around it needs, in a string as its entries or braced. */
        fun placed(old: KtExpression, given: String): List<KotlinEdit> {
            val parent = old.parent
            if (parent is KtStringTemplateEntryWithExpression) return intoTemplate(parent, given)
            val first = factory.createExpression(given)
            val text = rangesSpaced(first) ?: given
            val parsed = if (text === given) first else factory.createExpression(text)
            val wrapped = if (parent is KtExpression && KtPsiUtil.areParenthesesNecessary(parsed, old, parent) || parent is KtValueArgument && breaksArguments(parent, text)) "($text)" else text
            // A sign after an operator written against it (`5-x` given `-y`): the operator spaced, as the formatter writes it (`5 - -y`).
            if (parent is KtBinaryExpression && parent.right === old && wrapped.firstOrNull().let { it == '-' || it == '+' } && parent.left != null &&
                parent.operationReference.text.last() == wrapped.first() && old.prevSibling !is PsiWhiteSpace) {
                return listOf(KotlinEdit(parent.left!!.textRange.endOffset, old.textRange.endOffset, " ${parent.operationReference.text} $wrapped"))
            }
            return listOf(KotlinEdit(old.textRange.startOffset, old.textRange.endOffset, wrapped))
        }

        /**
         * The `if`, `while` or `do`-`while` whose condition [element] is in, on the condition's first line, where the
         * formatter gives what follows a continuation indent (CONTINUATION_INDENT_IN_IF_CONDITIONS).
         */
        fun inCondition(element: KtExpression): KtExpression? {
            for (p in element.parents) {
                if (p is KtBlockExpression || p is KtDeclaration) return null
                val container = p as? KtContainerNode ?: continue
                val owner = container.parent
                val condition = when (owner) {
                    is KtIfExpression -> owner.condition
                    is KtWhileExpressionBase -> owner.condition
                    else -> null
                } ?: continue
                if (container !== condition.parent) continue
                val start = condition.textRange.startOffset
                return (owner as KtExpression).takeIf { '\n' !in element.containingFile.text.substring(start, element.textRange.startOffset) }
            }
            return null
        }

        /** [expression]'s text with each range operator against its operands (`1..2`), as the formatter writes it; null where it has none spaced. */
        fun rangesSpaced(expression: KtExpression): String? {
            val out = ArrayList<IntRange>()
            expression.accept(object : KtTreeVisitorVoid() {
                override fun visitBinaryExpression(e: KtBinaryExpression) {
                    val op = e.operationReference
                    if (op.getReferencedNameElementType() == KtTokens.RANGE || op.getReferencedNameElementType() == KtTokens.RANGE_UNTIL) {
                        (op.prevSibling as? PsiWhiteSpace)?.takeIf { '\n' !in it.text }?.let { out += it.textRange.startOffset until it.textRange.endOffset }
                        (op.nextSibling as? PsiWhiteSpace)?.takeIf { '\n' !in it.text }?.let { out += it.textRange.startOffset until it.textRange.endOffset }
                    }
                    super.visitBinaryExpression(e)
                }
            })
            if (out.isEmpty()) return null
            val base = expression.textRange.startOffset
            val text = StringBuilder(expression.text)
            for (r in out.sortedByDescending { it.first }) text.delete(r.first - base, r.last + 1 - base)
            return text.toString()
        }

        /** Where statements put at [element] go, and how: the first of what it is in that can take them, else it wrapped in `run { }`. */
        fun hostOf(element: KtExpression): Pair<KtExpression, Host> {
            for (e in sequenceOf<PsiElement>(element) + element.parents) {
                if (e !is KtExpression) continue
                val parent = e.parent
                if (parent is KtContainerNodeForControlStructureBody && e !is KtBlockExpression || parent is KtWhenEntry && e !is KtBlockExpression) return e to Host.BRANCH
                if (parent is KtDeclarationWithBody && parent.bodyExpression === e && e !is KtBlockExpression) return e to Host.BODY
                if (parent is KtBlockExpression) return e to Host.STATEMENT
                if (parent is KtBinaryExpression) return e to Host.RUN
            }
            return element to Host.RUN
        }

        /** Whether [text] in place of [argument]'s expression would be read as other arguments (`a(b < c, d > (e))` a call of `b<c, d>`). */
        fun breaksArguments(argument: KtValueArgument, text: String): Boolean {
            val list = argument.parent as? KtValueArgumentList ?: return false
            val expression = argument.getArgumentExpression() ?: return false
            val start = list.textRange.startOffset
            val made = list.text.replaceRange(expression.textRange.startOffset - start, expression.textRange.endOffset - start, text)
            val call = runCatching { factory.createExpression("f$made") as? KtCallExpression }.getOrNull() ?: return true
            return call.valueArguments.size != list.arguments.size
        }

        /** Puts [text] in place of the expression of a string's [entry] (`replacedWithStringTemplate`, and `${x}` made `$x`). */
        fun intoTemplate(entry: KtStringTemplateEntryWithExpression, text: String): List<KotlinEdit> {
            val out = ArrayList<KotlinEdit>()
            val parsed = factory.createExpression(text)
            val template = entry.parent as KtStringTemplateExpression
            if (parsed is KtStringTemplateExpression && template.firstChild.text == parsed.firstChild.text) {
                // Its entries in place of the entry, the names either side of them braced where a letter would follow.
                val entries = parsed.entries
                val inner = entries.joinToString("") { it.text }
                var written = inner
                val prev = entry.prevSibling as? KtSimpleNameStringTemplateEntry
                if (prev != null && inner.isNotEmpty() && Character.isJavaIdentifierPart(inner[0])) {
                    out += KotlinEdit(prev.textRange.startOffset, prev.textRange.endOffset, "\${${prev.expression?.text}}")
                }
                val last = entries.lastOrNull() as? KtSimpleNameStringTemplateEntry
                val following = entry.nextSibling?.text?.firstOrNull()
                if (last != null && following != null && Character.isJavaIdentifierPart(following)) {
                    written = inner.dropLast(last.textLength) + "\${${last.expression?.text}}"
                }
                out += KotlinEdit(entry.textRange.startOffset, entry.textRange.endOffset, written)
                return out
            }
            val following = entry.nextSibling?.text?.firstOrNull()
            val bare = (parsed is KtNameReferenceExpression || parsed is KtThisExpression && parsed.getLabelName() == null) &&
                (following == null || !Character.isJavaIdentifierPart(following))
            // One of more than one line on lines of its own between the braces, indented, as the formatter puts it.
            val here = KotlinIntentions.indentOf(entry.parent as KtElement)
            val braced = if ('\n' in text) "\${\n$here    ${text.replace("\n", "\n    ")}\n$here}" else "\${$text}"
            out += KotlinEdit(entry.textRange.startOffset, entry.textRange.endOffset, if (bare) "$$text" else braced)
            return out
        }

        /** The imports the code needs in the module's file [index]: the top-level declarations it names that the file does not see. */
        fun importsFor(index: Int, code: Code) {
            val file = module[index].file
            if (file === home.file) return
            for ((fq, alias) in code.aliasedNames) {
                if (file.importDirectives.none { it.importedFqName == fq && it.aliasName == alias }) aliasImports[index] += "${fq.asString()} as $alias"
            }
            for (fq in code.topLevelNames) {
                if (fq.parent() == file.packageFqName) continue
                if (file.importDirectives.any { it.importedFqName == fq && it.aliasName == null || it.isAllUnder && it.importedFqName == fq.parent() }) continue
                imports[index] += fq
            }
        }

        /**
         * What the code's `this` is at [name], a use that writes none (`CodeInliner`'s implicit receiver): an object by its
         * name, a class's `this` where the use is in it, null where the use has no implicit receiver.
         */
        fun implicitReceiverText(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): String? {
            val bound = implicitBound(resolved, name)
            // A member of an object named without its object (imported, or read in it): the object, by its name where the
            // use is outside it, as the reference shortener leaves it.
            val psi = (bound?.source as? KtPsiSourceElement)?.psi ?: owner?.takeIf { bound == null && !extension && it is KtObjectDeclaration } ?: return null
            if (psi is KtObjectDeclaration && !psi.isObjectLiteral() && !PsiTreeUtil.isAncestor(psi, name, true)) {
                return if (psi.isCompanion()) (psi.containingClassOrObject?.name ?: psi.name) else psi.name
            }
            // Labelled where a nearer receiver is there (`this@foo` in a `with`).
            return bound?.let { thisText(resolved, name, it) } ?: "this"
        }

        /** What the receiver the use [name] leaves out is bound to; a call on a receiver written: the qualified expression's, its dispatch receiver left out. */
        private fun implicitBound(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): FirBasedSymbol<*>? {
            val qualified = ((name.parent as? KtCallExpression)?.takeIf { it.calleeExpression === name } ?: name).getQualifiedExpressionForSelector()
            val receivers = resolved.implicitReceivers[name].orEmpty() + resolved.implicitReceivers[name.parent].orEmpty() + qualified?.let { resolved.implicitReceivers[it] }.orEmpty()
            return receivers.firstOrNull()?.calleeReference?.boundSymbol
        }

        /** The statement of a block [element] is in, where its code can be put before it. */
        fun statementOf(element: KtExpression): KtExpression? =
            (sequenceOf<PsiElement>(element) + element.parents).firstOrNull { it.parent is KtBlockExpression } as? KtExpression

        /** Deletes [element], a use whose value is not used, as IntelliJ deletes the stub it puts in its place. */
        fun deleteStatement(index: Int, element: KtExpression) {
            // A `when`'s subject: the `when` left without one, its parentheses too.
            val subjectOf = element.parents.firstOrNull { it !is KtParenthesizedExpression } as? KtWhenExpression
            val left = subjectOf?.leftParenthesis
            val right = subjectOf?.rightParenthesis
            if (subjectOf != null && left != null && right != null && subjectOf.subjectExpression?.let { KtPsiUtil.safeDeparenthesize(it) } === element) {
                val from = (left.prevSibling as? PsiWhiteSpace)?.textRange?.startOffset ?: left.textRange.startOffset
                edits[index] += KotlinEdit(from, right.textRange.endOffset, "")
                return
            }
            // A lambda's one statement: the lambda left empty, `{ }`.
            val block = element.parent as? KtBlockExpression
            val literal = block?.parent as? KtFunctionLiteral
            if (literal != null && block.statements.singleOrNull() === element) {
                val (from, to) = lambdaInside(literal)
                edits[index] += KotlinEdit(from, to, if ('\n' in literal.text) "\n" + KotlinIntentions.indentOf(literal) else " ")
                return
            }
            delete(index, element)
        }

        /** Where [literal]'s statements and the blanks around them are: after its `{` (or its `->`), before its `}`. */
        fun lambdaInside(literal: KtFunctionLiteral): Pair<Int, Int> =
            (literal.arrow ?: literal.lBrace).textRange.endOffset to (literal.rBrace?.textRange?.startOffset ?: literal.textRange.endOffset)

        /** Deletes [declaration] (its companion object where it is all that object holds) and the `override` of what overrides it. */
        fun deleteDeclaration(declaration: KtNamedDeclaration) {
            // A library's is read-only, and kept.
            if (target.compiled != null) return
            val companion = declaration.containingClassOrObject as? KtObjectDeclaration
            if (companion != null && companion.isCompanion() && companion.declarations.singleOrNull() === declaration && companion.superTypeListEntries.isEmpty()) delete(target.file, companion)
            else if ((declaration.parent as? KtWhenExpression)?.subjectVariable === declaration) {
                // A `when`'s subject variable: its value the subject (`when (s.length)`).
                val value = (declaration as KtProperty).initializer!!
                edits[target.file] += KotlinEdit(declaration.textRange.startOffset, declaration.textRange.endOffset, current(value))
            }
            else delete(target.file, declaration)
            // A member deleted reformats its class, which takes the blank lines that begin the file before it, as the formatter does.
            val top = declaration.parents.lastOrNull { it.parent is KtFile } as? KtClassOrObject
            val lead = top?.prevSibling as? PsiWhiteSpace
            if (top != null && top !== declaration && lead != null && lead.textRange.startOffset == 0) edits[target.file] += KotlinEdit(0, lead.textRange.endOffset, "")
            for ((index, member) in overrides()) {
                val modifiers = member.modifierList ?: continue
                val overridden = overriddenInModule(member)
                for (keyword in listOf(KtTokens.FINAL_KEYWORD, KtTokens.OVERRIDE_KEYWORD)) {
                    val token = modifiers.getModifier(keyword) ?: continue
                    val end = (PsiTreeUtil.nextLeaf(token) as? PsiWhiteSpace)?.textRange?.endOffset ?: token.textRange.endOffset
                    edits[index] += KotlinEdit(token.textRange.startOffset, end, if (keyword == KtTokens.OVERRIDE_KEYWORD && overridden && !member.hasModifier(KtTokens.OPEN_KEYWORD)) "open " else "")
                }
            }
        }

        /** The members of the module whose one direct super is the declaration, by their file. */
        fun overrides(): List<Pair<Int, KtCallableDeclaration>> {
            val out = ArrayList<Pair<Int, KtCallableDeclaration>>()
            for ((index, resolved) in module.withIndex()) {
                resolved.file.accept(object : KtTreeVisitorVoid() {
                    override fun visitDeclaration(member: KtDeclaration) {
                        if (member is KtCallableDeclaration && member.hasModifier(KtTokens.OVERRIDE_KEYWORD)) {
                            val symbol = callableOf(resolved, member)
                            if (symbol != null && direct(resolved, symbol).singleOrNull()?.let { it in symbols } == true) out += index to member
                        }
                        super.visitDeclaration(member)
                    }
                })
            }
            return out
        }

        fun callableOf(resolved: KotlinAnalysis.Resolved, member: KtDeclaration) =
            resolved.declarations[member]?.firstOrNull { it is org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> } as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>

        /** What [symbol] overrides directly: of what it overrides, those nothing else it overrides overrides. */
        fun direct(resolved: KotlinAnalysis.Resolved, symbol: org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>): List<FirBasedSymbol<*>> {
            val all = KotlinUsages.overriddenOf(resolved, symbol)
            return all.filter { s -> all.none { other -> other !== s && other is org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> && s in KotlinUsages.overriddenOf(resolved, other) } }
        }

        /** Whether a member of the module overrides [member]. */
        fun overriddenInModule(member: KtCallableDeclaration): Boolean {
            val index = module.indexOfFirst { it.file === member.containingFile }
            val symbol = callableOf(module[index], member) ?: return false
            return module.any { resolved ->
                var found = false
                resolved.file.accept(object : KtTreeVisitorVoid() {
                    override fun visitDeclaration(other: KtDeclaration) {
                        if (!found && other !== member && other is KtCallableDeclaration && other.hasModifier(KtTokens.OVERRIDE_KEYWORD)) {
                            val s = callableOf(resolved, other)
                            if (s != null && symbol in KotlinUsages.overriddenOf(resolved, s)) found = true
                        }
                        super.visitDeclaration(other)
                    }
                })
                found
            }
        }

        /**
         * Deletes [element], the blanks either side of it made one, as IntelliJ deletes it and the formatter joins what
         * was around it: the more line breaks of the two, the indent of what follows.
         */
        fun delete(index: Int, element: PsiElement) {
            // A statement's `;` goes with it, and what is between them.
            val semicolon = generateSequence(element.nextSibling) { it.nextSibling }.firstOrNull { it !is PsiWhiteSpace && it !is PsiComment }
                ?.takeIf { it.node.elementType == KtTokens.SEMICOLON && '\n' !in element.parent.text.substring(element.textRange.endOffset - element.parent.textRange.startOffset, it.textRange.startOffset - element.parent.textRange.startOffset) }
            val last = semicolon ?: element
            val prev = element.prevSibling as? PsiWhiteSpace
            val next = last.nextSibling as? PsiWhiteSpace
            val out = edits[index]
            val end = last.textRange.endOffset
            when {
                // At the file's start the blank before it stays as it is.
                prev != null && next != null && prev.textRange.startOffset == 0 && prev.parent is KtFile -> out += KotlinEdit(element.textRange.startOffset, next.textRange.endOffset, "")
                // The one member of a body on one line: `{}`.
                prev != null && next != null && '\n' !in prev.text && '\n' !in next.text &&
                    prev.prevSibling?.node?.elementType == KtTokens.LBRACE && next.nextSibling?.node?.elementType == KtTokens.RBRACE ->
                    out += KotlinEdit(prev.textRange.startOffset, next.textRange.endOffset, "")
                prev != null && next != null -> {
                    // The more blank lines of those around it, but before a closing brace or the end those before it.
                    val closing = next.nextSibling == null || next.nextSibling.node.elementType == KtTokens.RBRACE
                    val breaks = minOf(3, if (closing) prev.text.count { it == '\n' } else maxOf(prev.text.count { it == '\n' }, next.text.count { it == '\n' }))
                    val blank = if (breaks == 0) next.text else "\n".repeat(breaks) + next.text.substringAfterLast('\n')
                    out += KotlinEdit(prev.textRange.startOffset, next.textRange.endOffset, blank)
                }
                prev != null -> out += KotlinEdit(prev.textRange.startOffset, end, "")
                next != null -> out += KotlinEdit(element.textRange.startOffset, next.textRange.endOffset, "")
                else -> out += KotlinEdit(element.textRange.startOffset, end, "")
            }
        }

        /** Whether the code made, [main] (its receiver and arguments put in), is kept where its value is not used, as IntelliJ asks of the code inlined. */
        fun keepsMade(main: String, code: Code): Boolean =
            keepsValue(runCatching { factory.createExpression(main) }.getOrNull() ?: code.main, 0)

        /** Whether [expression]'s value must be kept (computed once, or at all when [usageCount] is 0), as `shouldKeepValue` tells. */
        fun keepsValue(expression: KtExpression?, usageCount: Int): Boolean {
            if (usageCount == 1) return false
            val sideEffectOnly = usageCount == 0
            return when (expression) {
                is KtSimpleNameExpression -> false
                is KtQualifiedExpression -> keepsValue(expression.receiverExpression, usageCount) || keepsValue(expression.selectorExpression, usageCount)
                is KtUnaryExpression -> expression.operationToken in setOf(KtTokens.PLUSPLUS, KtTokens.MINUSMINUS) || keepsValue(expression.baseExpression, usageCount)
                is KtStringTemplateExpression -> expression.entries.any { if (sideEffectOnly) keepsValue(it.expression, usageCount) else it is KtStringTemplateEntryWithExpression }
                is KtThisExpression, is KtSuperExpression, is KtConstantExpression -> false
                is KtParenthesizedExpression -> keepsValue(expression.expression, usageCount)
                is KtArrayAccessExpression -> !sideEffectOnly || keepsValue(expression.arrayExpression, usageCount) || expression.indexExpressions.any { keepsValue(it, usageCount) }
                is KtBinaryExpression -> !sideEffectOnly || expression.operationToken == KtTokens.IDENTIFIER || keepsValue(expression.left, usageCount) || keepsValue(expression.right, usageCount)
                is KtIfExpression -> !sideEffectOnly || keepsValue(expression.condition, usageCount) || keepsValue(expression.then, usageCount) || keepsValue(expression.`else`, usageCount)
                is KtBinaryExpressionWithTypeRHS -> !(sideEffectOnly && KtPsiUtil.isNullConstant(expression.left))
                is KtClassLiteralExpression, is KtCallableReferenceExpression -> false
                null -> false
                else -> true
            }
        }

        /** Whether [expression]'s value is used, as the Analysis API's `isUsedAsExpression` tells of the code IntelliJ inlines into. */
        fun usedAsExpression(expression: KtExpression): Boolean {
            val parent = expression.parent
            return when (parent) {
                is KtBlockExpression -> {
                    if (parent.statements.lastOrNull() !== expression) return false
                    when (val owner = parent.parent) {
                        is KtFunctionLiteral -> lambdaValueUsed(owner)
                        // A loop's body gives no value.
                        is KtContainerNodeForControlStructureBody, is KtWhenEntry -> (owner.parent as? KtExpression)?.takeIf { it !is KtLoopExpression }?.let(::usedAsExpression) ?: false
                        else -> false
                    }
                }
                is KtContainerNodeForControlStructureBody -> when (val control = parent.parent) {
                    is KtIfExpression -> usedAsExpression(control)
                    else -> false
                }
                is KtWhenEntry -> (parent.parent as? KtWhenExpression)?.let(::usedAsExpression) ?: false
                is KtFile, is KtClassBody -> false
                is KtLabeledExpression, is KtParenthesizedExpression -> usedAsExpression(parent as KtExpression)
                // A `when`'s subject that no branch tests (`else` alone).
                is KtWhenExpression -> parent.subjectExpression !== expression || parent.entries.any { !it.isElse }
                else -> true
            }
        }

        /**
         * Whether [literal]'s value is used: not where what it is given to declares it gives Unit (or a type argument
         * written makes it), its last statement's value then coerced to Unit.
         */
        fun lambdaValueUsed(literal: KtFunctionLiteral): Boolean {
            val resolved = module.firstOrNull { it.file === literal.containingFile } ?: return true
            val lambda = literal.parent as? KtLambdaExpression ?: return true
            val call = (lambda.parent as? KtValueArgument)?.getStrictParentOfType<KtCallElement>()
            val fir = call?.let { resolved.argumentCalls[it] }
            val mapping = (fir?.argumentList as? org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList)?.mapping
            val parameter = mapping?.entries?.firstOrNull { (it.key.source as? KtPsiSourceElement)?.psi === lambda }?.value
            if (parameter != null) {
                val type = (parameter.returnTypeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType as? org.jetbrains.kotlin.fir.types.ConeClassLikeType
                val returns = type?.typeArguments?.lastOrNull() as? org.jetbrains.kotlin.fir.types.ConeKotlinType ?: return true
                if (returns is org.jetbrains.kotlin.fir.types.ConeTypeParameterType) return call.typeArgumentList == null
                return (returns as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId != org.jetbrains.kotlin.name.StandardClassIds.Unit
            }
            val anonymous = resolved.declarations[literal].orEmpty().firstNotNullOfOrNull { it as? org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol } ?: return true
            return !givesUnit(anonymous)
        }

        /** [text], written for lines indented [from], indented [to] past its first line. */
        fun reindent(text: String, from: String, to: String): String {
            if ('\n' !in text || from == to) return text
            return text.lines().mapIndexed { i, line ->
                if (i == 0) line else if (line.startsWith(from)) to + line.removePrefix(from) else line
            }.joinToString("\n")
        }
    }

    /**
     * The code to inline (`CodeToInline`): the statements of the declaration's body ([statements]) and the expression it
     * gives ([main]), where they read the declaration's receivers (a `this` written, or one left out before a member
     * they read) and its parameters, which each use's receivers and arguments take the place of.
     */
    private class Code(val inliner: Inliner, val body: KtExpression?, val main: KtExpression?, val statements: List<KtExpression> = emptyList()) {
        /** Edits made to the code at every use, besides its receivers and parameters. */
        val extra = ArrayList<KotlinEdit>()

        val indent = KotlinIntentions.indentOf(main ?: statements.firstOrNull() ?: (body as? KtBlockExpression)?.statements?.firstOrNull() ?: body!!)
        private val parts: List<KtExpression> = statements + listOfNotNull(main)

        /** The comments of the body's block before each of its statements (from the line after the last), and after it on its line, which go with it (`CommentHolder`). */
        private val commentsBefore = HashMap<PsiElement, String>()
        private val commentsAfter = HashMap<PsiElement, String>()

        /** The comments after the body's last statement. */
        private var commentsAtEnd: String? = null

        init {
            val block = body as? KtBlockExpression
            if (block != null) {
                val text = block.containingFile.text
                var from = -1
                var to = -1
                var on: PsiElement? = null
                fun flush(into: HashMap<PsiElement, String>?, key: PsiElement?) {
                    if (from < 0) return
                    val comments = text.substring(from, to)
                    if (into != null && key != null) into[key] = comments else commentsAtEnd = comments
                    from = -1
                }
                for (child in generateSequence(block.firstChild) { it.nextSibling }) {
                    when {
                        child === block.lBrace || child === block.rBrace -> {}
                        child is PsiWhiteSpace -> if ('\n' in child.text && on != null) { flush(commentsAfter, on); on = null }
                        child is PsiComment -> { if (from < 0) from = child.textRange.startOffset; to = child.textRange.endOffset }
                        child is KtExpression -> { flush(commentsBefore, child); on = child }
                    }
                }
                if (on != null) flush(commentsAfter, on) else flush(null, null)
            }
        }

        /** The element of the body the code's value is: its `return`, where it has one. */
        private val valueAt: PsiElement? = main?.let { m -> (m.parent as? KtReturnExpression)?.takeIf { it.returnedExpression === m } ?: m }
            ?: (body as? KtBlockExpression)?.statements?.lastOrNull()?.takeIf { it is KtReturnExpression && it !in statements }

        /** The comments before the code's value (or its `return` with none) and after it on its line, and those after it to the body's end. */
        private val valueBefore get() = valueAt?.let(commentsBefore::get)
        private val valueAfter get() = valueAt?.let(commentsAfter::get)

        /** The comments that go with the value, as lines, where the value itself goes nowhere. */
        val valueComments: List<String> get() = listOfNotNull(valueBefore, valueAfter, commentsAtEnd)

        /** [text], the value, with its comments: those before it on lines before it, those after it after it. */
        fun commented(text: String): String = buildString {
            valueBefore?.let { append(it).append('\n').append(indent) }
            append(text)
            valueAfter?.let { append(' ').append(it) }
            commentsAtEnd?.let { append('\n').append(indent).append(it) }
        }

        /** A statement's [text] with its comments. */
        private fun commented(statement: KtExpression, text: String): String = buildString {
            commentsBefore[statement]?.let { append(it).append('\n').append(indent) }
            append(text)
            commentsAfter[statement]?.let { append(' ').append(it) }
        }

        /**
         * A use of a receiver: a `this` written ([written]), or where a member read leaves it out ([at]); [extension]: the
         * declaration's own receiver's; [shadowed]: inside a receiver of the code's own (a lambda with a receiver, a class).
         */
        class ReceiverUse(val at: KtExpression, val written: Boolean, val extension: Boolean, val shadowed: Boolean)

        val receiverUses = ArrayList<ReceiverUse>()

        /** Each use of each of the declaration's (or its setter's) parameters. */
        val parameterUses = ArrayList<Pair<KtSimpleNameExpression, Any>>()

        /** The top-level declarations the code names, which a file of another package must import. */
        val topLevelNames = LinkedHashSet<org.jetbrains.kotlin.name.FqName>()

        /** Those it names by an import's alias, with the alias. */
        val aliasedNames = LinkedHashSet<Pair<org.jetbrains.kotlin.name.FqName, String>>()

        /** A call of the code's argument [argument], the use of the code's [parameter] it is (where it is one), what it goes to [name]d, and whether that has a default ([droppable]). */
        class CallArgument(val argument: KtValueArgument, val parameter: Any?, val name: String?, val droppable: Boolean, val default: String?)

        /** A call of the code's, its arguments in parentheses. */
        class DefaultableCall(val call: KtCallExpression, val list: KtValueArgumentList, val arguments: List<CallArgument>)

        /** The code's calls given one of its parameters as it is, as an argument (which a use naming it names, or leaving it to its default drops). */
        val defaultable: List<DefaultableCall> by lazy {
            val out = ArrayList<DefaultableCall>()
            for (part in parts) part.accept(object : KtTreeVisitorVoid() {
                override fun visitCallExpression(call: KtCallExpression) {
                    super.visitCallExpression(call)
                    val list = call.valueArgumentList ?: return
                    val mapping = (inliner.home.argumentCalls[call]?.argumentList as? org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList)?.mapping ?: return
                    val arguments = list.arguments.map { argument ->
                        val expression = argument.getArgumentExpression()
                        val target = mapping.entries.firstOrNull { (e, _) -> (e.source as? KtPsiSourceElement)?.psi.let { it === expression || it === argument } }?.value
                        val parameter = parameterUses.firstOrNull { it.first === expression }?.second
                        val default = if (target?.isVararg == true) "" else (target?.defaultValue?.source as? KtPsiSourceElement)?.psi?.text
                        CallArgument(argument, parameter, target?.name?.asString(), target != null && (target.defaultValue != null || target.isVararg), default)
                    }
                    if (arguments.any { it.parameter != null }) out += DefaultableCall(call, list, arguments)
                }
            })
            out
        }

        /** The variables the code's statements declare, which go where it is put. */
        val locals: List<KtNamedDeclaration> = statements.flatMap { s ->
            when (s) {
                is KtProperty -> listOf(s)
                is KtDestructuringDeclaration -> s.entries
                else -> emptyList()
            }
        }

        /** Each member of a companion the code reads on the companion left out (`bar`): where, its name, and the companion. */
        val companionUses = ArrayList<Triple<KtExpression, KtSimpleNameExpression, KtObjectDeclaration>>()

        /**
         * The companions' names the code's uses of their members need at [at] (`A.Companion.`): where it is outside the
         * companion's class, or a name there hides the member, as the reference shortener then keeps the qualifier whole.
         */
        fun companionsAt(at: KtExpression, taken: Set<String>): Map<KtExpression, String> = companionUses.mapNotNull { (use, name, companion) ->
            val owner = companion.containingClassOrObject ?: return@mapNotNull null
            if (PsiTreeUtil.isAncestor(owner, at, false) && name.getReferencedName() !in taken) return@mapNotNull null
            use to "${owner.name}.${companion.name ?: "Companion"}."
        }.toMap()

        /** Each use of each of [locals]. */
        val localUses = ArrayList<Pair<KtSimpleNameExpression, KtNamedDeclaration>>()

        init {
            val resolved = inliner.home
            val owner = inliner.ownerSymbol
            val own = inliner.symbols
            fun extensionBound(s: FirBasedSymbol<*>?): Boolean = inliner.extension && s != null && s in own || s is org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol &&
                (s.containingDeclarationSymbol in own || s.containingDeclarationSymbol.let { d -> own.any { o -> (o as? org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol)?.let { it.getterSymbol === d || it.setterSymbol === d } == true } })
            fun shadowed(e: KtExpression): Boolean {
                for (p in e.parents) {
                    if (parts.none { PsiTreeUtil.isAncestor(it, p, false) }) return false
                    val receiver = when (p) {
                        is KtFunctionLiteral -> (resolved.declarations[p].orEmpty() + resolved.declarations[p.parent].orEmpty())
                            .any { it is org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol && it.fir.receiverParameter != null }
                        is KtNamedFunction -> p.receiverTypeReference != null
                        is KtClassOrObject -> true
                        else -> false
                    }
                    if (receiver) return true
                }
                return false
            }
            for (part in parts) part.accept(object : KtTreeVisitorVoid() {
                override fun visitThisExpression(e: KtThisExpression) {
                    val bound = resolved.thisBound[e]
                    if (extensionBound(bound)) receiverUses += ReceiverUse(e, true, true, shadowed(e))
                    else if (owner != null && bound === owner) receiverUses += ReceiverUse(e, true, false, shadowed(e))
                    super.visitThisExpression(e)
                }

                override fun visitReferenceExpression(e: KtReferenceExpression) {
                    if (e is KtSimpleNameExpression && e.getQualifiedExpressionForSelector() == null && e.parent !is KtCallableReferenceExpression) {
                        val at: KtExpression = (e.parent as? KtCallExpression)?.takeIf { it.calleeExpression === e } ?: e
                        val receivers = resolved.implicitReceivers[e].orEmpty() + resolved.implicitReceivers[at].orEmpty()
                        val bound = receivers.map { it.calleeReference.boundSymbol }
                        if (bound.any(::extensionBound)) receiverUses += ReceiverUse(at, false, true, shadowed(at))
                        else if (owner != null && bound.any { it === owner }) receiverUses += ReceiverUse(at, false, false, shadowed(at))
                        else bound.firstNotNullOfOrNull { ((it as? org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol)?.source as? KtPsiSourceElement)?.psi as? KtObjectDeclaration }
                            ?.takeIf { it.isCompanion() && !PsiTreeUtil.isAncestor(it, e, false) }?.let { companionUses += Triple(at, e, it) }
                        val symbol = resolved.references[e] ?: resolved.calls[at]
                        val psi = (symbol?.let(KotlinUsages::original)?.source as? KtPsiSourceElement)?.psi
                        if (psi is KtParameter) parameterUses += e to psi
                        else if (psi is KtNamedDeclaration && psi in locals) localUses += e to psi
                        // A lambda's `it`, which has no declaration written: by its symbol.
                        else if (symbol is org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol && symbol.containingDeclarationSymbol in own) parameterUses += e to (psi ?: symbol)
                        if (psi is KtNamedDeclaration && psi.parent is KtFile && symbol !in own) psi.fqName?.let { fq ->
                            // Named by an import's alias (`import a.B as C`): that import, where the code goes.
                            if (e.getReferencedName() != psi.name) aliasedNames += fq to e.getReferencedName() else topLevelNames += fq
                        }
                    }
                    super.visitReferenceExpression(e)
                }
            })
        }

        /** The names the code reads. */
        val readNames: Set<String> by lazy {
            val out = HashSet<String>()
            for (part in parts) part.accept(object : KtTreeVisitorVoid() {
                override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                    if (localUses.none { it.first === expression }) out += expression.getReferencedName()
                    super.visitSimpleNameExpression(expression)
                }
            })
            out
        }

        /**
         * The edit that puts the lambda [argument] in place of [name], the last argument of a call, after the call's
         * parentheses (`moveLambdaOutsideParentheses`, as `InlinePostProcessor` moves it), or null where it is not that.
         */
        private fun trailingLambda(name: KtSimpleNameExpression, argument: String): KotlinEdit? {
            val value = name.parent as? KtValueArgument ?: return null
            val list = value.parent as? KtValueArgumentList ?: return null
            val call = list.parent as? KtCallExpression ?: return null
            if (value.isNamed() || value.getSpreadElement() != null || list.arguments.lastOrNull() !== value || call.lambdaArguments.isNotEmpty()) return null
            if (inliner.factory.createExpression(argument) !is KtLambdaExpression || !functionExpected(inliner.home, call, name)) return null
            val previous = list.arguments.getOrNull(list.arguments.size - 2)
            return if (previous == null) KotlinEdit(list.textRange.startOffset, list.textRange.endOffset, " $argument")
            else KotlinEdit(previous.textRange.endOffset, list.textRange.endOffset, ") $argument")
        }

        /** Whether the code is a call on the receiver, which a safe call makes safe (`r?.call()`) as it is. */
        fun safeQualifiable(extensionReceiver: Boolean): Boolean {
            val main = main ?: return false
            if (statements.isNotEmpty()) return false
            val receiverOfMain = (main as? KtQualifiedExpression)?.receiverExpression
            return receiverUses.any { it.extension == extensionReceiver && (it.at === main || it.at === receiverOfMain) }
        }

        fun receiverUses(extensionReceiver: Boolean): Int = receiverUses.count { it.extension == extensionReceiver }

        /**
         * The texts of the code at a use: its statements, and its value (null where it gives none). [extension] and
         * [dispatch] in place of the declaration's receivers (where they are written at the use, put before what leaves
         * them out too), [arguments] in place of its parameters; [safe] where the use calls on a nullable receiver
         * (`a?.b`), the call on it made safe.
         */
        /** How types are written at a use: by [text], the declaration's type parameters given [arguments]; [done] once written. */
        class Types(val text: KotlinTypeText, val arguments: Map<org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol, org.jetbrains.kotlin.fir.types.ConeKotlinType>, val done: () -> Unit)

        /** The declaration's own type parameters. */
        private val typeParameters: Set<org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol> =
            inliner.symbols.flatMap { (it as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.typeParameterSymbols.orEmpty() }.toSet()

        /**
         * The edits that write the types the code's calls infer (`insertExplicitTypeArguments`), and its types that name the
         * declaration's type parameters, with [types]' arguments for them; none where a type is not known there.
         */
        private fun typeEdits(types: Types): List<KotlinEdit> {
            val resolved = inliner.home
            val substitutor = if (types.arguments.isEmpty()) null else org.jetbrains.kotlin.fir.resolve.substitution.substitutorByMap(types.arguments, resolved.session)
            fun known(t: org.jetbrains.kotlin.fir.types.ConeKotlinType): Boolean = when (t) {
                is org.jetbrains.kotlin.fir.types.ConeErrorType -> false
                is org.jetbrains.kotlin.fir.types.ConeTypeParameterType -> t.lookupTag.typeParameterSymbol !in typeParameters
                is org.jetbrains.kotlin.fir.types.ConeFlexibleType -> known(t.lowerBound) && known(t.upperBound)
                is org.jetbrains.kotlin.fir.types.ConeClassLikeType -> t.typeArguments.all { a -> ((a as? org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection)?.type ?: (a as? org.jetbrains.kotlin.fir.types.ConeKotlinType))?.let(::known) ?: true }
                else -> true
            }
            fun text(t: org.jetbrains.kotlin.fir.types.ConeKotlinType): String? {
                val substituted = substitutor?.substituteOrSelf(t) ?: t
                return if (known(substituted)) types.text.render(types.text.approximate(substituted)) else null
            }
            fun mentionsOwn(t: org.jetbrains.kotlin.fir.types.ConeKotlinType): Boolean = when (t) {
                is org.jetbrains.kotlin.fir.types.ConeTypeParameterType -> t.lookupTag.typeParameterSymbol in typeParameters
                is org.jetbrains.kotlin.fir.types.ConeFlexibleType -> mentionsOwn(t.lowerBound)
                is org.jetbrains.kotlin.fir.types.ConeClassLikeType -> t.typeArguments.any { a -> ((a as? org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection)?.type ?: (a as? org.jetbrains.kotlin.fir.types.ConeKotlinType))?.let(::mentionsOwn) ?: false }
                else -> false
            }
            val out = ArrayList<KotlinEdit>()
            for (part in parts) part.accept(object : KtTreeVisitorVoid() {
                override fun visitCallExpression(call: KtCallExpression) {
                    super.visitCallExpression(call)
                    val callee = call.calleeExpression as? KtSimpleNameExpression ?: return
                    if (call.typeArgumentList != null) return
                    val fir = resolved.functionCalls[call] ?: return
                    val function = (fir.calleeReference as? org.jetbrains.kotlin.fir.references.FirResolvedNamedReference)?.resolvedSymbol as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> ?: return
                    val count = function.typeParameterSymbols.size
                    if (count == 0 || fir.typeArguments.size != count) return
                    val written = fir.typeArguments.map { a -> ((a as? org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance)?.typeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType?.let(::text) ?: return }
                    out += KotlinEdit(callee.textRange.endOffset, callee.textRange.endOffset, written.joinToString(", ", "<", ">"))
                }

                override fun visitTypeReference(reference: KtTypeReference) {
                    val type = resolved.types[reference]
                    if (substitutor != null && type != null && mentionsOwn(type)) {
                        text(type)?.let { out += KotlinEdit(reference.textRange.startOffset, reference.textRange.endOffset, it) }
                        return
                    }
                    super.visitTypeReference(reference)
                }
            })
            types.done()
            return out
        }

        /** The uses of a private member on `this` that [at], outside the member's class, cannot name without it (`this.i`). */
        fun privateOutside(at: PsiElement): Set<KtExpression> = receiverUses.filter { !it.written }.mapNotNullTo(HashSet()) { use ->
            val name = (use.at as? KtCallExpression)?.calleeExpression as? KtSimpleNameExpression ?: use.at as? KtSimpleNameExpression ?: return@mapNotNullTo null
            val symbol = (inliner.home.references[name] ?: inliner.home.calls[name] ?: inliner.home.calls[use.at]) as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> ?: return@mapNotNullTo null
            if (runCatching { symbol.resolvedStatus.visibility }.getOrNull() != org.jetbrains.kotlin.descriptors.Visibilities.Private) return@mapNotNullTo null
            val owner = ((symbol.source as? KtPsiSourceElement)?.psi as? KtDeclaration)?.containingClassOrObject ?: return@mapNotNullTo null
            use.at.takeIf { !PsiTreeUtil.isAncestor(owner, at, false) }
        }

        fun texts(
            extension: Inliner.Receiver?, dispatch: Inliner.Receiver?, arguments: Map<out Any, String>, safe: Boolean,
            explicit: Map<out Any, String> = emptyMap(), types: Types? = null, renamed: Map<KtNamedDeclaration, String> = emptyMap(),
            defaults: Set<Any> = emptySet(), named: Set<Any> = emptySet(), elements: Map<Any, List<String>> = emptyMap(), thisKept: Set<KtExpression> = emptySet(),
            boundReferences: Map<Any, String> = emptyMap(), braced: Set<Any> = emptySet(), companions: Map<KtExpression, String> = emptyMap(),
        ): Pair<List<String>, String?> {
            val edits = ArrayList<KotlinEdit>(extra)
            for ((use, prefix) in companions) edits += KotlinEdit(use.textRange.startOffset, use.textRange.startOffset, prefix)
            if (types != null) edits += typeEdits(types)
            for ((local, name) in renamed) local.nameIdentifier?.textRange?.let { edits += KotlinEdit(it.startOffset, it.endOffset, name) }
            for ((use, local) in localUses) renamed[local]?.let { edits += KotlinEdit(use.textRange.startOffset, use.textRange.endOffset, it) }
            for (use in receiverUses) {
                val given = (if (use.extension) extension else dispatch) ?: continue
                // `this` where a receiver of the code's own is nearer: with its label.
                val receiver = given.labelled?.takeIf { use.shadowed && given.text == "this" }?.let { Inliner.Receiver(it, null) } ?: given
                if (use.written) {
                    val qualified = use.at.parent as? KtDotQualifiedExpression
                    // `this.` before a member, the use's own `this` left out, as the reference shortener leaves it out.
                    if (receiver.text == "this" && qualified is KtDotQualifiedExpression && qualified.receiverExpression === use.at && !(safe && (qualified === main || use.at === (main as? KtQualifiedExpression)?.receiverExpression))) {
                        edits += KotlinEdit(use.at.textRange.startOffset, qualified.selectorExpression?.textRange?.startOffset ?: use.at.textRange.endOffset, "")
                    } else {
                        edits += inliner.placed(use.at, receiver.text)
                        // `this.call()` on a safe call's receiver: `r?.call()`.
                        val dot = (main as? KtDotQualifiedExpression)?.takeIf { safe && it.receiverExpression === use.at }?.operationTokenNode
                        if (dot != null) edits += KotlinEdit(dot.startOffset, dot.startOffset + dot.textLength, "?.")
                    }
                } else if (receiver.text != "this" || use.at in thisKept || safe && main != null && (use.at === main || use.at === (main as? KtQualifiedExpression)?.receiverExpression)) {
                    // A `this` written at the use left out where the code leaves it out, as the reference shortener leaves it, but before a safe call.
                    val probe = inliner.factory.createExpression("x.y") as KtDotQualifiedExpression
                    val written = receiver.written ?: inliner.factory.createExpression(receiver.text)
                    val r = if (KtPsiUtil.areParenthesesNecessary(written, probe.receiverExpression, probe)) "(${receiver.text})" else receiver.text
                    val dot = if (safe && main != null && (use.at === main || use.at === (main as? KtQualifiedExpression)?.receiverExpression)) "?." else "."
                    edits += KotlinEdit(use.at.textRange.startOffset, use.at.textRange.startOffset, "$r$dot")
                }
            }
            for ((name, parameter) in parameterUses) {
                // A lambda called where the parameter is, which has no expected type there: its types written.
                val parent = name.parent
                val called = parent is KtCallExpression && parent.calleeExpression === name ||
                    parent is KtDotQualifiedExpression && parent.receiverExpression === name && ((parent.selectorExpression as? KtCallExpression)?.calleeExpression as? KtSimpleNameExpression)?.getReferencedName() == "invoke"
                // A vararg given on to one (`*elements`): what the use gives it, in its place (`RemoveRedundantSpreadOperator`).
                val spread = (parent as? KtValueArgument)?.takeIf { it.getSpreadElement() != null }
                val given = elements[parameter]
                if (spread != null && given != null) {
                    edits += KotlinEdit(spread.textRange.startOffset, spread.textRange.endOffset, given.joinToString(", "))
                    continue
                }
                val argument = (if (called) explicit[parameter] else null) ?: arguments[parameter] ?: continue
                // A reference given where the parameter is called: the function it names called (`action(42)` given `::println`: `println(42)`).
                val reference = if (parent is KtCallExpression && parent.calleeExpression === name) runCatching { inliner.factory.createExpression(argument) }.getOrNull() as? KtCallableReferenceExpression else null
                if (reference != null && reference.receiverExpression == null) {
                    edits += KotlinEdit(name.textRange.startOffset, name.textRange.endOffset, reference.callableReference.text)
                    continue
                }
                // One bound to what is before its `::` (`Foo::myToInt` of a companion): called on that (`Foo.myToInt("foo")`).
                val bound = if (parent is KtCallExpression && parent.calleeExpression === name) boundReferences[parameter] else null
                if (bound != null) {
                    edits += KotlinEdit(name.textRange.startOffset, name.textRange.endOffset, bound)
                    continue
                }
                val entry = parent as? KtSimpleNameStringTemplateEntry
                if (entry != null && parameter in braced) {
                    edits += KotlinEdit(entry.textRange.startOffset, entry.textRange.endOffset, "\${$argument}")
                    continue
                }
                val lambda = trailingLambda(name, argument)
                if (lambda != null) edits += lambda else edits += inliner.placed(name, argument)
            }
            fun textOf(part: PsiElement): String {
                val start = part.textRange.startOffset
                val out = StringBuilder(part.text)
                // At one offset, what replaces text before what is put in front of it (`i.` before `block` made a lambda).
                for (e in edits.filter { it.start >= start && it.end <= part.textRange.endOffset }.sortedWith(compareByDescending<KotlinEdit> { it.start }.thenByDescending { it.end })) out.replace(e.start - start, e.end - start, e.text)
                return out.toString()
            }
            // The arguments of the code's calls given a parameter the use names, and those after it, named
            // (`introduceNamedArguments`); then, from the last back, those that give a parameter the use leaves to its
            // default where what they go to has a default too, left out (`dropArgumentsForDefaultValues`), up to the first
            // by place that is not. Only where each is what the parameter it goes to has as its default, the code's
            // parameters it reads read as the parameters they go to.
            if (defaults.isNotEmpty() || named.isNotEmpty()) for (call in defaultable) {
                val candidate = call.arguments.map { it.parameter != null && it.parameter in defaults && it.droppable }
                val namedFrom = call.arguments.indexOfFirst { it.parameter != null && it.parameter in named && !it.argument.isNamed() }
                val naming = call.arguments.indices.map { i -> namedFrom >= 0 && i >= namedFrom && !call.arguments[i].argument.isNamed() && call.arguments[i].name != null }
                fun isNamed(i: Int) = call.arguments[i].argument.isNamed() || naming[i]
                if (true !in candidate && true !in naming) continue
                fun written(a: CallArgument): String {
                    val use = a.argument.getArgumentExpression().takeIf { a.parameter != null }
                    val given = a.parameter?.let { arguments[it] }
                    return if (use != null && given != null) (a.argument.getSpreadElement()?.let { "*" } ?: "") + given else textOf(a.argument)
                }
                // Each the same value as the default it would be left to, at this use: the use's, and the default of the
                // parameter it goes to given the call's other arguments.
                val values = call.arguments.mapNotNull { a -> (a.name ?: return@mapNotNull null) to written(a) }.toMap()
                fun same(a: CallArgument): Boolean {
                    val own = a.parameter as? KtParameter ?: return false
                    if (own.isVarArg) return a.default == ""
                    val mine = arguments[own] ?: return false
                    val theirs = a.default?.let { d -> inliner.factory.createExpression(d) } ?: return false
                    val out = StringBuilder(theirs.text)
                    val names = ArrayList<KtSimpleNameExpression>()
                    theirs.accept(object : KtTreeVisitorVoid() {
                        override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                            if (expression.getQualifiedExpressionForSelector() == null && expression.getReferencedName() in values) names += expression
                            super.visitSimpleNameExpression(expression)
                        }
                    })
                    for (n in names.sortedByDescending { it.textRange.startOffset }) out.replace(n.textRange.startOffset - theirs.textRange.startOffset, n.textRange.endOffset - theirs.textRange.startOffset, values.getValue(n.getReferencedName()))
                    return mine == out.toString()
                }
                // A lambda the last, by place, goes after the parentheses (`restoreFunctionLiteralArguments`) before any is dropped.
                val lastIndex = call.arguments.lastIndex
                val lambdaLast = lastIndex >= 0 && !isNamed(lastIndex) && call.arguments[lastIndex].argument.getSpreadElement() == null && call.call.lambdaArguments.isEmpty() &&
                    inliner.factory.createExpression(written(call.arguments[lastIndex])) is KtLambdaExpression
                val dropped = BooleanArray(call.arguments.size)
                for (i in call.arguments.indices.reversed()) {
                    if (candidate[i] && same(call.arguments[i])) dropped[i] = true else if (!isNamed(i) && !(lambdaLast && i == lastIndex)) break
                }
                if (true !in dropped && true !in naming) continue
                val list = call.list
                val kept = call.arguments.withIndex().filter { !dropped[it.index] }
                // A lambda the last, after the parentheses, and they too where nothing is left in them.
                val last = kept.lastOrNull()?.value
                val trailing = lambdaLast && kept.lastOrNull()?.index == lastIndex
                val inside = if (trailing) kept.dropLast(1) else kept
                val text = inside.joinToString(", ") { (i, a) -> if (naming[i]) "${a.name} = ${written(a)}" else written(a) }
                val start = list.textRange.startOffset
                val lambdaAfter = trailing || call.call.lambdaArguments.isNotEmpty()
                val end = if (inside.isEmpty() && lambdaAfter && !trailing && (list.nextSibling as? PsiWhiteSpace) != null) list.nextSibling.textRange.endOffset else list.textRange.endOffset
                // What goes before the parentheses (type arguments written) stays before them.
                val before = edits.filter { it.start == start && it.end == start }.joinToString("") { it.text }
                edits.removeAll { it.start >= start && it.end <= list.textRange.endOffset }
                val parentheses = if (inside.isEmpty() && lambdaAfter) "" else "($text)"
                edits += KotlinEdit(start, end, before + parentheses + (if (trailing) " " + written(last!!) else if (inside.isEmpty() && lambdaAfter) " " else ""))
            }
            return statements.map { commented(it, textOf(it)) } to main?.let(::textOf)
        }

        companion object {
            /**
             * The code of [function]'s body (`buildCodeToInline`): null, [Inliner.why] said, where it returns other than
             * once at its end.
             */
            fun ofFunction(inliner: Inliner, function: KtNamedFunction): Code? {
                // One with no body (`fun(x: Int)`) has no code to inline, as one whose sources are not there.
                val body = function.bodyExpression ?: run { inliner.why = "Inline Function refactoring cannot be applied: no sources attached"; return null }
                if (function.hasBlockBody()) {
                    val statements = (body as KtBlockExpression).statements
                    val returns = ArrayList<KtReturnExpression>()
                    body.accept(object : KtTreeVisitorVoid() {
                        override fun visitReturnExpression(expression: KtReturnExpression) {
                            val owner = expression.getStrictParentOfType<KtFunction>()
                            val label = expression.getLabelName()
                            if ((owner == null || owner === function) && (label == null || label == function.name)) returns += expression
                            super.visitReturnExpression(expression)
                        }
                    })
                    val last = statements.lastOrNull() as? KtReturnExpression
                    if (returns.any { it !== last }) {
                        inliner.why = CANNOT + if (returns.size > 1) "Inline Function is not supported for functions with multiple return statements."
                        else "Inline Function is not supported for functions with return statements not at the end of the body."
                        return null
                    }
                }
                return ofBody(inliner, function)
            }

            /** The code of [lambda]'s body: its last statement its value, unless it [returnsUnit]. */
            fun ofLambda(inliner: Inliner, lambda: KtFunctionLiteral, returnsUnit: Boolean): Code {
                val body = lambda.bodyExpression!!
                val statements = body.statements
                return if (returnsUnit || statements.isEmpty()) Code(inliner, body, null, statements) else Code(inliner, body, statements.last(), statements.dropLast(1))
            }

            /** Whether [statement] is a call of `kotlin.contracts.contract`. */
            private fun isContract(resolved: KotlinAnalysis.Resolved, statement: KtExpression): Boolean {
                val call = statement as? KtCallExpression ?: return false
                if ((call.calleeExpression as? KtSimpleNameExpression)?.getReferencedName() != "contract") return false
                val symbol = resolved.calls[call] ?: (call.calleeExpression?.let { resolved.references[it] })
                return (symbol as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.callableId?.asSingleFqName()?.asString() == "kotlin.contracts.contract"
            }

            /** The code of an accessor's or a function's body: its value, the statements before the `return` that gives it. */
            fun ofBody(inliner: Inliner, function: KtDeclarationWithBody): Code {
                val body = function.bodyExpression!!
                if (!function.hasBlockBody()) return Code(inliner, body, body)
                // A contract (`contract { callsInPlace(block) }`) tells the compiler of the call, and is no code of it.
                val statements = (body as KtBlockExpression).statements.filterNot { isContract(inliner.home, it) }
                val last = statements.lastOrNull() as? KtReturnExpression
                return if (last != null) Code(inliner, body, last.returnedExpression, statements.dropLast(1)) else Code(inliner, body, null, statements)
            }
        }
    }

    private const val CANNOT = "Cannot perform refactoring.\n"
}
