@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiFile
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.declarations.utils.hasStableParameterNames
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList
import org.jetbrains.kotlin.fir.expressions.FirWrappedArgumentExpression
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.references.toResolvedFunctionSymbol
import org.jetbrains.kotlin.fir.expressions.FirResolvable
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.declarations.utils.isJava
import org.jetbrains.kotlin.fir.types.constructClassLikeType
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallElement
import org.jetbrains.kotlin.psi.KtContainerNode
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentList
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject
import org.jetbrains.kotlin.psi.psiUtil.getCallNameExpression
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.psi.psiUtil.quoteIfNeeded
import org.jetbrains.kotlin.psi.unpackFunctionLiteral
import org.jetbrains.kotlin.renderer.render
import toolkit.text.SourceText
import toolkit.text.loc

/**
 * The intentions and quick fixes for the caret in Kotlin (IntelliJ's Alt+Enter), each a port of the K2 Kotlin plugin's
 * own (IntelliJ IDEA 2025.3, Apache 2.0): found as its `KotlinApplicableModCommandAction` finds the element it acts on
 * (from the caret's element and the one before it up through their parents, to where the action stops looking), offered
 * where the caret is within the action's ranges of that element and the analysis allows it, and applied as edits.
 */
object KotlinIntentions {
    /** Whether an action fixes an error, fixes what an inspection found, or is an intention. */
    enum class Kind { ERROR_FIX, INSPECTION_FIX, INTENTION }

    /** Text from [start] to just before [end] (of the analysed text) put as [text]. */
    class Edit(val start: Int, val end: Int, val text: String)

    /**
     * An action offered: its [text] in the list, its [family], its [kind]; [change] works out its edits, and where the
     * caret goes after them ([Change.caret], or null for the caret moved with the edits).
     */
    class Action(
        val text: String, val family: SourceText, val kind: Kind, val change: () -> Change, val priority: Priority = Priority.NORMAL,
        /** Where the action asks which of its own to take (`ModCommand.chooseAction`): the list's title and those actions. */
        val choose: Choice? = null,
    )

    /** A list of actions to choose from, under [title], as IntelliJ's `chooseAction` lists them. */
    class Choice(val title: String, val actions: List<Action>)

    /** Where an action stands among its kind's (IntelliJ's `PriorityAction.Priority`). */
    enum class Priority { TOP, HIGH, NORMAL, LOW, BOTTOM }

    class Change(
        val edits: List<Edit>, val caret: Int? = null,
        /** Where the action began, in the analysed text, and where the text it made ends, in the text made: a caret anywhere but at [anchor] goes to [end] (null: the caret moves with the edits). */
        val anchor: Int? = null, val end: Int? = null,
    )

    /** The actions for the caret at [offset] of [resolved]'s file, in the order IntelliJ lists them. */
    fun at(resolved: KotlinAnalysis.Resolved, offset: Int): List<Action> {
        val file = resolved.file
        val out = ArrayList<Action>()
        AddBraces.caret = offset
        AddBracesToAllBranches.caret = offset
        RemoveBraces.caret = offset
        for (intention in INTENTIONS) {
            runCatching { intention.find(resolved, file, offset) }.getOrNull()?.takeIf { it !== NONE }?.let { out += it }
        }
        KotlinVisibility.chooser(resolved, file, offset)?.let { out += it }
        // Fixes first, then intentions; within each, by priority, then by text, as IntelliJ's list sorts them.
        return out.sortedWith(compareBy<Action> { it.kind.ordinal }.thenBy { it.priority.ordinal }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.text })
    }

    /** Applies [change] to [text]: the text it makes. */
    fun apply(text: String, change: Change): String {
        val out = StringBuilder(text)
        for (edit in change.edits.sortedByDescending { it.start }) out.replace(edit.start, edit.end, edit.text)
        return out.toString()
    }

    /**
     * Where [caret] stands after [change], where the action does not put it: moved with the text, as a caret moves when
     * IntelliJ applies the action's changes (before what is put where it stands; inside what changes, where it was, as
     * far as the new text reaches).
     */
    fun caretAfter(text: String, change: Change, caret: Int): Int {
        change.caret?.let { return it }
        if (change.anchor != null && change.end != null) return if (caret == change.anchor) caret else change.end
        var at = caret
        for (edit in change.edits.sortedByDescending { it.start }) {
            // Only what differs moves the caret: the edit less what it keeps at its ends.
            val old = text.substring(edit.start, edit.end)
            var prefix = 0
            while (prefix < old.length && prefix < edit.text.length && old[prefix] == edit.text[prefix]) prefix++
            var suffix = 0
            while (suffix < old.length - prefix && suffix < edit.text.length - prefix && old[old.length - 1 - suffix] == edit.text[edit.text.length - 1 - suffix]) suffix++
            val start = edit.start + prefix
            val end = edit.end - suffix
            val inserted = edit.text.length - prefix - suffix
            at = when {
                at <= start -> at
                at >= end -> at + inserted - (end - start)
                else -> minOf(at, start + inserted)
            }
        }
        return at
    }

    /** One action of IntelliJ's, on elements of [type]. */
    internal abstract class Intention<E : PsiElement>(private val type: Class<E>) {
        abstract val family: SourceText
        open val kind: Kind = Kind.INTENTION

        /** Where the search up from the caret stops (`stopSearchAt`): a block, unless the action says otherwise. */
        open fun stopAt(element: PsiElement): Boolean = element is KtBlockExpression

        /** The ranges of [element] (relative to its start, both ends in) the caret must be in; null for all of it. */
        open fun ranges(element: E): List<IntRange>? = null

        /** Whether [element] can take the action, by its text alone (`isApplicableByPsi`). */
        abstract fun byPsi(element: E): Boolean

        /** The action for [element], as the analysis allows it; null where it does not. */
        abstract fun offer(analysis: Analysis, element: E): Action?

        /** `PsiBasedModCommandAction.getElement`: from the caret's element and the one before it, up. */
        fun find(resolved: KotlinAnalysis.Resolved, file: PsiFile, offset: Int): Action? {
            val analysis = Analysis(resolved, offset)
            fun satisfied(element: PsiElement): Action? {
                if (!type.isInstance(element)) return null
                val e = type.cast(element)
                if (!byPsi(e)) return null
                val relative = offset - element.textRange.startOffset
                val ranges = ranges(e) ?: listOf(0..element.textLength)
                if (ranges.none { relative in it }) return null
                // The sentinel that stops the search stays itself, so the list leaves it out.
                return offer(analysis, e)?.let { action ->
                    if (action === NONE) action else Action(action.text, action.family, action.kind, { closingBraces(file, action.change()) }, action.priority, action.choose)
                }
            }
            var right = file.findElementAt(offset)
            var left = if (offset > 0) file.findElementAt(offset - 1) else right
            if (left == null && right == null) return null
            if (left == null) left = right
            if (right == null) right = left
            val common = PsiTreeUtil.findCommonParent(left, right)
            if (left !== right) {
                var r = right
                while (r != null && r !== common) {
                    satisfied(r)?.let { return it }
                    r = r.parent
                }
            }
            var l = left
            while (l != null && l !== common) {
                satisfied(l)?.let { return it }
                l = l.parent
            }
            var c = common
            while (c != null) {
                satisfied(c)?.let { return it }
                if (stopAt(c) || c is PsiFile) return null
                c = c.parent
            }
            return null
        }

        fun action(text: String, priority: Priority = Priority.NORMAL, change: () -> Change) = Action(text, family, kind, change, priority)
    }

    /** What the analysis says of calls, for the actions. */
    internal class Analysis(val resolved: KotlinAnalysis.Resolved, val caret: Int = -1) {
        /** An expression's type; parentheses', what is in them (the compiler keeps none for them); a block's, its last statement's (`Unit` where it has none). */
        fun typeOf(e: org.jetbrains.kotlin.psi.KtExpression): org.jetbrains.kotlin.fir.types.ConeKotlinType? =
            resolved.expressionTypes[e] ?: (e as? org.jetbrains.kotlin.psi.KtParenthesizedExpression)?.expression?.let(::typeOf) ?: (e as? KtBlockExpression)?.let { block ->
                block.statements.lastOrNull()?.let(::typeOf) ?: org.jetbrains.kotlin.name.StandardClassIds.Unit.constructClassLikeType(emptyArray(), false)
            }

        /**
         * `isUsedAsExpression` (the Analysis API's, `KaFirExpressionInformationProvider`): whether [e]'s value is used,
         * by the context it stands in, up the tree; where unsure, used.
         */
        fun isUsed(e: PsiElement): Boolean = when (e) {
            is org.jetbrains.kotlin.psi.KtFunctionLiteral, is org.jetbrains.kotlin.psi.KtNamedFunction -> parentUses(e.parent, e)
            is org.jetbrains.kotlin.psi.KtDeclaration -> false
            is org.jetbrains.kotlin.psi.KtThrowExpression, is org.jetbrains.kotlin.psi.KtReturnExpression, is org.jetbrains.kotlin.psi.KtBreakExpression,
            is org.jetbrains.kotlin.psi.KtContinueExpression, is org.jetbrains.kotlin.psi.KtLoopExpression,
            is org.jetbrains.kotlin.psi.KtConstructorDelegationReferenceExpression, is org.jetbrains.kotlin.psi.KtEnumEntrySuperclassReferenceExpression,
            is org.jetbrains.kotlin.psi.KtConstructorCalleeExpression, is org.jetbrains.kotlin.psi.KtLabelReferenceExpression,
            is org.jetbrains.kotlin.psi.KtOperationReferenceExpression -> false
            else -> parentUses(e.parent, e)
        }

        /** `doesParentUseChild`: whether [parent] uses [child]'s value. */
        private fun parentUses(parent: PsiElement, child: PsiElement): Boolean = when (parent) {
            is KtValueArgument -> parent.getArgumentExpression() == child
            is org.jetbrains.kotlin.psi.KtValueArgumentName -> false
            is org.jetbrains.kotlin.psi.KtDelegatedSuperTypeEntry -> parent.delegateExpression == child
            is KtContainerNode -> parentUses(parent.parent, child)
            is org.jetbrains.kotlin.psi.KtWhenEntry -> (parent.expression == child && isUsed(parent.parent)) || child in parent.conditions
            is org.jetbrains.kotlin.psi.KtWhenCondition -> parentUses(parent.parent, parent)
            is org.jetbrains.kotlin.psi.KtUserType, is org.jetbrains.kotlin.psi.KtFile, is org.jetbrains.kotlin.psi.KtScript,
            is org.jetbrains.kotlin.psi.KtClassBody, is org.jetbrains.kotlin.psi.KtPackageDirective, is org.jetbrains.kotlin.psi.KtImportDirective -> false
            is org.jetbrains.kotlin.psi.KtStringTemplateEntry -> parent.expression == child
            is org.jetbrains.kotlin.psi.KtCatchClause -> parentUses(parent.parent, parent)
            is org.jetbrains.kotlin.psi.KtFinallySection -> false
            is org.jetbrains.kotlin.psi.KtPropertyDelegate -> parent.expression == child
            is org.jetbrains.kotlin.psi.KtWhenEntryGuard -> parent.getExpression() == child
            !is org.jetbrains.kotlin.psi.KtExpression -> true
            is org.jetbrains.kotlin.psi.KtEnumEntry, is org.jetbrains.kotlin.psi.KtTypeParameter, is KtLambdaExpression,
            is org.jetbrains.kotlin.psi.KtScriptInitializer -> false
            is KtBlockExpression -> parent.statements.lastOrNull() == child && isUsed(parent)
            is org.jetbrains.kotlin.psi.KtDestructuringDeclaration -> parent.initializer == child
            is org.jetbrains.kotlin.psi.KtBackingField -> parent.initializer == child
            is org.jetbrains.kotlin.psi.KtPropertyAccessor -> parent.bodyExpression == child && (parent.isSetter || parent.isGetter && child !is KtBlockExpression)
            is org.jetbrains.kotlin.psi.KtFunctionLiteral -> parent.bodyBlockExpression == child && declaredType(parent)?.isUnitType() != true
            is org.jetbrains.kotlin.psi.KtNamedFunction -> when {
                parent.bodyBlockExpression == child -> false
                declaredType(parent)?.isUnitType() != true -> true
                parent.bodyExpression == child -> typeOf(child as org.jetbrains.kotlin.psi.KtExpression)?.isUnitType() == true
                else -> false
            }
            is org.jetbrains.kotlin.psi.KtParameter -> parent.defaultValue == child
            is org.jetbrains.kotlin.psi.KtVariableDeclaration -> parent.initializer == child
            is org.jetbrains.kotlin.psi.KtBinaryExpression -> parent.left == child || parent.right == child
            is org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS -> parent.left == child
            is org.jetbrains.kotlin.psi.KtIsExpression -> parent.leftHandSide == child
            is org.jetbrains.kotlin.psi.KtUnaryExpression -> parent.baseExpression == child
            is org.jetbrains.kotlin.psi.KtQualifiedExpression -> parent.receiverExpression == child || (parent.selectorExpression == child && isUsed(parent))
            is org.jetbrains.kotlin.psi.KtArrayAccessExpression -> child in parent.indexExpressions || parent.arrayExpression == child
            // A call uses its callee where that is no name, or names a variable (`f()` of `val f = { }`).
            is org.jetbrains.kotlin.psi.KtCallExpression -> parent.calleeExpression == child &&
                (child !is org.jetbrains.kotlin.psi.KtReferenceExpression || resolved.references[child] is org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol<*>)
            is org.jetbrains.kotlin.psi.KtCollectionLiteralExpression -> child in parent.getInnerExpressions()
            is org.jetbrains.kotlin.psi.KtAnnotatedExpression -> parent.baseExpression == child && isUsed(parent)
            // The left of `::` is used unless it names a class.
            is org.jetbrains.kotlin.psi.KtDoubleColonExpression -> parent.lhs == child && doubleColonUses(child)
            is org.jetbrains.kotlin.psi.KtParenthesizedExpression -> parentUses(parent.parent, parent)
            is org.jetbrains.kotlin.psi.KtWhenExpression -> parent.subjectExpression == child && parent.entries.firstOrNull()?.isElse == false
            is org.jetbrains.kotlin.psi.KtThrowExpression -> parent.thrownExpression == child
            is org.jetbrains.kotlin.psi.KtTryExpression -> (parent.tryBlock == child || child in parent.catchClauses) && isUsed(parent)
            is org.jetbrains.kotlin.psi.KtIfExpression -> parent.condition == child || ((parent.then == child || parent.`else` == child) && isUsed(parent))
            is org.jetbrains.kotlin.psi.KtForExpression -> parent.loopRange == child
            is org.jetbrains.kotlin.psi.KtWhileExpressionBase -> parent.condition == child
            is org.jetbrains.kotlin.psi.KtReturnExpression -> parent.returnedExpression == child
            is org.jetbrains.kotlin.psi.KtLabeledExpression -> parent.baseExpression == child && isUsed(parent)
            else -> false
        }

        private fun doubleColonUses(lhs: PsiElement): Boolean {
            var inner: PsiElement? = lhs
            while (true) inner = when (inner) {
                is org.jetbrains.kotlin.psi.KtParenthesizedExpression -> inner.expression
                is org.jetbrains.kotlin.psi.KtLabeledExpression -> inner.baseExpression
                is org.jetbrains.kotlin.psi.KtAnnotatedExpression -> inner.baseExpression
                else -> break
            }
            val name = when (inner) {
                is org.jetbrains.kotlin.psi.KtReferenceExpression -> inner
                is org.jetbrains.kotlin.psi.KtDotQualifiedExpression -> inner.selectorExpression as? org.jetbrains.kotlin.psi.KtReferenceExpression ?: return true
                else -> return true
            }
            val symbol = resolved.references[name] ?: return false
            return symbol !is org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol<*>
        }

        /** The function [call] calls. */
        fun function(call: KtCallElement): FirFunctionSymbol<*>? {
            val fir = resolved.argumentCalls[call] ?: return null
            val reference = (fir as? FirResolvable)?.calleeReference as? FirResolvedNamedReference
            return reference?.resolvedSymbol as? FirFunctionSymbol<*>
        }

        /**
         * The name of the parameter [argument] of [call] goes to: its own, or, a JDK method's compiled without it, its
         * source's ([KotlinAnalysis.Resolved.parameterNames]); null where neither is had.
         */
        fun parameterName(call: KtCallElement, argument: KtValueArgument): String? {
            val parameter = parameters(call)?.get(argument) ?: return null
            val function = function(call) ?: return null
            val index = function.fir.valueParameters.indexOf(parameter).takeIf { it >= 0 } ?: return null
            return resolved.parameterNames(function)?.getOrNull(index)
        }

        /** Which parameter each argument of [call] goes to, by the argument. */
        fun parameters(call: KtCallElement): Map<KtValueArgument, FirValueParameter>? {
            val fir = resolved.argumentCalls[call] ?: return null
            val mapping = (fir.argumentList as? FirResolvedArgumentList)?.mapping ?: return null
            val out = LinkedHashMap<KtValueArgument, FirValueParameter>()
            for ((expression, parameter) in mapping) {
                val psi = (expression.source as? KtPsiSourceElement)?.psi ?: (expression.unwrapArgument().source as? KtPsiSourceElement)?.psi ?: continue
                val argument = psi as? KtValueArgument ?: psi.getParentOfType<KtValueArgument>(false) ?: continue
                if (argument.parent?.parent === call || argument is KtLambdaArgument && argument.parent === call) out.putIfAbsent(argument, parameter)
            }
            return out
        }
    }

    // AddNameToArgumentIntention, AddNamesToCallArgumentsIntention, RemoveSingleArgumentNameIntention,
    // RemoveAllArgumentNamesIntention, with NamedArgumentUtils and RemoveArgumentNamesUtils.

    /** `NamedArgumentUtils.getStableNameFor`: the name [argument] may be given, where its function's names are stable. */
    internal fun Analysis.stableNameFor(argument: KtValueArgument): String? {
        val call = argument.getParentOfType<KtCallElement>(true) ?: return null
        val function = function(call) ?: return null
        if (!function.fir.hasStableParameterNames) return null
        return nameForNameable(call, argument, function)
    }

    private fun Analysis.nameForNameable(call: KtCallElement, argument: KtValueArgument, function: FirFunctionSymbol<*>): String? {
        val mapping = parameters(call) ?: return null
        val parameter = mapping[argument]
        if (parameter == null) {
            // An argument not mapped: the first parameter no argument maps to.
            val mapped = mapping.values.toSet()
            return function.fir.valueParameters.firstOrNull { it !in mapped }?.name?.takeIf { !it.isSpecial }?.asString()
        }
        if (parameter.isVararg) {
            // A single element may not be given to a vararg by name, unless spread.
            if (!argument.isSpread) return null
            if (mapping.values.count { it == parameter } != 1) return null
        }
        return parameter.name.takeIf { !it.isSpecial }?.asString()
    }

    /** `NamedArgumentUtils.addArgumentName`: [argument] as `name = value`, a `/* name = */` comment before it dropped. */
    internal fun namedArgument(argument: KtValueArgument, name: String): List<Edit> {
        val expression = argument.getArgumentExpression() ?: return emptyList()
        val edits = ArrayList<Edit>()
        var previous = argument.prevSibling
        while (previous is PsiWhiteSpace) previous = previous.prevSibling
        if (previous is PsiComment && Regex("""/\*\s*$name\s*=\s*\*/""").matches(previous.text)) {
            // The comment goes with the white space after it, as the PSI loses it.
            edits += Edit(previous.textRange.startOffset, argument.textRange.startOffset, "")
        }
        val spread = if (argument.isSpread) "*" else ""
        edits += Edit(argument.textRange.startOffset, argument.textRange.endOffset, "$name = $spread${expression.text}")
        return edits
    }

    internal object AddNameToArgument : Intention<KtValueArgument>(KtValueArgument::class.java) {
        override val family: SourceText = "Add name to the argument"

        override fun stopAt(element: PsiElement) = element is KtValueArgumentList || element is KtContainerNode || super.stopAt(element)

        override fun ranges(element: KtValueArgument): List<IntRange> {
            if (element.getArgumentExpression() == null) return emptyList()
            val length = element.textLength
            return if (element.getArgumentExpression() is KtLambdaExpression) listOf(0..0, length..length) else listOf(0..length)
        }

        // Kotlin 2's mixed named arguments in their own position allow any argument a name.
        override fun byPsi(element: KtValueArgument) = !element.isNamed() && element !is KtLambdaArgument && element.parent is KtValueArgumentList

        override fun offer(analysis: Analysis, element: KtValueArgument): Action? {
            val name = analysis.stableNameFor(element) ?: return null
            return action("Add '{name} =' to argument".loc("name" to name), Priority.LOW) { Change(namedArgument(element, name)) }
        }
    }

    internal object AddNamesToCallArguments : Intention<KtCallElement>(KtCallElement::class.java) {
        override val family: SourceText = "Add names to call arguments"

        override fun ranges(element: KtCallElement): List<IntRange> {
            val callee = element.calleeExpression ?: return emptyList()
            val start = callee.textRange.startOffset - element.textRange.startOffset
            val calleeEnd = callee.textRange.endOffset - element.textRange.startOffset
            val arguments = element.valueArguments
            if (arguments.size < 2) return listOf(start..calleeEnd)
            val first = arguments.firstOrNull() as? KtValueArgument ?: return emptyList()
            return listOf(start..first.textRange.endOffset - element.textRange.startOffset)
        }

        override fun byPsi(element: KtCallElement) = element.valueArgumentList?.arguments?.any { !it.isNamed() } == true

        override fun offer(analysis: Analysis, element: KtCallElement): Action? {
            val function = analysis.function(element) ?: return null
            if (!function.fir.hasStableParameterNames) return null
            val arguments = element.valueArgumentList?.arguments ?: return null
            val names = arguments.associateWith { analysis.nameForNameable(element, it, function) ?: return null }
            return action(family.loc) { Change(names.filterKeys { !it.isNamed() }.flatMap { (argument, name) -> namedArgument(argument, name) }) }
        }
    }

    internal object AddNamesToFollowingArguments : Intention<KtValueArgument>(KtValueArgument::class.java) {
        override val family: SourceText = "Add names to this argument and all following arguments"

        override fun ranges(element: KtValueArgument): List<IntRange> = AddNameToArgument.ranges(element)

        override fun byPsi(element: KtValueArgument): Boolean {
            if (element.isNamed() || element is KtLambdaArgument) return false
            val list = element.parent as? KtValueArgumentList ?: return false
            // The first is AddNamesToCallArguments', the last unnamed AddNameToArgument's.
            if (list.arguments.firstOrNull() === element) return false
            return list.arguments.lastOrNull { !it.isNamed() } !== element
        }

        override fun offer(analysis: Analysis, element: KtValueArgument): Action? {
            val call = element.parent?.parent as? KtCallElement ?: return null
            val function = analysis.function(call) ?: return null
            if (!function.fir.hasStableParameterNames) return null
            val arguments = call.valueArgumentList?.arguments ?: return null
            val names = arguments.dropWhile { it !== element }.associateWith { analysis.nameForNameable(call, it, function) ?: return null }
            return action(family.loc, Priority.LOW) { Change(names.filterKeys { !it.isNamed() }.flatMap { (argument, name) -> namedArgument(argument, name) }) }
        }
    }

    /** AddLabeledReturnInLambdaIntention: `return@label` before a lambda's last statement, where its value is the lambda's. */
    internal object AddLabeledReturn : Intention<KtBlockExpression>(KtBlockExpression::class.java) {
        override val family: SourceText = "Add labeled return to the last expression in a lambda"

        override fun ranges(element: KtBlockExpression): List<IntRange> {
            val last = element.statements.lastOrNull() ?: return emptyList()
            val start = last.textRange.startOffset - element.textRange.startOffset
            return listOf(start..start + last.textLength)
        }

        override fun byPsi(element: KtBlockExpression) = PsiTreeUtil.getParentOfType(element, KtLambdaExpression::class.java, false) != null

        override fun offer(analysis: Analysis, element: KtBlockExpression): Action? {
            val last = element.statements.lastOrNull()?.takeIf { it !is org.jetbrains.kotlin.psi.KtReturnExpression } ?: return null
            if (!analysis.isUsed(last)) return null
            // Found, but with no label to name it has no presentation.
            val label = labelOf(element)?.takeIf { it != "suspend" }?.quoteIfNeeded() ?: return NONE
            return action("Add 'return@{label}'".loc("label" to label), Priority.LOW) {
                Change(listOf(Edit(last.textRange.startOffset, last.textRange.startOffset, "return@$label ")))
            }
        }

        /** `getParentLambdaLabelName`: the lambda's own label, else the name of the call it is an argument of. */
        private fun labelOf(block: KtBlockExpression): String? {
            val lambda = PsiTreeUtil.getParentOfType(block, KtLambdaExpression::class.java, true) ?: return null
            val call = PsiTreeUtil.getParentOfType(lambda, org.jetbrains.kotlin.psi.KtCallExpression::class.java, true) ?: return null
            val argument = call.valueArguments.firstOrNull { it.getArgumentExpression()?.unpackFunctionLiteral(false) === lambda } ?: return null
            return (argument.getArgumentExpression() as? org.jetbrains.kotlin.psi.KtLabeledExpression)?.getLabelName()
                ?: call.getCallNameExpression()?.text
        }
    }

    /** SwapBinaryExpressionIntention: the operands either side of the operator swapped, the comparison turned round. */
    internal object FlipBinaryExpression : Intention<org.jetbrains.kotlin.psi.KtBinaryExpression>(org.jetbrains.kotlin.psi.KtBinaryExpression::class.java) {
        override val family: SourceText = "Flip binary expression"

        override fun ranges(element: org.jetbrains.kotlin.psi.KtBinaryExpression): List<IntRange> {
            val operation = element.operationReference.textRange
            val start = element.textRange.startOffset
            return listOf(operation.startOffset - start..operation.endOffset - start)
        }

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtBinaryExpression) = true

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtBinaryExpression): Action? {
            val left = subject(element, element.left) { it.right } ?: return null
            val right = subject(element, element.right) { it.left } ?: return null
            val token = element.operationToken
            val operator = element.operationReference.text
            if (token !in SUPPORTED_OPERATIONS && !(token == org.jetbrains.kotlin.lexer.KtTokens.IDENTIFIER && operator in SUPPORTED_OPERATION_NAMES)) return null
            return action("Flip '{operator}'".loc("operator" to operator), Priority.LOW) {
                val converted = when (operator) {
                    ">" -> "<"
                    "<" -> ">"
                    "<=" -> ">="
                    ">=" -> "<="
                    else -> operator
                }
                // The subjects swapped, then the whole written again as `left op right` (createExpressionByPattern).
                val text = element.containingFile.text
                fun swapped(part: org.jetbrains.kotlin.psi.KtExpression): String {
                    val r = part.textRange
                    val out = StringBuilder()
                    var at = r.startOffset
                    for ((from, put) in listOf(left to right, right to left).filter { (e, _) -> r.contains(e.textRange) }.sortedBy { it.first.textRange.startOffset }) {
                        // In parentheses where its new place needs them, as `replace` puts them.
                        val parent = from.parent
                        val parens = (parent is org.jetbrains.kotlin.psi.KtExpression || parent is KtValueArgument) &&
                            org.jetbrains.kotlin.psi.KtPsiUtil.areParenthesesNecessary(put, from, parent as KtElement)
                        out.append(text, at, from.textRange.startOffset).append(if (parens) "(${put.text})" else put.text)
                        at = from.textRange.endOffset
                    }
                    return out.append(text, at, r.endOffset).toString()
                }
                val newLeft = swapped(element.left!!)
                // The caret at the operator, where it stood.
                Change(listOf(Edit(element.textRange.startOffset, element.textRange.endOffset, newLeft + " " + converted + " " + swapped(element.right!!))), element.textRange.startOffset + newLeft.length + 1)
            }
        }

        /** `firstDescendantOfTighterPrecedence`: down [next] of operations as loose as [element]'s to one that binds tighter. */
        private fun subject(element: org.jetbrains.kotlin.psi.KtBinaryExpression, expression: org.jetbrains.kotlin.psi.KtExpression?, next: (org.jetbrains.kotlin.psi.KtBinaryExpression) -> org.jetbrains.kotlin.psi.KtExpression?): org.jetbrains.kotlin.psi.KtExpression? {
            var e = expression
            val precedence = precedence(element)
            while (e is org.jetbrains.kotlin.psi.KtBinaryExpression && precedence(e) >= precedence) e = next(e)
            return e
        }

        /** `PsiPrecedences.getPrecedence`: lower binds tighter. */
        private fun precedence(expression: org.jetbrains.kotlin.psi.KtExpression): Int = when (expression) {
            is org.jetbrains.kotlin.psi.KtAnnotatedExpression, is org.jetbrains.kotlin.psi.KtLabeledExpression, is org.jetbrains.kotlin.psi.KtPostfixExpression -> 0
            is org.jetbrains.kotlin.psi.KtPrefixExpression -> 1
            is org.jetbrains.kotlin.psi.KtOperationExpression ->
                org.jetbrains.kotlin.lang.BinaryOperationPrecedence.TOKEN_TO_BINARY_PRECEDENCE_MAP[expression.operationReference.getReferencedNameElementType()]?.ordinal ?: 14
            else -> -1
        }

        private val SUPPORTED_OPERATIONS = setOf(
            KtTokens.PLUS, KtTokens.MUL, KtTokens.OROR, KtTokens.ANDAND, KtTokens.EQEQ, KtTokens.EXCLEQ, KtTokens.EQEQEQ,
            KtTokens.EXCLEQEQEQ, KtTokens.GT, KtTokens.LT, KtTokens.GTEQ, KtTokens.LTEQ,
        )

        private val SUPPORTED_OPERATION_NAMES = SUPPORTED_OPERATIONS.mapNotNull { org.jetbrains.kotlin.types.expressions.OperatorConventions.BINARY_OPERATION_NAMES[it]?.asString() }.toSet() +
            setOf("xor", "or", "and", "equals")
    }

    /**
     * `ConvertBinaryExpressionWithDemorgansLawIntention`: a chain of `&&` or `||`, whole, as the other with each operand
     * negated and the whole negated: `!(!a || !b)`; where the chain is itself negated, `!(a && b)`, the negation goes into
     * it: `!a || !b`.
     */
    internal object DeMorgansLaw : Intention<org.jetbrains.kotlin.psi.KtBinaryExpression>(org.jetbrains.kotlin.psi.KtBinaryExpression::class.java) {
        override val family: SourceText = "DeMorgan Law"

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtBinaryExpression) = element.operationToken == KtTokens.ANDAND || element.operationToken == KtTokens.OROR

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtBinaryExpression): Action? {
            val token = element.operationToken
            val from = element.operationReference.text
            val to = if (token == KtTokens.ANDAND) "||" else "&&"
            return action("Replace '{from}' with '{to}'".loc("from" to from, "to" to to)) {
                // The whole chain of this operator, as far up as it goes.
                var chain = element
                while (true) {
                    val up = chain.parent as? org.jetbrains.kotlin.psi.KtBinaryExpression ?: break
                    if (up.operationToken != token) break
                    chain = up
                }
                val operands = ArrayList<org.jetbrains.kotlin.psi.KtExpression>()
                fun split(e: org.jetbrains.kotlin.psi.KtExpression?) {
                    if (e is org.jetbrains.kotlin.psi.KtBinaryExpression && e.operationToken == token) {
                        split(e.left)
                        split(e.right)
                    } else if (e != null) operands += e
                }
                split(chain)
                val joined = operands.joinToString(" $to ") { negated(it) }
                // Inside `!( … )`, the negation goes in; elsewhere the whole is negated.
                val parens = chain.parent as? org.jetbrains.kotlin.psi.KtParenthesizedExpression
                val negation = parens?.parent as? org.jetbrains.kotlin.psi.KtPrefixExpression
                if (parens != null && parens.expression === chain && negation != null && negation.operationToken == KtTokens.EXCL) {
                    Change(listOf(Edit(negation.textRange.startOffset, negation.textRange.endOffset, joined)))
                } else {
                    Change(listOf(Edit(chain.textRange.startOffset, chain.textRange.endOffset, "!($joined)")))
                }
            }
        }

        /** [e] negated as written: its opposite comparison, its negation taken off, or `!` put before it. */
        private fun negated(e: org.jetbrains.kotlin.psi.KtExpression): String {
            if (e is org.jetbrains.kotlin.psi.KtPrefixExpression && e.operationToken == KtTokens.EXCL) {
                e.baseExpression?.let { return it.text }
            }
            if (e is org.jetbrains.kotlin.psi.KtBinaryExpression) {
                val opposite = when (e.operationToken) {
                    KtTokens.EQEQ -> "!="
                    KtTokens.EXCLEQ -> "=="
                    KtTokens.EQEQEQ -> "!=="
                    KtTokens.EXCLEQEQEQ -> "==="
                    KtTokens.GT -> "<="
                    KtTokens.LT -> ">="
                    KtTokens.GTEQ -> "<"
                    KtTokens.LTEQ -> ">"
                    KtTokens.IN_KEYWORD -> "!in"
                    KtTokens.NOT_IN -> "in"
                    else -> null
                }
                if (opposite != null && e.left != null && e.right != null) {
                    val text = e.containingFile.text
                    return text.substring(e.left!!.textRange.startOffset, e.operationReference.textRange.startOffset) + opposite +
                        text.substring(e.operationReference.textRange.endOffset, e.right!!.textRange.endOffset)
                }
            }
            if (e is org.jetbrains.kotlin.psi.KtIsExpression) {
                val text = e.containingFile.text
                val operation = e.operationReference.textRange
                return text.substring(e.textRange.startOffset, operation.startOffset) + (if (e.isNegated) "is" else "!is") + text.substring(operation.endOffset, e.textRange.endOffset)
            }
            val simple = e is org.jetbrains.kotlin.psi.KtNameReferenceExpression || e is org.jetbrains.kotlin.psi.KtParenthesizedExpression ||
                e is org.jetbrains.kotlin.psi.KtCallExpression || e is org.jetbrains.kotlin.psi.KtDotQualifiedExpression ||
                e is org.jetbrains.kotlin.psi.KtConstantExpression || e is org.jetbrains.kotlin.psi.KtPostfixExpression
            return if (e is org.jetbrains.kotlin.psi.KtParenthesizedExpression || simple && e !is org.jetbrains.kotlin.psi.KtParenthesizedExpression) "!${e.text}" else "!(${e.text})"
        }
    }

    /**
     * `ConvertToStringTemplateIntention`: a concatenation `"a" + x + "b"` as the template `"a${x}b"`: literals' text kept
     * as written, a plain name as `$name` (`${name}` where an identifier character follows), anything else in `${ }`.
     */
    internal object ConcatenationToTemplate : Intention<org.jetbrains.kotlin.psi.KtBinaryExpression>(org.jetbrains.kotlin.psi.KtBinaryExpression::class.java) {
        override val family: SourceText = "Convert concatenation to template"

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtBinaryExpression) = element.operationToken == KtTokens.PLUS

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtBinaryExpression): Action? {
            val whole = topmost(element)
            if (!isString(analysis, whole)) return null
            return action("Convert concatenation to template".loc) {
                Change(listOf(Edit(whole.textRange.startOffset, whole.textRange.endOffset, template(whole))))
            }
        }

        /** The concatenation [element] is a part of, as far up as `+` goes. */
        private fun topmost(element: org.jetbrains.kotlin.psi.KtBinaryExpression): org.jetbrains.kotlin.psi.KtBinaryExpression {
            var top = element
            while (true) {
                val up = top.parent as? org.jetbrains.kotlin.psi.KtBinaryExpression ?: return top
                if (up.operationToken != KtTokens.PLUS) return top
                top = up
            }
        }

        fun isString(analysis: Analysis, e: org.jetbrains.kotlin.psi.KtBinaryExpression): Boolean {
            val type = analysis.typeOf(e) as? org.jetbrains.kotlin.fir.types.ConeClassLikeType
            return type?.lookupTag?.classId == org.jetbrains.kotlin.name.StandardClassIds.String
        }

        /** The operands of the chain, left to right: the left spine of `+`. */
        private fun operands(e: org.jetbrains.kotlin.psi.KtExpression, out: MutableList<org.jetbrains.kotlin.psi.KtExpression>) {
            if (e is org.jetbrains.kotlin.psi.KtBinaryExpression && e.operationToken == KtTokens.PLUS) {
                e.left?.let { operands(it, out) }
                e.right?.let { out += it }
            } else out += e
        }

        /**
         * What the inspection flags (`ConvertToStringTemplateIntention.shouldSuggestToConvert`): a concatenation with a
         * string literal and a plain name or two, no `${ }` in what it makes, and on one line.
         */
        fun worthSuggesting(whole: org.jetbrains.kotlin.psi.KtBinaryExpression): Boolean {
            val parts = ArrayList<org.jetbrains.kotlin.psi.KtExpression>()
            operands(whole, parts)
            val made = template(whole)
            if (whole.text.contains('\n') || made.contains("\${")) return false
            val literals = parts.count { org.jetbrains.kotlin.psi.KtPsiUtil.safeDeparenthesize(it) is org.jetbrains.kotlin.psi.KtStringTemplateExpression }
            val names = parts.count { org.jetbrains.kotlin.psi.KtPsiUtil.safeDeparenthesize(it) is org.jetbrains.kotlin.psi.KtNameReferenceExpression }
            return literals >= 1 && names >= 1
        }

        fun template(whole: org.jetbrains.kotlin.psi.KtBinaryExpression): String {
            val parts = ArrayList<org.jetbrains.kotlin.psi.KtExpression>()
            operands(whole, parts)
            val out = StringBuilder("\"")
            for ((i, part) in parts.withIndex()) {
                val inner = org.jetbrains.kotlin.psi.KtPsiUtil.safeDeparenthesize(part)
                val next = parts.getOrNull(i + 1)?.let { org.jetbrains.kotlin.psi.KtPsiUtil.safeDeparenthesize(it) }
                when {
                    inner is org.jetbrains.kotlin.psi.KtStringTemplateExpression && !inner.text.startsWith("\"\"\"") -> out.append(inner.text.substring(1, inner.text.length - 1))
                    inner is org.jetbrains.kotlin.psi.KtConstantExpression && inner.node.elementType == org.jetbrains.kotlin.KtNodeTypes.CHARACTER_CONSTANT ->
                        out.append(characterText(inner.text))
                    inner is org.jetbrains.kotlin.psi.KtConstantExpression -> out.append(inner.text)
                    inner is org.jetbrains.kotlin.psi.KtNameReferenceExpression && !inner.text.startsWith("`") && !continuesIdentifier(next) -> out.append('$').append(inner.text)
                    else -> out.append("\${").append(inner.text).append('}')
                }
            }
            return out.append('"').toString()
        }

        /** Whether what follows a name in the template begins with an identifier character, which would run into it. */
        private fun continuesIdentifier(next: org.jetbrains.kotlin.psi.KtExpression?): Boolean {
            val first = when (next) {
                null -> return false
                is org.jetbrains.kotlin.psi.KtStringTemplateExpression -> next.text.removePrefix("\"").firstOrNull()
                is org.jetbrains.kotlin.psi.KtConstantExpression -> next.text.firstOrNull()
                else -> return false
            }
            return first != null && (first.isLetterOrDigit() || first == '_')
        }

        /** A character literal's text as it reads inside a string: the quotes off, a `"` or `$` escaped. */
        private fun characterText(literal: String): String {
            val body = literal.substring(1, literal.length - 1)
            return when (body) {
                "\"" -> "\\\""
                "$" -> "\\$"
                "\\'" -> "'"
                else -> body
            }
        }
    }

    /**
     * `ConvertToConcatenatedStringIntention`: a template `"a${x}b"` as the concatenation `"a" + x + "b"`: its literal
     * text kept together as written, a plain or braced expression as itself, in parentheses where `+` would read it
     * differently. A template that opens with a value that is no string gets `"" + ` before it, so the sum is a string.
     * Raw strings are left as they are.
     */
    internal object TemplateToConcatenation : Intention<org.jetbrains.kotlin.psi.KtStringTemplateExpression>(org.jetbrains.kotlin.psi.KtStringTemplateExpression::class.java) {
        override val family: SourceText = "Convert template to concatenated string"

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtStringTemplateExpression) =
            !element.text.startsWith("\"\"\"") && element.entries.any { it is org.jetbrains.kotlin.psi.KtStringTemplateEntryWithExpression }

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtStringTemplateExpression): Action? = action("Convert template to concatenated string".loc) {
            val parts = ArrayList<String>()
            var literal = StringBuilder()
            fun flush() {
                if (literal.isNotEmpty()) parts += "\"$literal\""
                literal = StringBuilder()
            }
            for (entry in element.entries) {
                if (entry is org.jetbrains.kotlin.psi.KtStringTemplateEntryWithExpression) {
                    flush()
                    val expression = entry.expression ?: continue
                    parts += if (needsParentheses(expression)) "(${expression.text})" else expression.text
                } else literal.append(entry.text)
            }
            flush()
            val first = element.entries.firstOrNull()
            val opensWithValue = first is org.jetbrains.kotlin.psi.KtStringTemplateEntryWithExpression
            val string = first?.let { (it as? org.jetbrains.kotlin.psi.KtStringTemplateEntryWithExpression)?.expression }?.let { e ->
                (analysis.typeOf(e) as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId == org.jetbrains.kotlin.name.StandardClassIds.String
            } == true
            if (opensWithValue && !string || parts.size == 1 && opensWithValue) parts.add(0, "\"\"")
            Change(listOf(Edit(element.textRange.startOffset, element.textRange.endOffset, parts.joinToString(" + "))))
        }

        /** Whether [e] must stand in parentheses as an operand of `+`: what binds looser than it does. */
        private fun needsParentheses(e: org.jetbrains.kotlin.psi.KtExpression): Boolean = when (e) {
            is org.jetbrains.kotlin.psi.KtBinaryExpression -> e.operationToken != KtTokens.PLUS && e.operationToken != KtTokens.MINUS &&
                e.operationToken != KtTokens.MUL && e.operationToken != KtTokens.DIV && e.operationToken != KtTokens.PERC
            is org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS, is org.jetbrains.kotlin.psi.KtIsExpression, is org.jetbrains.kotlin.psi.KtIfExpression,
            is org.jetbrains.kotlin.psi.KtWhenExpression, is org.jetbrains.kotlin.psi.KtTryExpression, is org.jetbrains.kotlin.psi.KtLambdaExpression,
            is org.jetbrains.kotlin.psi.KtThrowExpression, is org.jetbrains.kotlin.psi.KtReturnExpression -> true
            else -> false
        }
    }

    /**
     * `WhenToIfIntention`: a `when` as the chain of `if` it says, each entry's conditions made comparisons with its
     * subject (`x == 1`, `x is T`, `x in range`, several joined by `||`), the entries after the first on a line of their
     * own under `else`. Not offered for a `when` whose subject is a declaration, or one that is used as a value and has no
     * `else`.
     */
    internal object WhenToIf : Intention<org.jetbrains.kotlin.psi.KtWhenExpression>(org.jetbrains.kotlin.psi.KtWhenExpression::class.java) {
        override val family: SourceText = "Replace 'when' with 'if'"

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtWhenExpression) =
            element.subjectVariable == null && element.entries.isNotEmpty() &&
                element.entries.withIndex().all { (i, entry) -> if (entry.isElse) i == element.entries.lastIndex else entry.conditions.isNotEmpty() && entry.expression != null } &&
                element.entries.last().expression != null

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtWhenExpression): Action? {
            if (element.elseExpression == null && analysis.isUsed(element)) return null
            return action("Replace 'when' with 'if'".loc) {
                val placed = Placed(element)
                val indent = placed.indent
                val subject = element.subjectExpression
                val entries = element.entries
                val text = StringBuilder()
                for ((i, entry) in entries.withIndex()) {
                    val last = i == entries.lastIndex
                    var body = shifted(entry.expression!!, indent.length - indentOf(entry).length)
                    // An `if` as a body would take the `else` after it as its own: it goes in braces.
                    if (!last && entry.expression is org.jetbrains.kotlin.psi.KtIfExpression) body = "{ $body }"
                    val head = if (entry.isElse) "" else "if (" + entry.conditions.joinToString(" || ") { condition(subject, it) } + ") "
                    if (i > 0) text.append(if (text.endsWith("}")) " else " else "\n$indent" + "else ")
                    text.append(head).append(body)
                }
                // The caret moves with the text, where it was.
                Change(placed.change(text.toString()).edits)
            }
        }

        /** One condition of an entry: [subject] compared as it says, or, with none, the expression itself. */
        private fun condition(subject: org.jetbrains.kotlin.psi.KtExpression?, c: org.jetbrains.kotlin.psi.KtWhenCondition): String {
            val named = subject?.let { if (looser(it)) "(${it.text})" else it.text }
            return when (c) {
                is org.jetbrains.kotlin.psi.KtWhenConditionWithExpression -> {
                    val e = c.expression!!
                    if (named == null) e.text else "$named == ${if (looser(e)) "(${e.text})" else e.text}"
                }
                is org.jetbrains.kotlin.psi.KtWhenConditionIsPattern -> "$named ${if (c.isNegated) "!is" else "is"} ${c.typeReference?.text}"
                is org.jetbrains.kotlin.psi.KtWhenConditionInRange -> "$named ${if (c.isNegated) "!in" else "in"} ${c.rangeExpression?.text}"
                else -> c.text
            }
        }

        /** Whether [e] binds looser than `==`, so needs parentheses beside it. */
        private fun looser(e: org.jetbrains.kotlin.psi.KtExpression): Boolean = when (e) {
            is org.jetbrains.kotlin.psi.KtBinaryExpression -> e.operationToken !in setOf(KtTokens.PLUS, KtTokens.MINUS, KtTokens.MUL, KtTokens.DIV, KtTokens.PERC)
            is org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS, is org.jetbrains.kotlin.psi.KtIsExpression, is org.jetbrains.kotlin.psi.KtIfExpression,
            is org.jetbrains.kotlin.psi.KtWhenExpression, is org.jetbrains.kotlin.psi.KtTryExpression, is org.jetbrains.kotlin.psi.KtLambdaExpression -> true
            else -> false
        }
    }

    /**
     * `IfToWhenIntention`: an `if` (the whole chain of `else if`, from its first) as the `when` without a subject that
     * says the same, one entry for each branch, the `else` last.
     */
    internal object IfToWhen : Intention<org.jetbrains.kotlin.psi.KtIfExpression>(org.jetbrains.kotlin.psi.KtIfExpression::class.java) {
        override val family: SourceText = "Replace 'if' with 'when'"

        override fun ranges(element: org.jetbrains.kotlin.psi.KtIfExpression): List<IntRange> {
            val keyword = element.ifKeyword.textRange
            val start = element.textRange.startOffset
            return listOf(keyword.startOffset - start..keyword.endOffset - start)
        }

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtIfExpression) = element.then != null && element.condition != null

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtIfExpression): Action? = action("Replace 'if' with 'when'".loc) {
            // From the first `if` of the chain this one is an `else` of.
            var top = element
            while (true) {
                val outer = top.parent?.parent as? org.jetbrains.kotlin.psi.KtIfExpression ?: break
                if (outer.`else` !== top) break
                top = outer
            }
            val placed = Placed(top)
            val indent = placed.indent
            val entries = ArrayList<String>()
            var current: org.jetbrains.kotlin.psi.KtIfExpression? = top
            var rest: org.jetbrains.kotlin.psi.KtExpression? = null
            while (current != null) {
                val then = current.then ?: break
                entries += "${current.condition!!.text} -> ${shifted(then, 4)}"
                val next = current.`else`
                if (next is org.jetbrains.kotlin.psi.KtIfExpression && next.then != null && next.condition != null) current = next
                else {
                    rest = next
                    current = null
                }
            }
            rest?.let { entries += "else -> ${shifted(it, 4)}" }
            val text = "when {\n" + entries.joinToString("") { "$indent    $it\n" } + "$indent}"
            Change(placed.change(text).edits)
        }
    }

    /**
     * `ConvertToScopeIntention` for `with` and `run`: a call chain on a name (its last call with no lambda), as a statement of a block or an argument,
     * as the same calls inside the scope of that name: `names.firstOrNull()` as `with(names) { firstOrNull() }` or
     * `names.run { firstOrNull() }`. The statement of a block whose receiver is a local declared earlier in it is laid
     * out over lines, as IntelliJ's conformance results show it.
     */
    internal class ConvertToReceiverScope(private val function: String) : Intention<org.jetbrains.kotlin.psi.KtDotQualifiedExpression>(org.jetbrains.kotlin.psi.KtDotQualifiedExpression::class.java) {
        override val family = "Convert to $function"

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtDotQualifiedExpression) =
            (element.parent is KtBlockExpression || element.parent is KtValueArgument) && root(element) != null &&
                (element.selectorExpression as? org.jetbrains.kotlin.psi.KtCallExpression)?.lambdaArguments?.isEmpty() == true

        /** The name the chain starts at. */
        private fun root(element: org.jetbrains.kotlin.psi.KtDotQualifiedExpression): org.jetbrains.kotlin.psi.KtNameReferenceExpression? {
            var receiver: org.jetbrains.kotlin.psi.KtExpression = element
            while (receiver is org.jetbrains.kotlin.psi.KtDotQualifiedExpression) receiver = receiver.receiverExpression
            return receiver as? org.jetbrains.kotlin.psi.KtNameReferenceExpression
        }

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtDotQualifiedExpression): Action? {
            val root = root(element) ?: return null
            return action("Convert to {function}".loc("function" to function)) {
                // `it`, the lambda's own parameter, stays named in what is inside.
                val rest = if (root.text == "it") element.text else element.text.substring(root.textLength + 1)
                val block = element.parent as? KtBlockExpression
                val local = block != null && block.statements.any { it is org.jetbrains.kotlin.psi.KtProperty && it.name == root.text && it.textOffset < element.textOffset }
                val head = if (function == "with") "with(${root.text})" else "${root.text}.run"
                val indent = indentOf(element)
                val text = if (local) "$head {\n$indent    $rest\n$indent}" else "$head { $rest }"
                // The caret stays where the action began, or goes to the end of what it makes.
                Change(listOf(Edit(element.textRange.startOffset, element.textRange.endOffset, text)), anchor = element.textRange.startOffset, end = element.textRange.startOffset + text.length)
            }
        }
    }

    /**
     * `ConvertToScopeIntention` for `also` and `apply`: a local declared with a value and then used by the statements
     * that follow it, as the value's own `.also { }` or `.apply { }` holding them (`it.` before each in `also`, nothing
     * before each in `apply`). Offered from the declaration and from those statements.
     */
    internal class ConvertToValueScope(private val function: String, private val onDeclaration: Boolean) :
        Intention<org.jetbrains.kotlin.psi.KtExpression>(org.jetbrains.kotlin.psi.KtExpression::class.java) {
        override val family = "Convert to $function"

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtExpression): Boolean =
            if (onDeclaration) element is org.jetbrains.kotlin.psi.KtProperty && element.isLocal && element.initializer != null && element.parent is KtBlockExpression && uses(element).isNotEmpty()
            else element.parent is KtBlockExpression && usedBy(element) != null

        /** The statements right after [declaration] that begin with its name, as far as they go. */
        private fun uses(declaration: org.jetbrains.kotlin.psi.KtProperty): List<org.jetbrains.kotlin.psi.KtExpression> {
            val name = declaration.name ?: return emptyList()
            val out = ArrayList<org.jetbrains.kotlin.psi.KtExpression>()
            var next = declaration.nextSibling
            while (next != null) {
                if (trivia(next)) {
                    next = next.nextSibling
                    continue
                }
                val statement = next as? org.jetbrains.kotlin.psi.KtExpression ?: break
                if (!starts(statement, name)) break
                out += statement
                next = statement.nextSibling
            }
            return out
        }

        private fun trivia(e: PsiElement) = e is PsiWhiteSpace || e is PsiComment

        /** Whether [statement] is a call chain on [name] (an assignment to its property is left out, as IntelliJ leaves it). */
        private fun starts(statement: org.jetbrains.kotlin.psi.KtExpression, name: String): Boolean {
            if (statement !is org.jetbrains.kotlin.psi.KtDotQualifiedExpression || statement.selectorExpression !is org.jetbrains.kotlin.psi.KtCallExpression) return false
            var receiver: org.jetbrains.kotlin.psi.KtExpression = statement
            while (receiver is org.jetbrains.kotlin.psi.KtDotQualifiedExpression) receiver = receiver.receiverExpression
            return receiver is org.jetbrains.kotlin.psi.KtNameReferenceExpression && receiver.text == name
        }

        /** The nearest declaration before [statement] in its block, where [statement] is one of the statements [uses] finds after it. */
        private fun usedBy(statement: org.jetbrains.kotlin.psi.KtExpression): org.jetbrains.kotlin.psi.KtProperty? {
            var previous = statement.prevSibling
            while (previous != null) {
                if (previous is org.jetbrains.kotlin.psi.KtProperty) return previous.takeIf { it.isLocal && it.initializer != null && statement in uses(it) }
                previous = previous.prevSibling
            }
            return null
        }

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtExpression): Action? {
            val declaration = (if (onDeclaration) element as org.jetbrains.kotlin.psi.KtProperty else usedBy(element)) ?: return null
            val statements = uses(declaration)
            if (statements.isEmpty()) return null
            val name = declaration.name!!
            return action("Convert to {function}".loc("function" to function)) {
                val initializer = declaration.initializer!!
                val indent = indentOf(declaration)
                val lines = statements.joinToString("\n") { statement ->
                    val text = statement.text
                    val rest = if (function == "also") "it.${text.substring(name.length + 1)}" else text.substring(name.length + 1)
                    "$indent    $rest"
                }
                val end = statements.last().textRange.endOffset
                val safe = initializer is org.jetbrains.kotlin.psi.KtCallExpression || initializer is org.jetbrains.kotlin.psi.KtNameReferenceExpression ||
                    initializer is org.jetbrains.kotlin.psi.KtQualifiedExpression || initializer is org.jetbrains.kotlin.psi.KtParenthesizedExpression ||
                    initializer is org.jetbrains.kotlin.psi.KtConstantExpression || initializer is org.jetbrains.kotlin.psi.KtStringTemplateExpression
                val edits = ArrayList<Edit>()
                val scope = (if (safe) "" else ")") + ".$function {\n$lines\n$indent}"
                if (!safe) edits += Edit(initializer.textRange.startOffset, initializer.textRange.startOffset, "(")
                edits += Edit(initializer.textRange.endOffset, end, scope)
                // Where the declaration began; the end of what the initializer is made.
                Change(edits, anchor = declaration.textRange.startOffset, end = initializer.textRange.endOffset + (if (safe) 0 else 1) + scope.length)
            }
        }
    }

    /** The inspection that flags a concatenation worth a template, and offers the same conversion as its fix. */
    internal object ConcatenationToTemplateFix : Intention<org.jetbrains.kotlin.psi.KtBinaryExpression>(org.jetbrains.kotlin.psi.KtBinaryExpression::class.java) {
        override val family: SourceText = "Convert concatenation to template"
        override val kind = Kind.INSPECTION_FIX

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtBinaryExpression) =
            element.operationToken == KtTokens.PLUS && (element.parent as? org.jetbrains.kotlin.psi.KtBinaryExpression)?.operationToken != KtTokens.PLUS

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtBinaryExpression): Action? {
            if (!ConcatenationToTemplate.isString(analysis, element) || !ConcatenationToTemplate.worthSuggesting(element)) return null
            return action("Convert concatenation to template".loc) {
                Change(listOf(Edit(element.textRange.startOffset, element.textRange.endOffset, ConcatenationToTemplate.template(element))))
            }
        }
    }

    /**
     * `RemoveArgumentNamesUtils.collectSortedArgumentsThatCanBeUnnamed`: the arguments that stand where their parameter
     * does, sorted by it, as far as a vararg among them allows; and that vararg.
     */
    private fun Analysis.unnameable(call: KtCallElement): Pair<List<KtValueArgument>, KtValueArgument?>? {
        val function = function(call) ?: return null
        val arguments = call.valueArgumentList?.arguments ?: return null
        val mapping = parameters(call) ?: return null
        val index = arguments.associateWith { argument -> mapping[argument]?.let { function.fir.valueParameters.indexOf(it) } }
        val sorted = arguments.sortedBy { index[it] ?: Int.MAX_VALUE }
        val onPlace = sorted.withIndex().filter { (i, argument) -> index[argument] == i }.map { it.value }
        val vararg = onPlace.firstOrNull { mapping[it]?.isVararg == true }
        if (vararg == null) return onPlace to null
        val varargIndex = arguments.indexOf(vararg)
        val allAfterNamed = arguments.drop(varargIndex + 1).all { it.isNamed() }
        return (if (allAfterNamed) onPlace.takeWhile { it !== vararg } + vararg else onPlace.takeWhile { it !== vararg }) to vararg
    }

    /** `createArgumentWithoutName`, for an argument that is not a vararg's: its value alone. */
    private fun unnamed(argument: KtValueArgument): String? {
        val expression = argument.getArgumentExpression() ?: return null
        return (if (argument.isSpread) "*" else "") + expression.text
    }

    internal object RemoveArgumentName : Intention<KtValueArgument>(KtValueArgument::class.java) {
        override val family: SourceText = "Remove argument name"

        override fun ranges(element: KtValueArgument): List<IntRange> {
            val expression = element.getArgumentExpression() ?: return emptyList()
            return listOf(0..expression.textRange.startOffset - element.textRange.startOffset)
        }

        override fun byPsi(element: KtValueArgument) = element.isNamed() && element.getArgumentExpression() != null && element.parent?.parent is KtCallElement

        override fun offer(analysis: Analysis, element: KtValueArgument): Action? {
            val call = element.getParentOfType<KtCallElement>(true) ?: return null
            val (sorted, vararg) = analysis.unnameable(call) ?: return null
            if (element !in sorted) return null
            val arguments = call.valueArgumentList?.arguments ?: return null
            val before = sorted.takeWhile { it !== element }
            // Each argument sorted before it must stand at its parameter's place.
            if (before.withIndex().any { (i, argument) -> i != arguments.indexOf(argument) }) return null
            if (element === vararg) return null
            val text = unnamed(element) ?: return null
            return action(family.loc) { Change(listOf(Edit(element.textRange.startOffset, element.textRange.endOffset, text))) }
        }
    }

    internal object RemoveAllArgumentNames : Intention<KtCallElement>(KtCallElement::class.java) {
        override val family: SourceText = "Remove all argument names"

        override fun byPsi(element: KtCallElement) = (element.valueArgumentList?.arguments?.count { it.isNamed() } ?: 0) > 1

        override fun offer(analysis: Analysis, element: KtCallElement): Action? {
            val (sorted, vararg) = analysis.unnameable(element) ?: return null
            if (sorted.isEmpty() || vararg != null) return null
            val list = element.valueArgumentList ?: return null
            val rest = list.arguments.filter { it !in sorted }
            val texts = sorted.map { unnamed(it) ?: return null } + rest.map { it.text }
            val open = list.leftParenthesis ?: return null
            val close = list.rightParenthesis ?: return null
            return action(family.loc) { Change(listOf(Edit(open.textRange.endOffset, close.textRange.startOffset, texts.joinToString(", ")))) }
        }
    }

    // AddBracesIntention, AddBracesToAllBranchesIntention, RemoveBracesIntention, with AddBracesUtils.

    /** The indentation of the line [element] starts on. */
    /** Whether [element]'s text breaks lines outside the lambdas, object literals and anonymous functions in it (`excludeLambdasAndObjects`). */
    private fun breaksOutsideLambdas(element: PsiElement): Boolean {
        fun breaks(e: PsiElement): Boolean = when {
            e is KtLambdaExpression || e is org.jetbrains.kotlin.psi.KtObjectLiteralExpression || (e is org.jetbrains.kotlin.psi.KtNamedFunction && e.name == null) -> false
            e.firstChild == null -> '\n' in e.text
            else -> generateSequence(e.firstChild) { it.nextSibling }.any(::breaks)
        }
        return breaks(element)
    }

    /**
     * [change] with the line break Kotlin's formatter puts before a lambda's or a `when`'s `}` that an edit over several
     * lines leaves on its last line (`lineBreakIfLineBreakInParent`): the formatter takes in the space after what changed.
     */
    private fun closingBraces(file: PsiFile, change: Change): Change {
        val text = file.text
        val extra = ArrayList<Edit>()
        for (edit in change.edits) {
            val lastLine = edit.text.substringAfterLast('\n', "")
            if ('\n' !in edit.text || lastLine.isBlank()) continue
            var i = edit.end
            while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
            if (i >= text.length || text[i] != '}' || change.edits.any { it !== edit && it.start < i + 1 && it.end > edit.end }) continue
            val owner = when (val parent = file.findElementAt(i)?.parent) {
                is org.jetbrains.kotlin.psi.KtFunctionLiteral -> parent.parent
                is org.jetbrains.kotlin.psi.KtWhenExpression -> parent
                else -> null
            } ?: continue
            extra += Edit(edit.end, i, "\n" + indentOf(owner))
        }
        return if (extra.isEmpty()) change else Change(change.edits + extra, change.caret)
    }

    /** [element]'s text with its further lines [by] columns further in (or out), as the formatter moves them; a string's lines stay. */
    internal fun shifted(element: PsiElement, by: Int, inserts: Map<Int, String> = emptyMap()): String {
        val text = element.text
        val start = element.textRange.startOffset
        val out = StringBuilder()
        var line = 0
        // [inserts]: text put at offsets of the file, inside the element.
        fun copy(from: Int, to: Int) {
            var at = from
            for (o in inserts.keys.filter { it - start in from until to }.sorted()) {
                out.append(text, at, o - start).append(inserts.getValue(o))
                at = o - start
            }
            out.append(text, at, to)
        }
        for (i in text.indices) {
            if (text[i] != '\n') continue
            copy(line, i + 1)
            line = i + 1
            if (element.containingFile.findElementAt(start + i)?.parent is org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry) continue
            if (by > 0) out.append(" ".repeat(by))
            else { var cut = 0; while (cut < -by && line + cut < text.length && text[line + cut] == ' ') cut++; line += cut }
        }
        copy(line, text.length)
        return out.toString()
    }

    internal fun indentOf(element: PsiElement): String {
        val text = element.containingFile.text
        val start = text.lastIndexOf('\n', element.textRange.startOffset - 1) + 1
        var end = start
        while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
        return text.substring(start, end)
    }

    /** `KotlinPsiUtils.getControlFlowElementDescription`: what a branch's container is called in the action's text. */
    private fun describe(container: KtContainerNode): String? = when (container.node.elementType) {
        org.jetbrains.kotlin.KtNodeTypes.THEN -> "if"
        org.jetbrains.kotlin.KtNodeTypes.ELSE -> "else"
        org.jetbrains.kotlin.KtNodeTypes.BODY -> when (container.parent) {
            is org.jetbrains.kotlin.psi.KtWhileExpression -> "while"
            is org.jetbrains.kotlin.psi.KtDoWhileExpression -> "do...while"
            is org.jetbrains.kotlin.psi.KtForExpression -> "for"
            else -> null
        }
        else -> null
    }

    /**
     * `AddBracesUtils.addBraces`: [expression], the branch of [element], put in braces on lines of its own, the
     * statement one indent in from the line the construct starts on (as IntelliJ's formatter puts it), each further
     * line of it moved in as far.
     */
    private fun braced(element: PsiElement, expression: org.jetbrains.kotlin.psi.KtExpression): Edit {
        val indent = indentOf(element)
        val inner = expression.text.replace("\n", "\n    ")
        // White space round the branch becomes the single space before the brace (and after it, before `else`).
        var from = expression.textRange.startOffset
        var to = expression.textRange.endOffset
        val container = expression.parent
        val ifElse = element is org.jetbrains.kotlin.psi.KtIfExpression && container is KtContainerNode
        var before = ""
        var after = ""
        if (ifElse || element is org.jetbrains.kotlin.psi.KtWhenEntry) {
            val outer = if (ifElse) container else expression
            outer.prevSibling.takeIf { it is PsiWhiteSpace }?.let { from = it.textRange.startOffset; before = " " }
            if (ifElse && element is org.jetbrains.kotlin.psi.KtIfExpression && element.`else` != null && expression === element.then) {
                outer.nextSibling.takeIf { it is PsiWhiteSpace }?.let { to = it.textRange.endOffset; after = " " }
            }
        }
        return Edit(from, to, "$before{\n$indent    $inner\n$indent}$after")
    }

    internal object AddBraces : Intention<KtElement>(KtElement::class.java) {
        override val family: SourceText = "Add braces"

        override fun stopAt(element: PsiElement) = false

        /** `getTargetExpression`: the branch the caret is in, or after `else` the else branch. */
        fun target(element: KtElement, caret: Int): org.jetbrains.kotlin.psi.KtExpression? = when (element) {
            is org.jetbrains.kotlin.psi.KtIfExpression -> {
                val then = element.then
                val otherwise = element.`else`
                if (then == null) null
                else if (otherwise != null && caret >= (element.elseKeyword?.textRange?.startOffset ?: return null)) otherwise
                else then
            }
            is org.jetbrains.kotlin.psi.KtLoopExpression -> element.body
            is org.jetbrains.kotlin.psi.KtWhenEntry -> element.expression
            else -> null
        }

        var caret = 0

        override fun byPsi(element: KtElement): Boolean {
            val expression = target(element, caret) ?: return false
            if (expression is KtBlockExpression) return true
            val parent = expression.parent
            return if (parent is KtContainerNode) describe(parent) != null else parent is org.jetbrains.kotlin.psi.KtWhenEntry
        }

        override fun offer(analysis: Analysis, element: KtElement): Action? {
            val expression = target(element, caret) ?: return null
            if (expression is KtBlockExpression) return NONE
            val parent = expression.parent
            val text = if (parent is KtContainerNode) "Add braces to '${describe(parent) ?: return NONE}' statement" else if (parent is org.jetbrains.kotlin.psi.KtWhenEntry) "Add braces to 'when' entry" else return NONE
            return action(text) { Change(listOf(braced(element, expression))) }
        }
    }

    /** `AddBracesToAllBranchesIntention.Util.targetIfOrWhenExpression`: the outermost `if` of an else-if chain, or the `when`. */
    private fun targetIfOrWhen(element: PsiElement): org.jetbrains.kotlin.psi.KtExpression? = when (element) {
        is org.jetbrains.kotlin.psi.KtIfExpression -> generateSequence(element) { target ->
            val container = target.parent as? org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody
            val outer = container?.parent as? org.jetbrains.kotlin.psi.KtIfExpression
            outer?.takeIf { it.`else` === target }
        }.last()
        is org.jetbrains.kotlin.psi.KtWhenExpression -> element
        is KtBlockExpression -> (element.parent as? org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody ?: element.parent as? org.jetbrains.kotlin.psi.KtWhenEntry)
            ?.parent?.let { it as? org.jetbrains.kotlin.psi.KtExpression }?.let(::targetIfOrWhen)
        else -> null
    }

    private fun branches(expression: org.jetbrains.kotlin.psi.KtExpression): List<org.jetbrains.kotlin.psi.KtExpression> = when (expression) {
        is org.jetbrains.kotlin.psi.KtIfExpression -> {
            val out = ArrayList<org.jetbrains.kotlin.psi.KtExpression>()
            var current: org.jetbrains.kotlin.psi.KtIfExpression? = expression
            while (current != null) {
                current.then?.let { out += it }
                val otherwise = current.`else`
                current = if (otherwise is org.jetbrains.kotlin.psi.KtIfExpression) otherwise else {
                    otherwise?.let { out += it }
                    null
                }
            }
            out
        }
        is org.jetbrains.kotlin.psi.KtWhenExpression -> expression.entries.mapNotNull { it.expression }
        else -> emptyList()
    }

    internal object AddBracesToAllBranches : Intention<org.jetbrains.kotlin.psi.KtExpression>(org.jetbrains.kotlin.psi.KtExpression::class.java) {
        override val family: SourceText = "Add braces to all branches"

        override fun stopAt(element: PsiElement) = false

        var caret = 0

        private fun targets(target: org.jetbrains.kotlin.psi.KtExpression): List<org.jetbrains.kotlin.psi.KtExpression> {
            val all = branches(target)
            return if (all.size <= 1) emptyList() else all.filter { it !is KtBlockExpression }
        }

        /** Whether the caret is on the only branch that lacks braces (`caretIsOnSingleTargetBranch`). */
        private fun onSingle(target: org.jetbrains.kotlin.psi.KtExpression, branches: List<org.jetbrains.kotlin.psi.KtExpression>): Boolean {
            val single = branches.singleOrNull() ?: return false
            val start = when (target) {
                is org.jetbrains.kotlin.psi.KtIfExpression -> {
                    val container = single.getParentOfType<org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody>(true)
                    generateSequence(container?.prevSibling) { it.prevSibling }.firstOrNull { it.node.elementType == org.jetbrains.kotlin.lexer.KtTokens.IF_KEYWORD || it.node.elementType == org.jetbrains.kotlin.lexer.KtTokens.ELSE_KEYWORD }
                }
                else -> single.getParentOfType<org.jetbrains.kotlin.psi.KtWhenEntry>(true)
            } ?: return false
            return caret >= start.textRange.startOffset && caret <= single.textRange.endOffset
        }

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtExpression): Boolean {
            val target = targetIfOrWhen(element) ?: return false
            val branches = targets(target)
            return branches.isNotEmpty() && !onSingle(target, branches)
        }

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtExpression): Action? {
            val target = targetIfOrWhen(element) ?: return null
            val branches = targets(target)
            val text = if (target is org.jetbrains.kotlin.psi.KtIfExpression) "Add braces to all 'if' statements" else "Add braces to all 'when' entries"
            return action(text) {
                Change(branches.map { branch -> braced(branch.parent as? org.jetbrains.kotlin.psi.KtWhenEntry ?: target, branch) })
            }
        }
    }

    internal object RemoveBraces : Intention<KtElement>(KtElement::class.java) {
        override val family: SourceText = "Remove braces"

        override fun stopAt(element: PsiElement) = element is KtBlockExpression && element.parent !is org.jetbrains.kotlin.psi.KtWhenEntry

        var caret = 0

        private fun childBlock(element: KtElement): KtBlockExpression? = when (element) {
            is KtBlockExpression -> element
            is org.jetbrains.kotlin.psi.KtLoopExpression -> element.body as? KtBlockExpression
            is org.jetbrains.kotlin.psi.KtWhenEntry -> element.expression as? KtBlockExpression
            else -> null
        }

        /** `RemoveBracesIntention.Holder.isApplicableTo`. */
        private fun removable(block: KtBlockExpression): Boolean {
            val single = block.statements.singleOrNull() ?: return false
            if (single is KtLambdaExpression && single.functionLiteral.arrow == null) return false
            return when (val container = block.parent) {
                is KtContainerNode -> {
                    if (single is org.jetbrains.kotlin.psi.KtProperty || single is org.jetbrains.kotlin.psi.KtClass) return false
                    if (single is org.jetbrains.kotlin.psi.KtIfExpression) {
                        val otherwise = (container.parent as? org.jetbrains.kotlin.psi.KtIfExpression)?.`else`
                        if (otherwise != null && otherwise !== block) return false
                    }
                    true
                }
                is org.jetbrains.kotlin.psi.KtWhenEntry -> single !is KtNamedDeclaration
                else -> false
            }
        }

        override fun byPsi(element: KtElement): Boolean {
            val block = childBlock(element) ?: return false
            return removable(block) && (block.parent is KtContainerNode || block.parent is org.jetbrains.kotlin.psi.KtWhenEntry)
        }

        override fun offer(analysis: Analysis, element: KtElement): Action? {
            val block = childBlock(element) ?: return null
            val container = block.parent
            val text = if (container is KtContainerNode) "Remove braces from '${describe(container) ?: return null}' statement" else "Remove braces from 'when' entry"
            val statement = block.statements.single()
            val after = caret >= statement.textRange.endOffset
            return action(text) {
                // The statement in place of the block; the caret at its end where it stood after it, else at its start.
                val start = block.textRange.startOffset
                Change(listOf(Edit(start, block.textRange.endOffset, statement.text)), if (after) start + statement.textLength else start)
            }
        }
    }

    // SpecifyTypeExplicitlyIntention and ConvertToBlockBodyIntention, with CallableReturnTypeUpdaterUtils and
    // ConvertToBlockBodyUtils.

    /** The type a declaration has (its return type, inferred where it is not written). */
    internal fun Analysis.declaredType(declaration: KtElement): org.jetbrains.kotlin.fir.types.ConeKotlinType? {
        val symbol = resolved.declarations[declaration]?.firstOrNull { it is org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> } as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> ?: return null
        return (symbol.fir.returnTypeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType
    }

    /** Those of [imports] the file has not already: by name, by a whole package imported, or as its own package's. */
    fun wantedImports(file: org.jetbrains.kotlin.psi.KtFile, imports: List<String>): List<org.jetbrains.kotlin.name.FqName> {
        val own = file.packageFqName.asString()
        val have = file.importDirectives.filter { it.aliasName == null }.mapNotNull { directive -> directive.importedFqName?.asString()?.let { it to directive.isAllUnder } }
        return imports.distinct().filter { name ->
            val from = name.substringBeforeLast('.', "")
            from != own && have.none { (imported, all) -> if (all) imported == from else imported == name }
        }.map { org.jetbrains.kotlin.name.FqName(it) }
    }

    /** `import` lines for [imports], each where IntelliJ's import layout puts it among the file's (others, then java, javax, kotlin). */
    fun importEdits(file: org.jetbrains.kotlin.psi.KtFile, imports: Collection<org.jetbrains.kotlin.name.FqName>): List<Edit> =
        importLineEdits(file, imports.map { it.asString() })

    /** [importEdits] for what each import names, a name or one with its alias (`a.B as C`), placed in order by it. */
    internal fun importLineEdits(file: org.jetbrains.kotlin.psi.KtFile, imports: Collection<String>): List<Edit> {
        if (imports.isEmpty()) return emptyList()
        fun group(fq: String) = when {
            fq.startsWith("java.") -> 1
            fq.startsWith("javax.") -> 2
            fq.startsWith("kotlin.") -> 3
            else -> 0
        }
        val order = compareBy<String> { group(it) }.thenBy { it }
        val existing = file.importDirectives.filter { it.aliasName == null && it.importedFqName != null }
        // Imports that go to the same place go there as one edit, in order.
        val placed = LinkedHashMap<org.jetbrains.kotlin.psi.KtImportDirective?, MutableList<String>>()
        for (fq in imports.sortedWith(order)) {
            val after = existing.lastOrNull { order.compare(it.importedFqName!!.asString() + if (it.isAllUnder) ".*" else "", fq) < 0 }
            placed.getOrPut(after) { ArrayList() } += fq
        }
        return placed.map { (after, names) ->
            val lines = names.joinToString("\n") { "import $it" }
            when {
                after != null -> Edit(after.textRange.endOffset, after.textRange.endOffset, "\n$lines")
                existing.isNotEmpty() -> Edit(existing.first().textRange.startOffset, existing.first().textRange.startOffset, "$lines\n")
                else -> {
                    val anchor = file.packageDirective?.takeIf { it.textLength > 0 }
                    if (anchor != null) Edit(anchor.textRange.endOffset, anchor.textRange.endOffset, "\n\n$lines") else Edit(0, 0, "$lines\n\n")
                }
            }
        }.sortedBy { it.start }
    }

    internal object SpecifyType : Intention<org.jetbrains.kotlin.psi.KtCallableDeclaration>(org.jetbrains.kotlin.psi.KtCallableDeclaration::class.java) {
        override val family: SourceText = "Specify type explicitly"

        override fun ranges(element: org.jetbrains.kotlin.psi.KtCallableDeclaration): List<IntRange> {
            val initializer = (element as? org.jetbrains.kotlin.psi.KtDeclarationWithInitializer)?.initializer
            val end = if (initializer != null) initializer.textRange.startOffset - element.textRange.startOffset - 1 else element.textLength
            return listOf(0..end)
        }

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtCallableDeclaration): Boolean {
            if (element is org.jetbrains.kotlin.psi.KtConstructor<*> || element is org.jetbrains.kotlin.psi.KtFunctionLiteral) return false
            if (element is org.jetbrains.kotlin.psi.KtParameter && element.isLoopParameter && element.destructuringDeclaration != null) return false
            return element.typeReference == null && !((element as? org.jetbrains.kotlin.psi.KtNamedFunction)?.hasBlockBody() ?: false)
        }

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtCallableDeclaration): Action? {
            // Not where the compiler cannot type it.
            val range = element.textRange
            if (analysis.resolved.diagnostics.any { d -> d.name in UNTYPEABLE && d.ranges.any { range.contains(it) } }) return null
            val type = analysis.declaredType(element) ?: return null
            if (type is org.jetbrains.kotlin.fir.types.ConeErrorType) return null
            val text = KotlinTypeText(analysis.resolved)
            val written = text.render(text.approximate(type))
            val name = if (element is org.jetbrains.kotlin.psi.KtFunction) "Specify return type explicitly" else "Specify type explicitly"
            val at = (element as? org.jetbrains.kotlin.psi.KtFunction)?.valueParameterList?.textRange?.endOffset ?: element.nameIdentifier?.textRange?.endOffset ?: return null
            return action(name) {
                val inserted = ": $written"
                // A lambda's parameter is typed with short names and no import, as IntelliJ types it.
                val lambda = element is org.jetbrains.kotlin.psi.KtParameter && element.parent?.parent is org.jetbrains.kotlin.psi.KtFunctionLiteral
                val imports = if (lambda) emptyList() else importEdits(element.containingKtFile, text.imports)
                // The caret after the type, in the text as the imports above it move it.
                val shift = imports.filter { it.start <= at }.sumOf { it.text.length - (it.end - it.start) }
                Change(imports + Edit(at, at, inserted), at + inserted.length + shift)
            }
        }

        private val UNTYPEABLE = setOf("AMBIGUOUS_ANONYMOUS_TYPE_INFERRED", "PROPERTY_WITH_NO_TYPE_NO_INITIALIZER", "MUST_BE_INITIALIZED")
    }

    internal object ConvertToBlockBody : Intention<org.jetbrains.kotlin.psi.KtDeclarationWithBody>(org.jetbrains.kotlin.psi.KtDeclarationWithBody::class.java) {
        override val family: SourceText = "Convert to block body"

        override fun stopAt(element: PsiElement) = element is org.jetbrains.kotlin.psi.KtDeclaration || super.stopAt(element)

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtDeclarationWithBody) =
            (element is org.jetbrains.kotlin.psi.KtNamedFunction || element is org.jetbrains.kotlin.psi.KtPropertyAccessor) && !element.hasBlockBody() && element.hasBody()

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtDeclarationWithBody): Action? {
            if (element !is org.jetbrains.kotlin.psi.KtDeclarationWithReturnType) return null
            val body = element.bodyExpression ?: return null
            val text = KotlinTypeText(analysis.resolved)
            val returnType = analysis.returnType(element)?.let(text::approximate) ?: return null
            val function = element as? org.jetbrains.kotlin.psi.KtNamedFunction
            if (returnType is org.jetbrains.kotlin.fir.types.ConeErrorType && function != null && !function.hasDeclaredReturnType()) return null
            val bodyType = analysis.resolved.expressionTypes[body] ?: return null
            val unit = returnType.isUnitType()
            val nothing = returnType.isNothingType() && !returnType.isMarkedNullable
            val bodyUnit = bodyType.isUnitType()
            val bodyNothing = bodyType.isNothingType() && !bodyType.isMarkedNullable
            return action(family.loc) {
                val edits = ArrayList<Edit>()
                // A return type where none is written (not Unit).
                var typeText: String? = null
                if (function != null && !function.hasDeclaredReturnType() && !unit) typeText = text.render(returnType)
                val accessor = element as? org.jetbrains.kotlin.psi.KtPropertyAccessor
                val property = accessor?.parent as? org.jetbrains.kotlin.psi.KtProperty
                if (property != null && property.typeReference == null) {
                    val anchor = property.nameIdentifier!!.textRange.endOffset
                    edits += Edit(anchor, anchor, ": " + text.render(returnType))
                }
                val returns = if (function != null) !unit && !nothing else accessor!!.isGetter
                val indent = indentOf(element)
                val statement = if (bodyUnit && body is org.jetbrains.kotlin.psi.KtNameReferenceExpression) null
                    else if (returns && !bodyUnit && !bodyNothing) "return " + body.text.replace("\n", "\n    ")
                    else body.text.replace("\n", "\n    ")
                val block = if (statement == null) "{\n$indent}" else "{\n$indent    $statement\n$indent}"
                // From the end of what precedes `=` (the parameters, or the type written) to the body's end.
                val equals = element.equalsToken ?: return@action Change(emptyList())
                val start = equals.prevSibling?.let { if (it is PsiWhiteSpace) it.textRange.startOffset else equals.textRange.startOffset } ?: equals.textRange.startOffset
                // The type and the body change apart, as IntelliJ's two changes to the tree do.
                if (typeText != null) edits += Edit(start, start, ": $typeText")
                edits += Edit(equals.textRange.startOffset, body.textRange.endOffset, block)
                Change(importEdits(element.containingKtFile, text.imports) + edits)
            }
        }
    }

    // RemoveExplicitTypeIntention, the UseExpressionBodyInspection's fix, AddOpenModifierIntention,
    // ExpandBooleanExpressionIntention and SplitPropertyDeclarationIntention.

    private fun org.jetbrains.kotlin.fir.types.ConeKotlinType.isSubtypeOf(other: org.jetbrains.kotlin.fir.types.ConeKotlinType, analysis: Analysis) =
        org.jetbrains.kotlin.types.AbstractTypeChecker.isSubtypeOf(analysis.resolved.session.typeContext, this, other)

    private fun org.jetbrains.kotlin.fir.types.ConeKotlinType.sameAs(other: org.jetbrains.kotlin.fir.types.ConeKotlinType, analysis: Analysis) =
        org.jetbrains.kotlin.types.AbstractTypeChecker.equalTypes(analysis.resolved.session.typeContext, this, other)

    /** `getInitializerOrGetterInitializer`. */
    private fun initializerOf(declaration: KtElement): org.jetbrains.kotlin.psi.KtExpression? =
        (declaration as? org.jetbrains.kotlin.psi.KtDeclarationWithInitializer)?.initializer
            ?: (declaration as? org.jetbrains.kotlin.psi.KtProperty)?.getter?.initializer

    private fun typeReferenceOf(declaration: KtElement): org.jetbrains.kotlin.psi.KtTypeReference? = when (declaration) {
        is org.jetbrains.kotlin.psi.KtCallableDeclaration -> declaration.typeReference
        is org.jetbrains.kotlin.psi.KtPropertyAccessor -> declaration.returnTypeReference
        else -> null
    }

    private fun isSetterParameter(parameter: org.jetbrains.kotlin.psi.KtParameter) =
        (parameter.parent?.parent as? org.jetbrains.kotlin.psi.KtPropertyAccessor)?.isSetter == true

    /** `isExplicitTypeReferenceNeededForTypeInferenceByPsi`: a lambda's type that its parameters or result need. */
    private fun neededByPsi(declaration: KtElement, typeReference: org.jetbrains.kotlin.psi.KtTypeReference): Boolean {
        val initializer = initializerOf(declaration) ?: return false
        if (initializer !is KtLambdaExpression && initializer !is org.jetbrains.kotlin.psi.KtNamedFunction) return false
        if (typeReference.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.SUSPEND_KEYWORD)) return true
        val type = typeReference.typeElement as? org.jetbrains.kotlin.psi.KtFunctionType ?: return false
        if (initializer is KtLambdaExpression && type.receiver != null) return true
        if (type.returnTypeReference?.typeElement?.typeArgumentsAsTypes?.isNotEmpty() == true) return true
        if (type.parameters.isEmpty()) return false
        val parameters = if (initializer is KtLambdaExpression) initializer.valueParameters else (initializer as org.jetbrains.kotlin.psi.KtNamedFunction).valueParameters
        return parameters.isEmpty() || parameters.any { it.typeReference == null }
    }

    /** `canExplicitTypeBeRemoved`. */
    private fun removableByPsi(declaration: KtElement): Boolean {
        val typeReference = typeReferenceOf(declaration) ?: return false
        if (typeReference.annotationEntries.isNotEmpty() || PsiTreeUtil.findChildOfType(typeReference, org.jetbrains.kotlin.psi.KtAnnotationEntry::class.java) != null) return false
        if (neededByPsi(declaration, typeReference)) return false
        return when (declaration) {
            is org.jetbrains.kotlin.psi.KtParameter -> declaration.isLoopParameter || isSetterParameter(declaration)
            is org.jetbrains.kotlin.psi.KtNamedFunction -> true
            is org.jetbrains.kotlin.psi.KtProperty, is org.jetbrains.kotlin.psi.KtPropertyAccessor -> initializerOf(declaration) != null
            else -> false
        }
    }

    internal object RemoveExplicitType : Intention<org.jetbrains.kotlin.psi.KtDeclarationWithReturnType>(org.jetbrains.kotlin.psi.KtDeclarationWithReturnType::class.java) {
        override val family: SourceText = "Remove explicit type specification"

        override fun ranges(element: org.jetbrains.kotlin.psi.KtDeclarationWithReturnType): List<IntRange> {
            val typeReference = typeReferenceOf(element) ?: return emptyList()
            val start = element.textRange.startOffset
            return if (element is org.jetbrains.kotlin.psi.KtParameter && isSetterParameter(element)) listOf(typeReference.textRange.startOffset - start..typeReference.textRange.endOffset - start)
            else listOf(0..typeReference.textRange.endOffset - start)
        }

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtDeclarationWithReturnType) = removableByPsi(element)

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtDeclarationWithReturnType): Action? {
            val removable = when {
                element is org.jetbrains.kotlin.psi.KtParameter -> true
                element is org.jetbrains.kotlin.psi.KtNamedFunction && element.hasBlockBody() -> analysis.declaredType(element)?.isUnitType() == true
                element is org.jetbrains.kotlin.psi.KtNamedFunction && recursive(analysis, element) -> false
                else -> !neededByAnalysis(analysis, element)
            }
            if (!removable) return null
            val typeReference = typeReferenceOf(element) ?: return null
            return action(family.loc) {
                // The type and the colon before it, and the white space between them and the name.
                var start = typeReference.textRange.startOffset
                var e: PsiElement? = typeReference.prevSibling
                while (e != null && (e is PsiWhiteSpace || e.node.elementType == org.jetbrains.kotlin.lexer.KtTokens.COLON)) {
                    start = e.textRange.startOffset
                    e = e.prevSibling
                }
                Change(listOf(Edit(start, typeReference.textRange.endOffset, "")))
            }
        }

        /** `ControlFlowUtils.isRecursive`: whether the function calls itself. */
        private fun recursive(analysis: Analysis, function: org.jetbrains.kotlin.psi.KtNamedFunction): Boolean {
            val body = function.bodyExpression ?: return false
            val own = analysis.resolved.declarations[function]?.firstOrNull() ?: return false
            return PsiTreeUtil.findChildrenOfType(body, org.jetbrains.kotlin.psi.KtSimpleNameExpression::class.java).any { name ->
                name !is org.jetbrains.kotlin.psi.KtLabelReferenceExpression && (analysis.resolved.references[name] ?: (name.parent as? org.jetbrains.kotlin.psi.KtCallExpression)?.let { analysis.resolved.calls[it] }) == own
            }
        }

        /** `isExplicitTypeReferenceNeededForTypeInferenceByAnalyze`. */
        private fun neededByAnalysis(analysis: Analysis, element: KtElement): Boolean {
            val typeReference = typeReferenceOf(element) ?: return false
            val initializer = initializerOf(element) ?: return true
            val explicit = analysis.resolved.types[typeReference] ?: analysis.declaredType(element) ?: return true
            if (explicit is org.jetbrains.kotlin.fir.types.ConeErrorType) return false
            if (!independent(analysis, initializer, typeReference)) return true
            val type = analysis.typeOf(initializer) ?: return true
            val property = element as? org.jetbrains.kotlin.psi.KtProperty ?: (element as? org.jetbrains.kotlin.psi.KtPropertyAccessor)?.property
            val isVar = property?.isVar ?: false
            return !(if (isVar) type.sameAs(explicit, analysis) else type.isSubtypeOf(explicit, analysis))
        }

        /** `isInitializerTypeContextIndependent`: whether the initializer has its type whatever is expected of it. */
        private fun independent(analysis: Analysis, initializer: org.jetbrains.kotlin.psi.KtExpression, typeReference: org.jetbrains.kotlin.psi.KtTypeReference): Boolean = when (initializer) {
            is org.jetbrains.kotlin.psi.KtStringTemplateExpression -> true
            is org.jetbrains.kotlin.psi.KtConstantExpression -> {
                val classId = constantClass(initializer)
                val expected = analysis.resolved.types[typeReference]
                classId != null && expected != null && classId.constructClassLikeType(emptyArray(), false).isSubtypeOf(expected, analysis)
            }
            is org.jetbrains.kotlin.psi.KtCallExpression -> initializer.typeArgumentList != null || !returnDependsOnTypeParameters(analysis, initializer)
            is org.jetbrains.kotlin.psi.KtArrayAccessExpression -> !returnDependsOnTypeParameters(analysis, initializer)
            is org.jetbrains.kotlin.psi.KtCallableReferenceExpression -> referenceIndependent(analysis, initializer)
            is org.jetbrains.kotlin.psi.KtQualifiedExpression -> {
                val selector = (initializer as? org.jetbrains.kotlin.psi.KtDotQualifiedExpression)?.selectorExpression ?: initializer.selectorExpression as? org.jetbrains.kotlin.psi.KtCallExpression
                selector != null && independent(analysis, selector, typeReference)
            }
            is KtLambdaExpression -> {
                val last = initializer.bodyExpression?.statements?.lastOrNull()
                val result = (typeReference.typeElement as? org.jetbrains.kotlin.psi.KtFunctionType)?.returnTypeReference
                last != null && result != null && independent(analysis, last, result)
            }
            is org.jetbrains.kotlin.psi.KtNamedFunction -> if (!initializer.hasDeclaredReturnType() && !initializer.hasBlockBody()) {
                val result = (typeReference.typeElement as? org.jetbrains.kotlin.psi.KtFunctionType)?.returnTypeReference
                val body = initializer.initializer
                result != null && body != null && independent(analysis, body, result)
            } else true
            is org.jetbrains.kotlin.psi.KtSimpleNameExpression, is org.jetbrains.kotlin.psi.KtBinaryExpression -> true
            is org.jetbrains.kotlin.psi.KtIfExpression -> {
                val type = analysis.resolved.types[typeReference]
                val then = initializer.then?.let { analysis.typeOf(it) }
                val otherwise = initializer.`else`?.let { analysis.typeOf(it) }
                type != null && then != null && otherwise != null && type.sameAs(then, analysis) && type.sameAs(otherwise, analysis)
            }
            is org.jetbrains.kotlin.psi.KtWhenExpression -> {
                val type = analysis.resolved.types[typeReference]
                type != null && initializer.entries.all { entry -> entry.expression?.let { analysis.typeOf(it) }?.sameAs(type, analysis) == true }
            }
            // The rest only where it is a constant (`-1`, `(2)`), which has its type whatever is expected.
            else -> constant(analysis, initializer)
        }

        /** `isCallableReferenceExpressionTypeContextIndependent`: a Kotlin function's type parameters all in its receiver's type. */
        private fun referenceIndependent(analysis: Analysis, reference: org.jetbrains.kotlin.psi.KtCallableReferenceExpression): Boolean {
            val target = analysis.resolved.references[reference.callableReference] ?: return false
            val function = (KotlinUsages.original(target) as? org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol)?.takeUnless { it.fir.isJava } ?: return true
            val parameters = function.fir.typeParameters.map { it.symbol }
            if (parameters.isEmpty()) return true
            val receiver = (function.fir.receiverParameter?.typeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType ?: return false
            return parameters.all { mentions(receiver, setOf(it)) }
        }

        /** `KaSession.evaluate(...) != null`: whether the expression is a compile-time constant. */
        private fun constant(analysis: Analysis, e: org.jetbrains.kotlin.psi.KtExpression?): Boolean = when (e) {
            is org.jetbrains.kotlin.psi.KtConstantExpression -> true
            is org.jetbrains.kotlin.psi.KtParenthesizedExpression -> constant(analysis, e.expression)
            is org.jetbrains.kotlin.psi.KtPrefixExpression -> e.operationToken in CONSTANT_PREFIXES && constant(analysis, e.baseExpression)
            is org.jetbrains.kotlin.psi.KtBinaryExpression -> e.operationToken !in org.jetbrains.kotlin.lexer.KtTokens.ALL_ASSIGNMENTS && constant(analysis, e.left) && constant(analysis, e.right)
            is org.jetbrains.kotlin.psi.KtStringTemplateExpression -> e.entries.all { it is org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry || it is org.jetbrains.kotlin.psi.KtEscapeStringTemplateEntry || (it is org.jetbrains.kotlin.psi.KtStringTemplateEntryWithExpression && constant(analysis, it.expression)) }
            is org.jetbrains.kotlin.psi.KtSimpleNameExpression -> (analysis.resolved.references[e] as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.isConst == true
            is org.jetbrains.kotlin.psi.KtDotQualifiedExpression -> constant(analysis, e.selectorExpression)
            else -> false
        }

        private val CONSTANT_PREFIXES = setOf(org.jetbrains.kotlin.lexer.KtTokens.MINUS, org.jetbrains.kotlin.lexer.KtTokens.PLUS, org.jetbrains.kotlin.lexer.KtTokens.EXCL)

        /** `KtPsiUtil.inferClassIdByPsi`: a literal's own type. */
        private fun constantClass(constant: org.jetbrains.kotlin.psi.KtConstantExpression): org.jetbrains.kotlin.name.ClassId? {
            val text = constant.text.lowercase()
            return when (constant.node.elementType) {
                org.jetbrains.kotlin.KtNodeTypes.INTEGER_CONSTANT -> when {
                    text.endsWith("ul") -> org.jetbrains.kotlin.name.StandardClassIds.ULong
                    text.endsWith("u") -> org.jetbrains.kotlin.name.StandardClassIds.UInt
                    text.endsWith("l") -> org.jetbrains.kotlin.name.StandardClassIds.Long
                    else -> org.jetbrains.kotlin.name.StandardClassIds.Int
                }
                org.jetbrains.kotlin.KtNodeTypes.FLOAT_CONSTANT -> if (text.endsWith("f")) org.jetbrains.kotlin.name.StandardClassIds.Float else org.jetbrains.kotlin.name.StandardClassIds.Double
                org.jetbrains.kotlin.KtNodeTypes.BOOLEAN_CONSTANT -> org.jetbrains.kotlin.name.StandardClassIds.Boolean
                org.jetbrains.kotlin.KtNodeTypes.CHARACTER_CONSTANT -> org.jetbrains.kotlin.name.StandardClassIds.Char
                else -> null
            }
        }

        /** `TypeParameterUtils.returnTypeOfCallDependsOnTypeParameters`: whether the call's function's own type parameters are in its return type. */
        private fun returnDependsOnTypeParameters(analysis: Analysis, call: KtElement): Boolean {
            val function = (analysis.resolved.calls[call] as? FirFunctionSymbol<*>)?.let { KotlinUsages.original(it) as? FirFunctionSymbol<*> } ?: return false
            val parameters = function.fir.typeParameters.map { it.symbol }.toSet()
            if (parameters.isEmpty()) return false
            val returnType = (function.fir.returnTypeRef as? org.jetbrains.kotlin.fir.types.FirResolvedTypeRef)?.coneType ?: return false
            return mentions(returnType, parameters)
        }

        /** `TypeParameterUtils.typeReferencesTypeParameter`: a type parameter, or one in a class type's arguments; nothing else. */
        private fun mentions(type: org.jetbrains.kotlin.fir.types.ConeKotlinType, parameters: Set<org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol>): Boolean = when (type) {
            is org.jetbrains.kotlin.fir.types.ConeTypeParameterType -> type.lookupTag.typeParameterSymbol in parameters
            is org.jetbrains.kotlin.fir.types.ConeClassLikeType -> type.typeArguments.any { argument ->
                ((argument as? org.jetbrains.kotlin.fir.types.ConeKotlinType) ?: (argument as? org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection)?.type)?.let { mentions(it, parameters) } == true
            }
            else -> false
        }
    }

    internal object ConvertToExpressionBody : Intention<org.jetbrains.kotlin.psi.KtDeclarationWithBody>(org.jetbrains.kotlin.psi.KtDeclarationWithBody::class.java) {
        override val family: SourceText = "Convert to expression body"

        // An inspection's fix: the declaration offers it wherever its ranges are, from inside its body too.
        override fun stopAt(element: PsiElement) = false

        /** `isConvertableToExpressionBody`. */
        override fun byPsi(element: org.jetbrains.kotlin.psi.KtDeclarationWithBody): Boolean {
            if (element !is org.jetbrains.kotlin.psi.KtNamedFunction && element !is org.jetbrains.kotlin.psi.KtPropertyAccessor) return false
            val statements = element.bodyBlockExpression?.statements ?: return false
            if (statements.isEmpty()) return true
            val single = statements.singleOrNull() ?: return false
            val expression = (single as? org.jetbrains.kotlin.psi.KtReturnExpression)?.returnedExpression ?: single
            return !returns(expression)
        }

        /** Whether [e] is or holds a `return`, outside the lambdas, functions and accessors in it. */
        private fun returns(e: PsiElement): Boolean = e is org.jetbrains.kotlin.psi.KtReturnExpression ||
            (e !is org.jetbrains.kotlin.psi.KtFunctionLiteral && e !is org.jetbrains.kotlin.psi.KtNamedFunction && e !is org.jetbrains.kotlin.psi.KtPropertyAccessor &&
                generateSequence(e.firstChild) { it.nextSibling }.any(::returns))

        /** The inspection's ranges: what its highlight marks (a return's keyword, a call's callee) and the opening brace; or the whole empty body. */
        override fun ranges(element: org.jetbrains.kotlin.psi.KtDeclarationWithBody): List<IntRange> {
            val block = element.bodyBlockExpression ?: return emptyList()
            val start = element.textRange.startOffset
            fun relative(e: PsiElement) = e.textRange.startOffset - start..e.textRange.endOffset - start
            fun highlighted(e: org.jetbrains.kotlin.psi.KtExpression): PsiElement? = when (e) {
                is org.jetbrains.kotlin.psi.KtReturnExpression -> e.returnKeyword
                is org.jetbrains.kotlin.psi.KtCallExpression -> e.calleeExpression
                is org.jetbrains.kotlin.psi.KtQualifiedExpression -> e.selectorExpression?.let(::highlighted)
                is org.jetbrains.kotlin.psi.KtObjectLiteralExpression -> e.objectDeclaration.getObjectKeyword()
                else -> e
            }
            val toHighlight = block.statements.singleOrNull()?.let(::highlighted) ?: return listOf(relative(block))
            return listOfNotNull(toHighlight, block.lBrace).map(::relative)
        }

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtDeclarationWithBody): Action? {
            val block = element.bodyBlockExpression ?: return null
            val statements = block.statements
            val value: org.jetbrains.kotlin.psi.KtExpression? = if (statements.isEmpty()) null else {
                val statement = statements.single()
                if (statement !is org.jetbrains.kotlin.psi.KtReturnExpression) {
                    if (statement is org.jetbrains.kotlin.psi.KtDeclaration || statement is org.jetbrains.kotlin.psi.KtLoopExpression) return null
                    if (statement is org.jetbrains.kotlin.psi.KtBinaryExpression && statement.operationToken in org.jetbrains.kotlin.lexer.KtTokens.ALL_ASSIGNMENTS) return null
                    val type = analysis.resolved.expressionTypes[statement] ?: return null
                    if (!type.isUnitType() && !type.isNothingType()) return null
                    if (type.isUnitType() && (ifWithoutElse(statement) || resultingWhens(statement).any { it.elseExpression == null && missesCases(analysis, it) })) return null
                }
                statement
            }
            val returned = (value as? org.jetbrains.kotlin.psi.KtReturnExpression)?.returnedExpression
            val requireType = value?.let { analysis.resolved.expressionTypes[it] }?.isNothingType() == true
            // A one-line return's fix is the inspection's warning's; the rest are shown as information, an intention at the caret.
            val warning = value is org.jetbrains.kotlin.psi.KtReturnExpression && value.returnedExpression !is org.jetbrains.kotlin.psi.KtWhenExpression && '\n' !in value.text
            val kind = if (warning) Kind.INSPECTION_FIX else Kind.INTENTION
            return Action(family, family, kind, {
                val declared = indentOf(element)
                val body = returned ?: value
                // The body's further lines as far in from the declaration as they were from the block's statement.
                val moved = body?.let { shifted(it, declared.length - indentOf(it).length) } ?: "Unit"
                // `replaceWithExpressionBodyPreservingComments`: the block's own comments stay where they were around
                // its statement: those before it go after `=` (on lines of their own, one indent in, where they had
                // them), those after it after the new body.
                val children = generateSequence(block.lBrace?.nextSibling) { it.nextSibling }.toList()
                val comments = children.filterIsInstance<PsiComment>()
                val leading = value?.let { v -> comments.filter { it.textRange.startOffset < v.textRange.startOffset } } ?: comments
                val trailing = comments - leading.toSet()
                val ownLines = leading.isNotEmpty() && (leading.first().prevSibling as? PsiWhiteSpace)?.text?.contains('\n') == true
                val inner = "$declared    "
                val head = when {
                    leading.isEmpty() -> "= "
                    ownLines -> "=\n" + leading.joinToString("") { "$inner${it.text}\n" } + inner
                    // On the line: each with the space after it, where a statement follows (`/* c */ 2`, `/* todo */Unit`).
                    else -> "= " + leading.joinToString("") { c ->
                        c.text + when {
                            c.tokenType == org.jetbrains.kotlin.lexer.KtTokens.EOL_COMMENT -> "\n$inner"
                            value != null && c.nextSibling is PsiWhiteSpace -> " "
                            else -> ""
                        }
                    }
                }
                val text = head + moved + trailing.joinToString("") { " " + it.text }
                // Without a type, the caret goes to the body, or after comments on lines of their own.
                val bodyAt = if (ownLines) head.length - inner.length - 1 else head.length
                val edits = ArrayList<Edit>()
                val function = element as? org.jetbrains.kotlin.psi.KtNamedFunction
                var typeEnd = function?.typeReference?.textRange?.endOffset
                if (requireType && function != null && !function.hasDeclaredReturnType() && statements.isNotEmpty()) {
                    val at = function.valueParameterList?.textRange?.endOffset ?: block.textRange.startOffset
                    edits += Edit(at, at, ": Unit")
                    typeEnd = at + ": Unit".length
                }
                // A block on a line of its own (after a comment) leaves `=` there, a continuation indent in.
                val before = block.prevSibling as? PsiWhiteSpace
                val start = block.textRange.startOffset
                if (before != null && '\n' in before.text) {
                    val lineStart = before.textRange.startOffset + before.text.lastIndexOf('\n') + 1
                    edits += Edit(lineStart, block.textRange.endOffset, "$declared        $text")
                } else {
                    // The formatter's space between the parameters and `=`.
                    edits += Edit(start, block.textRange.endOffset, if (before == null) " $text" else text)
                }
                // The caret after the type where the function has one, else at the new body.
                val last = edits.last()
                val bodyStart = last.start + edits.dropLast(1).sumOf { it.text.length - (it.end - it.start) } + last.text.length - text.length + bodyAt
                Change(edits, typeEnd ?: bodyStart)
            })
        }

        /** `resultingWhens`: the `when`s whose value the expression's is. */
        private fun resultingWhens(e: org.jetbrains.kotlin.psi.KtExpression?): List<org.jetbrains.kotlin.psi.KtWhenExpression> = when (e) {
            is org.jetbrains.kotlin.psi.KtWhenExpression -> listOf(e) + e.entries.flatMap { resultingWhens(it.expression) }
            is org.jetbrains.kotlin.psi.KtIfExpression -> resultingWhens(e.then) + resultingWhens(e.`else`)
            is org.jetbrains.kotlin.psi.KtBinaryExpression -> resultingWhens(e.left) + resultingWhens(e.right)
            is org.jetbrains.kotlin.psi.KtUnaryExpression -> resultingWhens(e.baseExpression)
            is KtBlockExpression -> resultingWhens(e.statements.lastOrNull())
            else -> emptyList()
        }

        /** `computeMissingCases(...).isNotEmpty()`, by the compiler's own computation. */
        private fun missesCases(analysis: Analysis, e: org.jetbrains.kotlin.psi.KtWhenExpression): Boolean {
            val fir = analysis.resolved.whens[e] ?: return false
            return runCatching { org.jetbrains.kotlin.fir.resolve.transformers.FirWhenExhaustivenessComputer.computeAllMissingCases(analysis.resolved.session, fir) }.getOrNull()?.isNotEmpty() == true
        }

        private fun ifWithoutElse(e: org.jetbrains.kotlin.psi.KtExpression?): Boolean = when (e) {
            is org.jetbrains.kotlin.psi.KtIfExpression -> e.`else` == null || ifWithoutElse(e.then) || ifWithoutElse(e.`else`)
            is org.jetbrains.kotlin.psi.KtWhenExpression -> e.entries.any { ifWithoutElse(it.expression) }
            is org.jetbrains.kotlin.psi.KtBinaryExpression -> ifWithoutElse(e.left) || ifWithoutElse(e.right)
            is org.jetbrains.kotlin.psi.KtUnaryExpression -> ifWithoutElse(e.baseExpression)
            is KtBlockExpression -> ifWithoutElse(e.statements.lastOrNull())
            else -> false
        }
    }

    /** The modifiers a modifier takes the place of (`MODIFIERS_TO_REPLACE`). */
    private val MODIFIERS_TO_REPLACE = mapOf(
        KtTokens.OVERRIDE_KEYWORD to listOf(KtTokens.OPEN_KEYWORD), KtTokens.ABSTRACT_KEYWORD to listOf(KtTokens.OPEN_KEYWORD, KtTokens.FINAL_KEYWORD),
        KtTokens.OPEN_KEYWORD to listOf(KtTokens.FINAL_KEYWORD, KtTokens.ABSTRACT_KEYWORD), KtTokens.FINAL_KEYWORD to listOf(KtTokens.ABSTRACT_KEYWORD, KtTokens.OPEN_KEYWORD),
        KtTokens.PUBLIC_KEYWORD to listOf(KtTokens.PROTECTED_KEYWORD, KtTokens.PRIVATE_KEYWORD, KtTokens.INTERNAL_KEYWORD),
        KtTokens.PROTECTED_KEYWORD to listOf(KtTokens.PUBLIC_KEYWORD, KtTokens.PRIVATE_KEYWORD, KtTokens.INTERNAL_KEYWORD),
        KtTokens.PRIVATE_KEYWORD to listOf(KtTokens.PUBLIC_KEYWORD, KtTokens.PROTECTED_KEYWORD, KtTokens.INTERNAL_KEYWORD),
        KtTokens.INTERNAL_KEYWORD to listOf(KtTokens.PUBLIC_KEYWORD, KtTokens.PROTECTED_KEYWORD, KtTokens.PRIVATE_KEYWORD),
        KtTokens.EXPECT_KEYWORD to listOf(KtTokens.ACTUAL_KEYWORD), KtTokens.ACTUAL_KEYWORD to listOf(KtTokens.EXPECT_KEYWORD),
    )

    /**
     * `addModifier` (the compiler's `addRemoveModifier`): a declaration with no modifiers gets [modifier] before its first
     * word (after its comments); otherwise it goes after the last annotation, comment or modifier that comes before it in
     * Kotlin's order, the one it takes the place of dropped, and the modifiers are then spaced as the formatter spaces them.
     */
    internal fun addModifier(owner: org.jetbrains.kotlin.psi.KtModifierListOwner, modifier: org.jetbrains.kotlin.lexer.KtModifierKeywordToken): List<Edit> {
        val list = owner.modifierList
        if (list == null) {
            val anchor = generateSequence(owner.firstChild) { it.nextSibling }
                .first { it !is PsiComment && it !is PsiWhiteSpace && it !is org.jetbrains.kotlin.psi.KtContextReceiverList }
            return listOf(Edit(anchor.textRange.startOffset, anchor.textRange.startOffset, modifier.value + " "))
        }
        if (list.hasModifier(modifier)) return emptyList()
        val replaced = MODIFIERS_TO_REPLACE[modifier]?.firstNotNullOfOrNull { list.getModifier(it) }
        if (replaced != null && list.firstChild === list.lastChild) return listOf(Edit(replaced.textRange.startOffset, replaced.textRange.endOffset, modifier.value))
        // The list's words and the space after each, the one replaced gone (keeping a line break that went with it).
        val order = org.jetbrains.kotlin.lexer.KtTokens.MODIFIER_KEYWORDS_ARRAY.indexOf(modifier)
        class Word(val element: PsiElement?, val text: String, var after: String)
        val words = ArrayList<Word>()
        for (child in generateSequence(list.firstChild) { it.nextSibling }) {
            if (child is PsiWhiteSpace) {
                words.lastOrNull()?.let { it.after = if ('\n' in it.after) it.after else child.text }
                continue
            }
            if (child === replaced) {
                // Its space joins the one before it; a line break among them stays.
                words.lastOrNull()?.let { it.after = if ('\n' in it.after) it.after else " " }
                continue
            }
            words += Word(child, child.text, "")
        }
        val outside = list.nextSibling as? PsiWhiteSpace
        // After the last word that comes before the new one (an annotation or comment always does).
        val at = words.indexOfLast { w ->
            val e = w.element!!
            e is org.jetbrains.kotlin.psi.KtAnnotation || e is org.jetbrains.kotlin.psi.KtAnnotationEntry ||
                order > org.jetbrains.kotlin.lexer.KtTokens.MODIFIER_KEYWORDS_ARRAY.indexOf(e.node.elementType)
        }
        var outsideText: String? = null
        if (at < 0) {
            words.add(0, Word(null, modifier.value, " "))
        } else {
            val anchor = words[at]
            val annotation = anchor.element is org.jetbrains.kotlin.psi.KtAnnotation || anchor.element is org.jetbrains.kotlin.psi.KtAnnotationEntry
            val wordAnchor = !annotation && anchor.element !is org.jetbrains.kotlin.psi.KtContextReceiverList && anchor.element !is PsiComment
            val last = at == words.lastIndex
            when {
                // After an annotation or comment with space after it: past that space.
                !wordAnchor && anchor.after.isNotEmpty() -> words.add(at + 1, Word(null, modifier.value, " "))
                // At the list's end: a line break after the list moves in before the new word.
                last && outside != null && '\n' in outside.text -> {
                    words.add(at + 1, Word(null, modifier.value, ""))
                    anchor.after = outside.text
                    outsideText = " "
                }
                else -> {
                    words.add(at + 1, Word(null, modifier.value, anchor.after))
                    // A member's or class's annotations stand on lines of their own once formatted (`*_ANNOTATION_WRAP`: always).
                    anchor.after = if (annotation && wrapsAnnotations(owner)) "\n" + indentOf(owner) else " "
                }
            }
        }
        val text = words.mapIndexed { i, w -> w.text + if (i < words.lastIndex) w.after.ifEmpty { " " } else "" }.joinToString("")
        // One edit, so the caret before the declaration stays before what is put there.
        if (outsideText != null && outside != null) return listOf(Edit(list.textRange.startOffset, outside.textRange.endOffset, text + outsideText))
        return listOf(Edit(list.textRange.startOffset, list.textRange.endOffset, text))
    }

    /** Whether the formatter puts [owner]'s annotations on lines of their own: a class's, a function's or a member property's (not a local's or a parameter's). */
    private fun wrapsAnnotations(owner: PsiElement) = owner is org.jetbrains.kotlin.psi.KtClassOrObject || owner is org.jetbrains.kotlin.psi.KtNamedFunction ||
        (owner is org.jetbrains.kotlin.psi.KtProperty && !owner.isLocal)

    internal object MakeOpen : Intention<org.jetbrains.kotlin.psi.KtCallableDeclaration>(org.jetbrains.kotlin.psi.KtCallableDeclaration::class.java) {
        override val family: SourceText = "Make 'open'"

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtCallableDeclaration) =
            (element is org.jetbrains.kotlin.psi.KtProperty || element is org.jetbrains.kotlin.psi.KtNamedFunction) &&
                !element.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.OPEN_KEYWORD) && !element.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.ABSTRACT_KEYWORD) &&
                !element.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.PRIVATE_KEYWORD)

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtCallableDeclaration): Action? {
            val symbol = analysis.resolved.declarations[element]?.firstOrNull() as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*> ?: return null
            val modality = symbol.fir.status.modality
            if (modality == org.jetbrains.kotlin.descriptors.Modality.OPEN || modality == org.jetbrains.kotlin.descriptors.Modality.ABSTRACT) return null
            val owner = element.containingClassOrObject ?: return null
            val ownerSymbol = analysis.resolved.declarations[owner]?.firstOrNull() as? org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol<*> ?: return null
            val ownerModality = ownerSymbol.fir.status.modality
            val applicable = owner.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.ENUM_KEYWORD) || ownerModality == org.jetbrains.kotlin.descriptors.Modality.OPEN ||
                ownerModality == org.jetbrains.kotlin.descriptors.Modality.ABSTRACT || ownerModality == org.jetbrains.kotlin.descriptors.Modality.SEALED
            if (!applicable) return null
            return action(family.loc, Priority.LOW) { Change(addModifier(element, org.jetbrains.kotlin.lexer.KtTokens.OPEN_KEYWORD)) }
        }
    }

    internal object ExpandBoolean : Intention<org.jetbrains.kotlin.psi.KtExpression>(org.jetbrains.kotlin.psi.KtExpression::class.java) {
        override val family: SourceText = "Expand boolean expression to 'if else'"

        private fun target(e: PsiElement?) = e is org.jetbrains.kotlin.psi.KtSimpleNameExpression || e is org.jetbrains.kotlin.psi.KtCallExpression ||
            e is org.jetbrains.kotlin.psi.KtQualifiedExpression || e is org.jetbrains.kotlin.psi.KtOperationExpression || e is org.jetbrains.kotlin.psi.KtParenthesizedExpression

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtExpression) = true

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtExpression): Action? {
            if (!target(element) || target(element.parent)) return null
            if (org.jetbrains.kotlin.psi.KtPsiUtil.safeDeparenthesize(element) is org.jetbrains.kotlin.psi.KtConstantExpression) return null
            val parent = element.parent
            if (parent is KtValueArgument || parent is org.jetbrains.kotlin.psi.KtParameter || parent is org.jetbrains.kotlin.psi.KtStringTemplateEntry) return null
            val type = analysis.resolved.expressionTypes[element] as? org.jetbrains.kotlin.fir.types.ConeClassLikeType ?: return null
            // `isBooleanType`: the class alone, `Boolean?` too.
            if (type.lookupTag.classId != org.jetbrains.kotlin.name.StandardClassIds.Boolean) return null
            return action(family.loc) {
                val placed = Placed(element)
                val indent = placed.indent
                // The expression, now the condition, one indent further in on its further lines.
                val condition = shifted(element, indent.length - indentOf(element).length + 4)
                // Its `)` on a line of its own where the condition breaks lines outside its lambdas (`IF_RPAREN_ON_NEW_LINE`).
                val rparen = if (breaksOutsideLambdas(element)) "\n$indent)" else ")"
                placed.change("if ($condition$rparen {\n$indent    true\n$indent} else {\n$indent    false\n$indent}")
            }
        }
    }

    /**
     * Where [element] is replaced by text over several lines, the line breaks Kotlin's formatter then puts around it
     * (`kotlinSpacingRules`): a one-line lambda it is in breaks after `{` (or `->`) and before `}`, and the `)` after an
     * `if` or loop condition it is in goes to a line of its own (`IF_RPAREN_ON_NEW_LINE`), unless a lambda, object or
     * anonymous function in the condition holds it.
     */
    private class Placed(private val element: PsiElement) {
        private val lambda = (element.parent as? KtBlockExpression)?.parent as? org.jetbrains.kotlin.psi.KtFunctionLiteral

        /** The space between the lambda's `{` (or `->`) and [element], its first statement, where it has no line break. */
        private val before = lambda?.takeIf { alone(element) { it.prevSibling } }?.let { lambdaSpace(PsiTreeUtil.prevLeaf(element)) }

        /** The space between [element], the lambda's last statement, and its `}`, where it has no line break. */
        private val after = lambda?.takeIf { alone(element) { it.nextSibling } }?.let { lambdaSpace(PsiTreeUtil.nextLeaf(element)) }

        /** The indent the replacement's first line has. */
        val indent: String = lambda?.takeIf { before != null }?.let { indentOf(it) + "    " } ?: indentOf(element)

        /** Whether nothing but white space and comments is on that side of [e] in its block. */
        private fun alone(e: PsiElement, next: (PsiElement) -> PsiElement?) =
            generateSequence(next(e), next).all { it is PsiWhiteSpace || it is PsiComment }

        private fun lambdaSpace(leaf: PsiElement?): IntRange? =
            (leaf as? PsiWhiteSpace)?.takeIf { '\n' !in it.text }?.let { it.textRange.startOffset until it.textRange.endOffset }

        /** The condition's `)` that moves to a line of its own, where no line break comes before it. */
        private val rparen: PsiElement? = rparenAfter(element)

        private fun rparenAfter(start: PsiElement): PsiElement? {
            var e: PsiElement? = start
            while (e != null && e !is PsiFile) {
                if (e is org.jetbrains.kotlin.psi.KtFunctionLiteral || e is org.jetbrains.kotlin.psi.KtObjectLiteralExpression ||
                    (e is org.jetbrains.kotlin.psi.KtNamedFunction && e.name == null)) return null
                if (e is KtContainerNode && e.node.elementType == org.jetbrains.kotlin.KtNodeTypes.CONDITION) {
                    var next = e.nextSibling
                    while (next is PsiWhiteSpace || next is PsiComment) {
                        if ('\n' in next.text) return null
                        next = next.nextSibling
                    }
                    return next?.takeIf { it.node.elementType == org.jetbrains.kotlin.lexer.KtTokens.RPAR }
                }
                e = e.parent
            }
            return null
        }

        /** The replacement's edits, the caret at its start. */
        fun change(text: String): Change {
            val start = element.textRange.startOffset
            val end = element.textRange.endOffset
            val edits = ArrayList<Edit>()
            if (before != null) edits += Edit(before.first, before.last + 1, "\n$indent")
            edits += Edit(start, end, text)
            if (after != null) edits += Edit(after.first, after.last + 1, "\n" + indentOf(lambda!!))
            rparen?.let { r ->
                val from = (r.prevSibling as? PsiWhiteSpace)?.textRange?.startOffset ?: r.textRange.startOffset
                if (from >= end) edits += Edit(from, r.textRange.startOffset, "\n" + indentOf(r.parent))
            }
            return Change(edits, if (before != null) before.first + 1 + indent.length else start)
        }
    }

    internal object SplitProperty : Intention<org.jetbrains.kotlin.psi.KtProperty>(org.jetbrains.kotlin.psi.KtProperty::class.java) {
        override val family: SourceText = "Split property declaration"

        override fun ranges(element: org.jetbrains.kotlin.psi.KtProperty): List<IntRange> {
            val initializer = element.initializer ?: return emptyList()
            return listOf(0..initializer.textRange.startOffset - element.textRange.startOffset)
        }

        override fun byPsi(element: org.jetbrains.kotlin.psi.KtProperty) = element.isLocal && element.parent !is org.jetbrains.kotlin.psi.KtWhenExpression && element.initializer != null

        override fun offer(analysis: Analysis, element: org.jetbrains.kotlin.psi.KtProperty): Action? {
            val initializer = element.initializer ?: return null
            // The initializer's type; where the analysis keeps none for it (a `suspend { }`), the property's, which is the same.
            val type = analysis.resolved.expressionTypes[initializer] ?: analysis.declaredType(element) ?: return null
            val name = element.nameIdentifier ?: return null
            return action(family.loc, Priority.LOW) {
                val text = KotlinTypeText(analysis.resolved)
                val typeText = if (element.typeReference == null && type !is org.jetbrains.kotlin.fir.types.ConeErrorType) ": " + text.render(text.approximate(type)) else ""
                // `val x = v` becomes `val x: T` and, on the next line, `x = v`: the initializer stays where it is.
                val anchor = element.typeReference?.textRange?.endOffset ?: name.textRange.endOffset
                val written = element.nameAsSafeName.render()
                // `x = v` is made by pattern, which puts the initializer in parentheses where the assignment needs them
                // (an elvis that jumps: `x = (y ?: return)`); there it is written anew.
                val assignment = org.jetbrains.kotlin.psi.KtPsiFactory(element.project, markGenerated = false).createExpression("$written = 0") as org.jetbrains.kotlin.psi.KtBinaryExpression
                if (org.jetbrains.kotlin.psi.KtPsiUtil.areParenthesesNecessary(initializer, assignment.right!!, assignment)) {
                    return@action Change(importEdits(element.containingKtFile, text.imports) +
                        Edit(anchor, initializer.textRange.endOffset, typeText + "\n" + indentOf(element) + written + " = (" + initializer.text + ")"))
                }
                Change(importEdits(element.containingKtFile, text.imports) + Edit(anchor, anchor, typeText + "\n" + indentOf(element) + written))
            }
        }
    }

    /** A declaration's return type, as the analysis inferred it where none is written. */
    internal fun Analysis.returnType(declaration: org.jetbrains.kotlin.psi.KtDeclarationWithBody): org.jetbrains.kotlin.fir.types.ConeKotlinType? = declaredType(declaration)

    /** `KaSession.isUnitType`: the class alone, `Unit?` too. */
    private fun org.jetbrains.kotlin.fir.types.ConeKotlinType.isUnitType() =
        (this as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId == org.jetbrains.kotlin.name.StandardClassIds.Unit

    private fun org.jetbrains.kotlin.fir.types.ConeKotlinType.isNothingType() =
        (this as? org.jetbrains.kotlin.fir.types.ConeClassLikeType)?.lookupTag?.classId == org.jetbrains.kotlin.name.StandardClassIds.Nothing

    /** An element found but offering nothing: the search stops there, as IntelliJ's does where it has no presentation. */
    internal val NONE = Action("", "", Kind.INTENTION, { Change(emptyList()) })

    private val INTENTIONS: List<Intention<*>> = listOf(
        AddNameToArgument, AddNamesToCallArguments, AddNamesToFollowingArguments, RemoveArgumentName, RemoveAllArgumentNames,
        FlipBinaryExpression, DeMorgansLaw, ConvertToReceiverScope("with"), ConvertToReceiverScope("run"),
        ConvertToValueScope("also", true), ConvertToValueScope("also", false), ConvertToValueScope("apply", true), ConvertToValueScope("apply", false),
        ConcatenationToTemplate, ConcatenationToTemplateFix, TemplateToConcatenation, WhenToIf, IfToWhen, AddLabeledReturn,
        *KotlinQuickFixes.ALL.toTypedArray(),
        AddBraces, AddBracesToAllBranches, RemoveBraces,
        SpecifyType, ConvertToBlockBody, RemoveExplicitType, ConvertToExpressionBody, MakeOpen, ExpandBoolean, SplitProperty,
    )
}
