@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinIntentions.Analysis
import ditto.ide.code.kotlin.KotlinIntentions.declaredType
import ditto.ide.code.kotlin.KotlinIntentions.importEdits
import ditto.ide.code.kotlin.KotlinIntentions.indentOf
import ditto.ide.code.kotlin.KotlinIntentions.shifted
import ditto.ide.code.kotlin.KotlinIntentions.stableNameFor
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.impl.source.tree.LeafPsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.declarations.utils.isOperator
import org.jetbrains.kotlin.fir.declarations.primaryConstructorIfAny
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.resolve.lookupSuperTypes
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.substitution.substitutorByMap
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeDefinitelyNotNullType
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeIntersectionType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.FirResolvedTypeRef
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtArrayAccessExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtDestructuringDeclarationEntry
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtOperationReferenceExpression
import org.jetbrains.kotlin.psi.KtLabelReferenceExpression
import org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtBlockStringTemplateEntry
import org.jetbrains.kotlin.psi.KtCallElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtCatchClause
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtConstructorCalleeExpression
import org.jetbrains.kotlin.psi.KtConstructorDelegationReferenceExpression
import org.jetbrains.kotlin.psi.KtContainerNode
import org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtDestructuringDeclaration
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtDoubleColonExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtEscapeStringTemplateEntry
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtFunction
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtIsExpression
import org.jetbrains.kotlin.psi.KtLabeledExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectLiteralExpression
import org.jetbrains.kotlin.psi.KtOperationExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtPostfixExpression
import org.jetbrains.kotlin.psi.KtPrefixExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPropertyAccessor
import org.jetbrains.kotlin.psi.KtPsiUtil
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtReferenceExpression
import org.jetbrains.kotlin.psi.KtSafeQualifiedExpression
import org.jetbrains.kotlin.psi.KtScript
import org.jetbrains.kotlin.psi.KtScriptInitializer
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtSimpleNameStringTemplateEntry
import org.jetbrains.kotlin.psi.KtStatementExpression
import org.jetbrains.kotlin.psi.KtStringTemplateEntry
import org.jetbrains.kotlin.psi.KtStringTemplateEntryWithExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtSuperExpression
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.KtTypeElement
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUnaryExpression
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtVariableDeclaration
import org.jetbrains.kotlin.psi.KtWhenConditionWithExpression
import org.jetbrains.kotlin.psi.KtWhenEntry
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.psiUtil.getNextSiblingIgnoringWhitespaceAndComments
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.psi.psiUtil.getPrevSiblingIgnoringWhitespaceAndComments
import org.jetbrains.kotlin.psi.psiUtil.isFunctionalExpression
import org.jetbrains.kotlin.psi.psiUtil.parents
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf
import org.jetbrains.kotlin.types.AbstractTypeChecker
import org.jetbrains.kotlin.util.capitalizeDecapitalize.decapitalizeSmart

/**
 * Introduce variable (IntelliJ's Extract > Variable, Ctrl+Alt+V) for Kotlin, a port of the K2 Kotlin plugin's
 * (IntelliJ IDEA 2025.3, Apache 2.0: `KotlinIntroduceVariableHandler`, `K2IntroduceVariableHandler`,
 * `KotlinIntroduceVariableContext`, `K2SemanticMatcher`, `KotlinNameSuggester`, `KotlinDeclarationNameValidator`):
 * the expression selected (or one round the caret), the places it can be declared ([Target.scopes]: the block it is in
 * and, where it reads nothing a lambda round it declares, the blocks outside those lambdas), the other occurrences of
 * it there, and the text the variable makes as one change. IntelliJ edits its tree and then reformats what changed;
 * this writes the same text as edits, laid out as that formatter lays it.
 */
object KotlinIntroduceVariable {
    /** What can be introduced: the expression's [range] (a string's part's, where it is one), where it may be declared, innermost first. */
    class Target internal constructor(val range: IntRange, val scopes: List<Scope>, internal val selected: Occurrence)

    /**
     * One place [Target] can be declared in: the code [container] ranges over (shown while it is chosen), the
     * [occurrences] of the expression there (the selected one among them), and the names a destructuring
     * declaration would give where the expression's value can be taken apart ([destructuring], null where not): where
     * the selected occurrence alone is introduced, as a statement whose value nothing reads.
     */
    class Scope internal constructor(
        val container: IntRange, val occurrences: List<IntRange>, val destructuring: List<String>?,
        internal val target: KtElement, internal val found: List<Occurrence>,
    )

    /** What [Target] or [around] found, or [why] there is nothing to introduce. */
    class Found(val target: Target?, val why: String?)

    /**
     * The variable introduced: the [change] that makes it, the range of its name in the declaration ([declared], in
     * the text made, the first name of a destructuring declaration's) and of each use of that name the change wrote
     * ([uses]), for its name to be edited in place, where the caret goes, and the names suggested for it, best first
     * ([suggestions], the first the one written).
     */
    class Introduced(val change: KotlinChange, val declared: IntRange, val uses: List<IntRange>, val caret: Int, val names: List<String>, val suggestions: List<String> = names)

    /** How the variable is written: `var` rather than `val`, its type written out, and taken apart ([destructure]). */
    class Options(val all: Boolean = true, val isVar: Boolean = false, val explicitType: Boolean = false, val destructure: Boolean = true)

    const val NO_EXPRESSION = "Cannot perform refactoring without an expression"
    const val NO_CONTAINER = "Cannot refactor in this place"
    const val UNIT = "Cannot introduce expression of unit type"

    // --- What is selected -------------------------------------------------------------------------------------

    /**
     * The expressions round the caret at [offset] that can be introduced, innermost first (`getSmartSelectSuggestions`):
     * IntelliJ lists them to choose from when the caret has no selection.
     */
    fun around(resolved: KotlinAnalysis.Resolved, offset: Int): List<IntRange> = suggestions(resolved, offset, true).map { it.textRange.let { r -> r.startOffset until r.endOffset } }

    private fun suggestions(resolved: KotlinAnalysis.Resolved, offset: Int, original: Boolean): List<KtExpression> {
        if (offset < 0) return emptyList()
        val file = resolved.file
        val at = file.findElementAt(offset) ?: return emptyList()
        if (at is PsiWhiteSpace || original && at.isToken(KtTokens.RPAR) || at is PsiComment ||
            at.isToken(KtTokens.DOT) || at.isToken(KtTokens.COMMA) || at.getParentOfType<org.jetbrains.kotlin.kdoc.psi.api.KDoc>(true, KtDeclaration::class.java) != null
        ) return suggestions(resolved, offset - 1, false)
        val analysis = Analysis(resolved)
        val elements = ArrayList<KtExpression>()
        var element: PsiElement? = at
        while (element != null && !(element is KtBlockExpression && element.parent !is KtFunctionLiteral) && element !is KtNamedFunction && element !is KtClassBody) {
            var add = false
            var keepPrevious = true
            if (element is KtTypeElement) {
                keepPrevious = false
            } else if (element is KtExpression && element !is KtStatementExpression) {
                add = when {
                    element is KtParenthesizedExpression -> false
                    KtPsiUtil.isLabelIdentifierExpression(element) -> false
                    element.parent is KtQualifiedExpression -> (element.parent as KtQualifiedExpression).receiverExpression === element
                    element.parent is KtCallElement || element.parent is KtThisExpression || PsiTreeUtil.getParentOfType(element, KtSuperExpression::class.java) != null -> false
                    element.parent is KtOperationExpression && (element.parent as KtOperationExpression).operationReference === element -> false
                    else -> true
                }
                if (add && (hasUnitType(analysis, element) || nonExtractableQualifier(resolved, element))) add = false
            }
            if (add) elements += element as KtExpression
            if (!keepPrevious) elements.clear()
            element = element.parent
        }
        return elements
    }

    private fun PsiElement?.isToken(type: org.jetbrains.kotlin.com.intellij.psi.tree.IElementType) = this is LeafPsiElement && elementType == type

    private fun hasUnitType(analysis: Analysis, e: KtExpression): Boolean {
        val type = analysis.typeOf(e) ?: return true
        return type.isUnit
    }

    /**
     * What can be introduced from [start] to [end] of [resolved]'s file (`findElementAtRange` and the handler's
     * checks); where [start] is [end], the innermost expression round the caret (as IntelliJ's list starts with it).
     */
    fun find(resolved: KotlinAnalysis.Resolved, start: Int, end: Int): Found {
        if (start == end) {
            val inner = suggestions(resolved, start, true).firstOrNull() ?: return Found(null, NO_EXPRESSION)
            return find(resolved, inner.textRange.startOffset, inner.textRange.endOffset)
        }
        val selected = elementAt(resolved, start, end) ?: return Found(null, NO_EXPRESSION)
        return target(resolved, selected)
    }

    private fun elementAt(resolved: KotlinAnalysis.Resolved, selectionStart: Int, selectionEnd: Int): Occurrence? {
        val file = resolved.file
        var first: PsiElement = file.findElementAt(selectionStart) ?: return null
        var last: PsiElement = file.findElementAt(selectionEnd - 1) ?: return null
        var start = selectionStart
        var end = selectionEnd
        fun inLiteral(e: PsiElement) = PsiTreeUtil.getParentOfType(e, KtLiteralStringTemplateEntry::class.java, KtEscapeStringTemplateEntry::class.java) != null
        if (!inLiteral(first) && !inLiteral(last)) {
            first = first.getNextSiblingIgnoringWhitespaceAndComments(true) ?: first
            last = last.getPrevSiblingIgnoringWhitespaceAndComments(true) ?: last
            start = first.textRange.startOffset
            end = last.textRange.endOffset
        }
        if (start >= end) return null
        val found = expressionAt(file, start, end)?.let { Occurrence(it, null) }
            ?: templateOrEntry(file, start, end)?.let { Occurrence(it, null) }
            ?: fragment(file, start, end)
        if (found != null && found.substring == null && nonExtractableQualifier(resolved, found.expression)) return null
        return found
    }

    /** `findElement` for an expression (`findElementOfClassAtRange`, then `findExpression`): the innermost expression the range is exactly. */
    private fun expressionAt(file: KtFile, start: Int, end: Int): KtExpression? {
        // `this@Foo`'s label is selected as the label, not its name.
        fun labelOr(e: PsiElement?) = if (e?.parent is KtLabelReferenceExpression) e.parent else e
        val from = labelOr(file.findElementAt(start))?.textRange?.startOffset ?: return null
        val to = labelOr(file.findElementAt(end - 1))?.textRange?.endOffset ?: return null
        val found = PsiTreeUtil.findElementOfClassAtRange(file, from, to, KtExpression::class.java) ?: return null
        if (found.textRange.startOffset != from || found.textRange.endOffset != to || from != start || to != end) return null
        var element: KtExpression = found
        if (element is KtScriptInitializer) element = element.body ?: return null
        if (element is KtOperationReferenceExpression && element.getReferencedNameElementType() !== KtTokens.IDENTIFIER && element.parent is KtBinaryExpression) return null
        if (element is KtDestructuringDeclarationEntry) return null
        if (KtPsiUtil.isLabelIdentifierExpression(element)) element = PsiTreeUtil.getParentOfType(element, KtExpression::class.java) ?: return null
        if (element is KtBlockExpression) element = element.statements.singleOrNull()?.takeIf { it.text == element.text } ?: return null
        if (element is KtDeclaration && !(element is KtNamedFunction && element.name == null)) return null
        if (element is KtFunctionLiteral) element = element.parent as? KtLambdaExpression ?: return null
        if (element is KtStringTemplateEntry) return null
        return element
    }

    /**
     * What a selection inside a string is (shared with extract function): the string, where it is its whole content;
     * the expression of one `$x` or `${x}` it is; or a part of the string.
     */
    internal fun stringPart(file: KtFile, start: Int, end: Int): Occurrence? =
        templateOrEntry(file, start, end)?.let { Occurrence(it, null) } ?: fragment(file, start, end)

    /** The parts of strings in [scope] that read as [pattern] does, [pattern] among them, by `K2SemanticMatcher`. */
    internal fun substringOccurrences(resolved: KotlinAnalysis.Resolved, pattern: Substring, scope: KtElement): List<Substring> =
        Matcher(resolved).occurrences(Occurrence(pattern.template, pattern), scope).mapNotNull { it.substring }

    /** `findStringTemplateOrStringTemplateEntryExpression`: a string's whole content, or one `$x` or `${x}` in it. */
    private fun templateOrEntry(file: KtFile, start: Int, end: Int): KtExpression? {
        val startEntry = file.findElementAt(start)?.getParentOfType<KtStringTemplateEntry>(false) ?: return null
        val endEntry = file.findElementAt(end - 1)?.getParentOfType<KtStringTemplateEntry>(false) ?: return null
        if (startEntry === endEntry && startEntry is KtStringTemplateEntryWithExpression) return startEntry.expression
        val template = startEntry.parent as? KtStringTemplateExpression ?: return null
        if (endEntry.parent !== template) return null
        val content = contentRange(template)
        return template.takeIf { content.startOffset == start && content.endOffset == end }
    }

    private fun contentRange(template: KtStringTemplateExpression): TextRange {
        val entries = template.entries
        if (entries.isEmpty()) {
            val open = template.firstChild.textLength
            return TextRange(template.textRange.startOffset + open, template.textRange.startOffset + open)
        }
        return TextRange(entries.first().textRange.startOffset, entries.last().textRange.endOffset)
    }

    /** `findStringTemplateFragment`: a part of a string, which becomes a string of its own (or a literal it reads as). */
    private fun fragment(file: KtFile, start: Int, end: Int): Occurrence? {
        val startEntry = file.findElementAt(start)?.getParentOfType<KtStringTemplateEntry>(false) ?: return null
        val endEntry = file.findElementAt(end - 1)?.getParentOfType<KtStringTemplateEntry>(false) ?: return null
        val template = startEntry.parent as? KtStringTemplateExpression ?: return null
        if (endEntry.parent !== template) return null
        val prefixLength = start - startEntry.textRange.startOffset
        if (startEntry !is KtLiteralStringTemplateEntry && prefixLength > 0) return null
        val suffixOffset = end - endEntry.textRange.startOffset
        if (endEntry !is KtLiteralStringTemplateEntry && suffixOffset < endEntry.textLength) return null
        val sub = Substring(template, startEntry, endEntry, startEntry.text.substring(0, prefixLength), endEntry.text.substring(suffixOffset))
        return Occurrence(template, sub)
    }

    /**
     * The spaces IntelliJ's formatter puts in code it moves into a declaration, where they are missing: inside a
     * lambda's braces on one line (`{ it }`) and before an object's supertypes' colon (`object :`), by offset.
     */
    internal fun spacing(code: KtElement): Map<Int, String> {
        val out = HashMap<Int, String>()
        code.accept(object : KtTreeVisitorVoid() {
            override fun visitLambdaExpression(expression: KtLambdaExpression) {
                val literal = expression.functionLiteral
                val open = literal.lBrace
                val close = literal.rBrace
                if (close != null && '\n' !in literal.text) {
                    if (open.nextSibling !is PsiWhiteSpace && open.nextSibling !== close) out[open.textRange.endOffset] = " "
                    if (close.prevSibling !is PsiWhiteSpace && close.prevSibling !== open) out[close.textRange.startOffset] = " "
                }
                super.visitLambdaExpression(expression)
            }

            override fun visitObjectDeclaration(declaration: KtObjectDeclaration) {
                val keyword = declaration.getObjectKeyword()
                if (declaration.isObjectLiteral() && keyword != null && declaration.getColon() != null && keyword.nextSibling !is PsiWhiteSpace) {
                    out[keyword.textRange.endOffset] = " "
                }
                super.visitObjectDeclaration(declaration)
            }
        })
        return out
    }

    /** `mustBeParenthesizedInInitializerPosition`: a binary expression a line break before an operator would end, as an initializer or a body. */
    internal fun mustBeParenthesized(e: KtExpression): Boolean {
        if (e !is KtBinaryExpression) return false
        if (e.left?.let(::mustBeParenthesized) == true) return true
        var child = e.left?.nextSibling
        while (child != null && child !== e.operationReference) {
            if (child is PsiWhiteSpace && '\n' in child.text) return true
            child = child.nextSibling
        }
        return false
    }

    /** `isNonExtractableQualifier`: a package's or a class's name qualifying something (an object's name may be introduced). */
    internal fun nonExtractableQualifier(resolved: KotlinAnalysis.Resolved, element: KtElement): Boolean {
        val qualifier = when (val parent = element.parent) {
            is KtDotQualifiedExpression -> parent.receiverExpression === element
            is KtDoubleColonExpression -> parent.receiverExpression === element
            else -> false
        }
        if (!qualifier) return false
        val name = (element as? KtDotQualifiedExpression)?.selectorExpression ?: element
        val symbol = resolved.references[name]
        if (symbol == null) {
            // A package's name resolves to nothing (the compiler gives its qualifier the type Unit, or none); an
            // unresolved name (or call) is not a qualifier.
            return name is KtSimpleNameExpression && resolved.diagnostics.none { d -> d.name.startsWith("UNRESOLVED") && d.ranges.any { it.startOffset == name.textRange.startOffset } } &&
                resolved.expressionTypes[name].let { it == null || it.isUnit }
        }
        if (symbol !is FirClassLikeSymbol<*>) return false
        if (symbol is org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol) return true
        // An object (a companion too) is a value; any other class named as a qualifier is not.
        return (symbol as? FirRegularClassSymbol)?.classKind != org.jetbrains.kotlin.descriptors.ClassKind.OBJECT
    }

    private fun target(resolved: KotlinAnalysis.Resolved, found: Occurrence): Found {
        val selected = if (found.substring == null) Occurrence(KtPsiUtil.safeDeparenthesize(found.expression), null) else found
        val expression = selected.expression
        if (selected.substring == null && isAssignmentLeft(expression)) return Found(null, NO_EXPRESSION)
        val physical = selected.physical
        // `isRefactoringApplicableByPsi`.
        val parent = physical.parent
        val applicable = when {
            parent is KtQualifiedExpression -> parent.receiverExpression === physical
            parent is KtOperationExpression && parent.operationReference === physical -> false
            else -> physical !is KtStatementExpression
        }
        if (!applicable) return Found(null, NO_EXPRESSION)
        if (PsiTreeUtil.getNonStrictParentOfType(physical, KtTypeReference::class.java, KtConstructorCalleeExpression::class.java, KtSuperExpression::class.java,
                KtConstructorDelegationReferenceExpression::class.java, KtAnnotationEntry::class.java) != null) return Found(null, NO_CONTAINER)
        val analysis = Analysis(resolved)
        if (renderedType(analysis, selected) == null) return Found(null, UNIT)
        val containers = candidateContainers(resolved, selected).ifEmpty { return Found(null, NO_CONTAINER) }
        val matcher = Matcher(resolved)
        val scopes = containers.map { (container, occurrenceContainer) ->
            val occurrences = matcher.occurrences(selected, occurrenceContainer)
            // Taken apart only where the selected one alone is declared, its value not used.
            val alone = listOf(occurrences.firstOrNull { it.range == selected.range } ?: selected)
            val destructuring = destructuringNames(analysis, selected, container, occurrences)?.takeIf { placement(analysis, container, alone)?.third == false }
            Scope(range(container), occurrences.map { it.range }, destructuring, container, occurrences)
        }
        return Found(Target(selected.range, scopes, selected), null)
    }

    private fun range(e: PsiElement) = e.textRange.startOffset until e.textRange.endOffset

    private fun isAssignmentLeft(e: PsiElement): Boolean = e.parents.any { KtPsiUtil.isAssignment(it) && (it as KtBinaryExpression).left === e }

    // --- Occurrences --------------------------------------------------------------------------------------------

    /** A string's part (`ExtractableSubstringInfo`): its entries from [start] to [end], less [prefix] of the first's text and [suffix] of the last's. */
    internal class Substring(val template: KtStringTemplateExpression, val start: KtStringTemplateEntry, val end: KtStringTemplateEntry, val prefix: String, val suffix: String) {
        val contentStart get() = start.textRange.startOffset + prefix.length
        val contentEnd get() = end.textRange.endOffset - suffix.length
        val content: String get() = template.containingFile.text.substring(contentStart, contentEnd)
        val entries: List<KtStringTemplateEntry> get() = template.entries.toList().let { all -> all.subList(all.indexOf(start), all.indexOf(end) + 1) }

        /** `guessLiteralType`: what the part reads as, where it is one constant entry: an Int, a Boolean... null for a string. */
        val literalType: ClassId? get() {
            if (start !== end || start !is KtLiteralStringTemplateEntry) return null
            val text = content
            return when {
                text == "true" || text == "false" -> StandardClassIds.Boolean
                Regex("[0-9]+").matches(text) && text.toLongOrNull()?.let { it <= Int.MAX_VALUE } == true -> StandardClassIds.Int
                Regex("[0-9]+[lL]").matches(text) -> StandardClassIds.Long
                Regex("[0-9]+\\.[0-9]+").matches(text) -> StandardClassIds.Double
                Regex("[0-9]+(\\.[0-9]+)?[fF]").matches(text) -> StandardClassIds.Float
                else -> null
            }
        }

        /** `createExpression`: the part as code of its own: a literal it reads as, or a string of it, `$$` prefixed where the string was and the part has a `$`. */
        val asCode: String get() {
            if (literalType != null) return content
            // A raw string's quotes follow its `$$` prefix, where it has one.
            val raw = template.text.trimStart('$').startsWith("\"\"\"")
            val quote = if (raw) "\"\"\"" else "\""
            val interpolation = template.interpolationPrefix?.text?.takeIf { '$' in content } ?: ""
            return interpolation + quote + content + quote
        }
    }

    /** An occurrence: an expression, or a part of a string. */
    internal class Occurrence(val expression: KtExpression, val substring: Substring?) {
        val physical: KtExpression get() = substring?.template ?: expression
        val range: IntRange get() = substring?.let { it.contentStart until it.contentEnd } ?: (expression.textRange.startOffset until expression.textRange.endOffset)
    }

    /** `K2SemanticMatcher`: occurrences of an expression, matched by what their names resolve to, not by their text. */
    private class Matcher(private val resolved: KotlinAnalysis.Resolved) {
        fun occurrences(pattern: Occurrence, scope: KtElement): List<Occurrence> {
            val out = ArrayList<Occurrence>()
            val sub = pattern.substring
            fun visit(element: PsiElement) {
                if (element is KtElement) {
                    when {
                        sub != null && element === sub.template -> { out += pattern; return }
                        sub != null && element is KtStringTemplateExpression -> {
                            matchString(element, sub)?.let { out += Occurrence(element, it); return }
                        }
                        // A part of a string that reads as a literal (`true`, `123`) is that literal, wherever it is written.
                        sub != null && sub.literalType != null && element is KtConstantExpression && element.text == sub.asCode -> {
                            out += Occurrence(element, null)
                            return
                        }
                        sub == null && element is KtExpression && matches(element, pattern.expression) -> {
                            if (!isAssignmentLeft(element)) out += Occurrence(element, null)
                            return
                        }
                    }
                }
                var child = element.firstChild
                while (child != null) {
                    visit(child)
                    child = child.nextSibling
                }
            }
            visit(scope)
            return out.ifEmpty { listOf(pattern) }
        }

        /** `getMatchedStringFragmentsOrNull`: the first part of [target] that reads as [pattern]'s. */
        private fun matchString(target: KtStringTemplateExpression, pattern: Substring): Substring? {
            val prefixLength = pattern.prefix.length
            val suffixLength = pattern.suffix.length
            val targetEntries = target.entries.toList()
            val patternEntries = pattern.entries
            for ((index, targetEntry) in targetEntries.withIndex()) {
                if (index + patternEntries.size > targetEntries.size) return null
                val targetText = targetEntry.text
                if (pattern.start === pattern.end && (prefixLength > 0 || suffixLength > 0)) {
                    if (targetEntry !is KtLiteralStringTemplateEntry) continue
                    val patternText = pattern.start.text.let { it.substring(prefixLength, it.length - suffixLength) }
                    val i = targetText.indexOf(patternText)
                    if (i < 0) continue
                    return Substring(target, targetEntry, targetEntry, targetText.substring(0, i), targetText.substring(i + patternText.length))
                }
                val byTextStart = pattern.start is KtLiteralStringTemplateEntry
                val byTextEnd = pattern.end is KtLiteralStringTemplateEntry
                val targetPrefix = if (byTextStart) {
                    if (targetEntry !is KtLiteralStringTemplateEntry) continue
                    val patternText = pattern.start.text.substring(prefixLength)
                    if (!targetText.endsWith(patternText)) continue
                    targetText.substring(0, targetText.length - patternText.length)
                } else ""
                val lastTarget = targetEntries[index + patternEntries.lastIndex]
                val targetSuffix = if (byTextEnd) {
                    if (lastTarget !is KtLiteralStringTemplateEntry) continue
                    val patternText = pattern.end.text.let { it.substring(0, it.length - suffixLength) }
                    if (!lastTarget.text.startsWith(patternText)) continue
                    lastTarget.text.substring(patternText.length)
                } else ""
                val from = if (byTextStart) 1 else 0
                val to = if (byTextEnd) patternEntries.lastIndex - 1 else patternEntries.lastIndex
                if ((from..to).all { entryMatches(targetEntries[index + it], patternEntries[it]) }) {
                    return Substring(target, targetEntry, lastTarget, targetPrefix, targetSuffix)
                }
            }
            return null
        }

        private fun entryMatches(t: KtStringTemplateEntry, p: KtStringTemplateEntry): Boolean = when {
            t is KtStringTemplateEntryWithExpression && p is KtStringTemplateEntryWithExpression -> {
                val te = t.expression
                val pe = p.expression
                te != null && pe != null && matches(te, pe)
            }
            t is KtLiteralStringTemplateEntry && p is KtLiteralStringTemplateEntry -> t.text == p.text
            t is KtEscapeStringTemplateEntry && p is KtEscapeStringTemplateEntry -> t.unescapedValue == p.unescapedValue
            else -> false
        }

        fun matches(target: KtExpression, pattern: KtExpression): Boolean {
            if (target === pattern) return true
            val t = KtPsiUtil.safeDeparenthesize(target)
            val p = KtPsiUtil.safeDeparenthesize(pattern)
            if (t === p) return true
            if (insideType(t) != insideType(p)) return false
            return when (p) {
                is KtConstantExpression -> t is KtConstantExpression && t.node.elementType == p.node.elementType && t.text == p.text
                is KtStringTemplateExpression -> t is KtStringTemplateExpression && t.entries.size == p.entries.size &&
                    t.entries.zip(p.entries).all { (a, b) -> entryMatches(a, b) }
                is KtThisExpression -> t is KtThisExpression && bound(t) != null && bound(t) == bound(p)
                is KtSuperExpression -> false
                is KtSimpleNameExpression -> t is KtSimpleNameExpression && t !is org.jetbrains.kotlin.psi.KtOperationReferenceExpression && sameReference(t, p) && sameReceivers(t, p)
                is KtCallExpression -> t is KtCallExpression && callsMatch(t, p)
                is KtQualifiedExpression -> t is KtQualifiedExpression && (t is KtSafeQualifiedExpression) == (p is KtSafeQualifiedExpression) &&
                    t.selectorExpression != null && p.selectorExpression != null && matches(t.receiverExpression, p.receiverExpression) &&
                    matches(t.selectorExpression!!, p.selectorExpression!!)
                is KtBinaryExpression -> t is KtBinaryExpression && t.operationToken == p.operationToken && !KtPsiUtil.isAssignment(t) &&
                    sameOperator(t.operationReference, p.operationReference) &&
                    pair(t.left, p.left) && pair(t.right, p.right)
                is KtPrefixExpression -> t is KtPrefixExpression && t.operationToken == p.operationToken && pair(t.baseExpression, p.baseExpression)
                is KtPostfixExpression -> t is KtPostfixExpression && t.operationToken == p.operationToken && pair(t.baseExpression, p.baseExpression)
                is KtArrayAccessExpression -> t is KtArrayAccessExpression && pair(t.arrayExpression, p.arrayExpression) &&
                    t.indexExpressions.size == p.indexExpressions.size && t.indexExpressions.zip(p.indexExpressions).all { (a, b) -> matches(a, b) }
                is KtIsExpression -> t is KtIsExpression && t.isNegated == p.isNegated && pair(t.leftHandSide, p.leftHandSide) && sameType(t.typeReference, p.typeReference)
                is KtBinaryExpressionWithTypeRHS -> t is KtBinaryExpressionWithTypeRHS && t.operationReference.text == p.operationReference.text &&
                    pair(t.left, p.left) && sameType(t.right, p.right)
                is KtDoubleColonExpression -> false
                is KtLambdaExpression, is KtObjectLiteralExpression -> false
                is KtIfExpression -> t is KtIfExpression && pair(t.condition, p.condition) && pair(t.then, p.then) && pair(t.`else`, p.`else`)
                else -> false
            }
        }

        private fun pair(t: KtExpression?, p: KtExpression?): Boolean = if (t == null || p == null) t == null && p == null else matches(t, p)

        private fun insideType(e: PsiElement) = e.getParentOfType<KtTypeReference>(false) != null

        private fun sameType(t: KtTypeReference?, p: KtTypeReference?): Boolean {
            if (t == null || p == null) return t == null && p == null
            val a = resolved.types[t]
            val b = resolved.types[p]
            if (a == null || b == null) return t.text == p.text
            return AbstractTypeChecker.equalTypes(resolved.session.typeContext, a, b)
        }

        private fun bound(e: KtThisExpression): FirBasedSymbol<*>? = resolved.references[e.instanceReference]
            ?: e.getTargetLabel()?.let { resolved.references[it] }
            ?: (resolved.expressionTypes[e] as? ConeClassLikeType)?.lookupTag?.toRegularClassSymbol(resolved.session)

        private fun symbolOf(e: PsiElement): FirBasedSymbol<*>? = resolved.references[e] ?: resolved.calls[e]

        private fun sameReference(t: KtSimpleNameExpression, p: KtSimpleNameExpression): Boolean {
            val a = symbolOf(t)
            val b = symbolOf(p)
            if (a == null || b == null) return a == null && b == null && t.getReferencedName() == p.getReferencedName() &&
                (t.parent is KtCallExpression) == (p.parent is KtCallExpression) && pair(explicitReceiver(t), explicitReceiver(p))
            return a == b
        }

        /** The receiver written before [e] where it is a selector (`a` of `a.f()`): what an unresolved call is matched by besides its name. */
        private fun explicitReceiver(e: KtExpression): KtExpression? =
            (e.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression === e }?.receiverExpression

        /** The receivers the code leaves out, each by what it is bound to, alike. */
        private fun sameReceivers(t: PsiElement, p: PsiElement): Boolean {
            val a = resolved.implicitReceivers[t].orEmpty().map { it.calleeReference.boundSymbol }
            val b = resolved.implicitReceivers[p].orEmpty().map { it.calleeReference.boundSymbol }
            return a == b
        }

        private fun sameOperator(t: PsiElement, p: PsiElement): Boolean {
            val a = resolved.operatorUses[t]
            val b = resolved.operatorUses[p]
            return a == b
        }

        private fun callsMatch(t: KtCallExpression, p: KtCallExpression): Boolean {
            val tc = t.calleeExpression ?: return false
            val pc = p.calleeExpression ?: return false
            val a = resolved.calls[t]
            val b = resolved.calls[p]
            if (a == null || b == null) {
                if (a != null || b != null) return false
                if (tc.text != pc.text || !pair(explicitReceiver(t), explicitReceiver(p))) return false
            } else if (a != b) return false
            if (!sameReceivers(t, p)) return false
            // The type arguments the compiler inferred, or those written.
            val ta = resolved.callExpressions[t]?.typeArguments?.map { (it as? org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance)?.typeRef?.coneType }
            val pa = resolved.callExpressions[p]?.typeArguments?.map { (it as? org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance)?.typeRef?.coneType }
            if (ta != null && pa != null) {
                if (ta.size != pa.size) return false
                for ((x, y) in ta.zip(pa)) {
                    if (x == null || y == null) { if (x != y) return false; continue }
                    if (!AbstractTypeChecker.equalTypes(resolved.session.typeContext, x, y)) return false
                }
            } else if (t.typeArgumentList?.text != p.typeArgumentList?.text) return false
            val targs = t.valueArguments
            val pargs = p.valueArguments
            if (targs.size != pargs.size) return false
            for ((x, y) in targs.zip(pargs)) {
                if (x.getArgumentName()?.asName != y.getArgumentName()?.asName) return false
                if (!pair(x.getArgumentExpression(), y.getArgumentExpression())) return false
            }
            return true
        }
    }

    // --- Containers ---------------------------------------------------------------------------------------------

    /** `getContainer`: the block (or body, branch, class body, file) the expression is a statement of, or in. */
    private fun containerOf(e: KtElement): KtElement? {
        if (e is KtBlockExpression || e is KtClassBody) return e
        var place: PsiElement = e
        for (parent in e.parents) {
            val found = when (parent) {
                is KtContainerNode -> !badContainerNode(parent, place)
                is KtBlockExpression -> true
                is KtWhenEntry -> place === parent.expression
                is KtDeclarationWithBody -> parent.bodyExpression === place
                is KtClassBody -> place !is KtEnumEntry
                is KtFile -> true
                else -> false
            }
            if (found) return parent as? KtElement
            place = parent
        }
        return null
    }

    /** `getOccurrenceContainer`: where the expression's other occurrences are looked for. */
    private fun occurrenceContainerOf(e: KtExpression): KtElement? {
        var result: KtElement? = null
        var place: PsiElement = e
        for (parent in e.parents) {
            when {
                parent is KtContainerNode && place !is KtBlockExpression && !badContainerNode(parent, place) -> result = parent
                parent is KtClassBody || parent is KtFile || parent is KtFunctionLiteral -> return result ?: parent as? KtElement
                parent is KtBlockExpression -> result = parent
                parent is KtWhenEntry && place !is KtBlockExpression -> result = parent
                parent is KtDeclarationWithBody && parent.bodyExpression === place && place !is KtBlockExpression -> result = parent
            }
            place = parent
        }
        return null
    }

    private fun badContainerNode(node: KtContainerNode, place: PsiElement): Boolean = when (val parent = node.parent) {
        is KtIfExpression -> parent.condition === place
        is KtLoopExpression -> parent.body !== place
        is KtArrayAccessExpression -> true
        else -> false
    }

    /** `getLambdaForFunExpressionOrLambdaBody`. */
    private fun lambdaOf(e: PsiElement): KtExpression? {
        if (e.isFunctionalExpression()) return e as? KtFunction
        val parent = (e.parent as? KtFunction)?.takeIf { it.bodyExpression === e }
        return when {
            parent is KtFunctionLiteral -> parent.parent as? KtLambdaExpression
            parent?.isFunctionalExpression() == true -> parent
            else -> null
        }
    }

    /**
     * `getCandidateContainers`: the block the expression is in, then, as long as it reads nothing a lambda round it
     * declares (its parameters, `it`, its receiver), the block each such lambda is in, outwards; each with where its
     * occurrences are looked for.
     */
    private fun candidateContainers(resolved: KotlinAnalysis.Resolved, selected: Occurrence): List<Pair<KtElement, KtElement>> {
        val physical = selected.physical
        val first = containerOf(physical) ?: return emptyList()
        val firstOccurrences = occurrenceContainerOf(physical) ?: return emptyList()
        val out = arrayListOf(first to firstOccurrences)
        var lambda = lambdaOf(first) ?: return out
        var lambdaContainer = containerOf(lambda) ?: return out
        val content = selected.substring?.let { TextRange(it.contentStart, it.contentEnd) }
        val references = PsiTreeUtil.collectElementsOfType(physical, KtReferenceExpression::class.java)
            .filter { content == null || content.contains(it.textRange) }
        val declaredBy = references.flatMap { reference -> declarationsReadBy(resolved, reference) }
        while (true) {
            if (declaredBy.any { PsiTreeUtil.isAncestor(lambda, it, false) }) break
            out += lambdaContainer to (occurrenceContainerOf(lambda) ?: break)
            lambda = lambdaOf(lambdaContainer) ?: break
            lambdaContainer = containerOf(lambda) ?: break
        }
        return out
    }

    /** What [reference] reads that is declared in the code: what it names, and the receivers it leaves out. */
    private fun declarationsReadBy(resolved: KotlinAnalysis.Resolved, reference: KtReferenceExpression): List<PsiElement> {
        val out = ArrayList<PsiElement>()
        val symbol = resolved.references[reference] ?: resolved.calls[reference.parent] ?: return out
        fun psiOf(s: FirBasedSymbol<*>?): PsiElement? = (s?.fir?.source as? KtPsiSourceElement)?.psi
        psiOf(symbol)?.let { out += it }
        for (receiver in resolved.implicitReceivers[reference].orEmpty() + resolved.implicitReceivers[reference.parent].orEmpty()) {
            psiOf(receiver.calleeReference.boundSymbol as? FirBasedSymbol<*>)?.let { out += it }
        }
        return out
    }

    // --- Types and names ----------------------------------------------------------------------------------------

    /** The expression's type as the variable is given it (`calculateExpectedType`, `toDenotable`); null where it is Unit. */
    private fun valueType(analysis: Analysis, selected: Occurrence): ConeKotlinType? {
        val resolved = analysis.resolved
        val sub = selected.substring
        if (sub != null) return (sub.literalType ?: StandardClassIds.String).let { org.jetbrains.kotlin.fir.types.impl.ConeClassLikeTypeImpl(org.jetbrains.kotlin.fir.symbols.impl.ConeClassLikeLookupTagImpl(it), emptyArray(), false) }
        val expression = selected.expression
        val type: ConeKotlinType? = if (expression is KtObjectLiteralExpression) {
            expectedTypeOfObject(resolved, expression)
        } else typeOf(analysis, expression)
        val denotable = when (type) {
            null -> null
            is ConeFlexibleType -> type.lowerBound
            is ConeIntersectionType -> type.intersectedTypes.firstOrNull { denotable(it) }
            else -> if (denotable(type)) type else null
        }
        if (denotable?.isUnit == true) return null
        return denotable ?: org.jetbrains.kotlin.fir.types.impl.ConeClassLikeTypeImpl(org.jetbrains.kotlin.fir.symbols.impl.ConeClassLikeLookupTagImpl(StandardClassIds.Any), emptyArray(), false)
    }

    /** [e]'s type where it stands: as smart-cast there, where it is. */
    private fun typeOf(analysis: Analysis, e: KtExpression): ConeKotlinType? =
        analysis.resolved.smartCastTypes[KtPsiUtil.safeDeparenthesize(e)] ?: analysis.typeOf(e)

    private fun denotable(type: ConeKotlinType): Boolean = when (type) {
        is ConeErrorType -> false
        // An anonymous object's type has no name to write; a local class's is written where it is visible.
        is ConeClassLikeType -> !type.lookupTag.classId.shortClassName.isSpecial && type.typeArguments.all { it !is ConeKotlinType || denotable(it) }
        is ConeTypeParameterType -> true
        is ConeDefinitelyNotNullType -> true
        else -> false
    }

    private fun expectedTypeOfObject(resolved: KotlinAnalysis.Resolved, e: KtObjectLiteralExpression): ConeKotlinType? {
        val parent = e.parent
        val written = when {
            parent is org.jetbrains.kotlin.psi.KtDelegatedSuperTypeEntry && parent.delegateExpression === e -> parent.typeReference
            parent is KtParameter && parent.defaultValue === e -> parent.typeReference
            parent is KtProperty && parent.initializer === e -> parent.typeReference
            else -> null
        }
        written?.let { ref -> resolved.types[ref]?.let { return it } }
        (parent as? KtValueArgument)?.let { argument ->
            val call = argument.getParentOfType<KtCallElement>(true)
            if (call != null) Analysis(resolved).parameters(call)?.get(argument)?.let { return it.returnTypeRef.coneType }
        }
        val first = e.objectDeclaration.superTypeListEntries.firstOrNull()?.typeReference
        return first?.let { resolved.types[it] } ?: org.jetbrains.kotlin.fir.types.impl.ConeClassLikeTypeImpl(org.jetbrains.kotlin.fir.symbols.impl.ConeClassLikeLookupTagImpl(StandardClassIds.Any), emptyArray(), false)
    }

    private fun renderedType(analysis: Analysis, selected: Occurrence): String? {
        val type = valueType(analysis, selected) ?: return null
        val text = KotlinTypeText(analysis.resolved)
        return text.render(text.approximate(type))
    }

    /** `KotlinDeclarationNameValidator`: whether a variable named so, declared before [anchor], clashes with none in scope there or after it. */
    internal class Validator(private val resolved: KotlinAnalysis.Resolved, private val anchor: PsiElement) {
        internal val visible: Set<String> by lazy { variablesVisible() }
        val taken = HashSet<String>()

        fun valid(name: String): Boolean {
            if (name in taken || name in visible) return false
            var sibling: PsiElement? = anchor
            while (sibling != null) {
                if (conflictIn(sibling, name)) return false
                sibling = sibling.nextSibling
            }
            return true
        }

        private fun conflictIn(root: PsiElement, name: String): Boolean {
            var found = false
            fun visit(e: PsiElement) {
                if (found) return
                if (e is KtNamedDeclaration && e.name == name && !(e is KtCallableDeclaration && e.receiverTypeReference != null)) {
                    if (e is KtParameter) {
                        if (PsiTreeUtil.isAncestor(anchor, e, false)) found = true
                    } else if (e is KtVariableDeclaration) found = true
                }
                var c = e.firstChild
                while (c != null && !found) { visit(c); c = c.nextSibling }
            }
            visit(root)
            return found
        }

        /** The names of the variables, parameters and properties in scope at [anchor]. */
        private fun variablesVisible(): Set<String> {
            val out = HashSet<String>()
            val session = resolved.session
            val at = anchor.textRange.startOffset
            var element: PsiElement = anchor
            val classes = ArrayList<FirClassSymbol<*>>()
            val receivers = ArrayList<ConeKotlinType>()
            while (true) {
                val parent = element.parent ?: break
                when (parent) {
                    is KtBlockExpression -> for (statement in parent.statements) {
                        if (statement.textRange.startOffset >= at) break
                        when (statement) {
                            is KtProperty -> statement.name?.let(out::add)
                            is KtDestructuringDeclaration -> statement.entries.forEach { e -> e.name?.let(out::add) }
                            else -> {}
                        }
                    }
                    is KtFunctionLiteral -> {
                        val function = (resolved.declarations[parent] ?: resolved.declarations[parent.parent])?.firstNotNullOfOrNull { it as? FirAnonymousFunctionSymbol }
                        if (function != null) {
                            function.fir.valueParameters.forEach { out += it.name.asString() }
                            (function.fir.receiverParameter?.typeRef as? FirResolvedTypeRef)?.coneType?.let(receivers::add)
                        } else if (parent.valueParameters.isEmpty()) out += "it"
                    }
                    is KtForExpression -> if (parent.body != null && PsiTreeUtil.isAncestor(parent.body, element, false)) {
                        parent.loopParameter?.name?.let(out::add)
                        parent.destructuringDeclaration?.entries?.forEach { e -> e.name?.let(out::add) }
                    }
                    is KtCatchClause -> parent.catchParameter?.name?.let(out::add)
                    is KtWhenExpression -> parent.subjectVariable?.name?.let(out::add)
                    is KtClassOrObject -> {
                        parent.primaryConstructorParameters.forEach { p -> p.name?.let(out::add) }
                        (resolved.declarations[parent]?.firstOrNull { it is FirClassSymbol<*> } as? FirClassSymbol<*>)?.let(classes::add)
                    }
                    is KtFile -> {}
                    else -> {}
                }
                if (parent is KtFunction && parent !is KtFunctionLiteral) {
                    parent.valueParameters.forEach { p -> p.name?.let(out::add) }
                    parent.receiverTypeReference?.let { resolved.types[it] }?.let(receivers::add)
                }
                if (parent is KtPropertyAccessor) parent.property.receiverTypeReference?.let { resolved.types[it] }?.let(receivers::add)
                element = parent
                if (parent is KtFile) break
            }
            // The members of the classes round it and of the receivers in scope, visible there.
            val inside = classes.map { it.classId }.toSet()
            fun members(symbol: FirClassSymbol<*>) {
                val scope = symbol.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS)
                for (name in scope.getCallableNames()) scope.processPropertiesByName(name) { property ->
                    if (property !is FirPropertySymbol || property.fir.receiverParameter != null) return@processPropertiesByName
                    val owner = property.callableId?.classId
                    val private = property.visibility == org.jetbrains.kotlin.descriptors.Visibilities.Private
                    if (!private || owner in inside) out += property.name.asString()
                }
                (symbol as? FirRegularClassSymbol)?.fir?.companionObjectSymbol?.let(::members)
            }
            classes.forEach(::members)
            for (receiver in receivers) {
                (lowerBound(receiver) as? ConeClassLikeType)?.lookupTag?.toRegularClassSymbol(session)?.let(::members)
            }
            // The file's own top-level properties and those of its package.
            for (declaration in resolved.file.declarations) if (declaration is KtProperty && declaration.receiverTypeReference == null) declaration.name?.let(out::add)
            for (other in resolved.others) if (other.packageFqName == resolved.file.packageFqName) {
                for (declaration in other.declarations) if (declaration is KtProperty && declaration.receiverTypeReference == null) declaration.name?.let(out::add)
            }
            return out
        }
    }

    internal fun lowerBound(type: ConeKotlinType): ConeKotlinType = (type as? ConeFlexibleType)?.lowerBound ?: type

    /** `suggestExpressionNames`: by the parameter it is given to, by its name, by its words, by its type; each made free. */
    private fun suggestNames(analysis: Analysis, selected: Occurrence, valid: (String) -> Boolean): List<String> {
        val out = LinkedHashSet<String>()
        val expression = selected.expression
        if (selected.substring == null) {
            byArgument(analysis, expression, valid)?.let(out::add)
            simpleName(expression)?.let(::cutAccessorPrefix)?.let { byIdentifier(it, valid) }?.let(out::add)
            simpleName(expression)?.let { camelNames(it, valid) }?.filter { it.length >= 3 }?.let(out::addAll)
        }
        // Named by the expression's own type (an object's first supertype), not the one the variable is declared with.
        val type = if (selected.substring != null) valueType(analysis, selected) else typeOf(analysis, expression)?.takeUnless { it.isUnit }
        if (type != null) typeNames(analysis.resolved, type).forEach { out += byName(it, valid) }
        return out.toList().ifEmpty { listOf(byName("value", valid)) }
    }

    private fun byArgument(analysis: Analysis, expression: KtExpression, valid: (String) -> Boolean): String? {
        var outer: PsiElement = expression
        while (outer.parent is KtParenthesizedExpression) outer = outer.parent
        val argument = outer.parent as? KtValueArgument ?: return null
        val call = argument.getParentOfType<KtCallElement>(true) ?: return null
        // A JDK method's names are its source's: those read from a class file are its compiler's (`p0`), which name nothing.
        val name = analysis.parameterName(call, argument)?.takeUnless { it.startsWith("<") } ?: return null
        return byIdentifier(name, valid)
    }

    /** The name a variable holding [expression] is first suggested (its name, its accessor's prefix cut, decapitalized), or null where it has none. */
    internal fun expressionName(expression: KtExpression): String? = simpleName(expression)?.let(::cutAccessorPrefix)?.decapitalizeSmart()?.takeIf(::isIdentifier)

    private fun simpleName(expression: KtExpression?): String? = when (val e = expression?.let { KtPsiUtil.safeDeparenthesize(it) }) {
        is KtSimpleNameExpression -> e.getReferencedName()
        is KtQualifiedExpression -> simpleName(e.selectorExpression)
        is KtCallExpression -> simpleName(e.calleeExpression)
        is KtPostfixExpression -> simpleName(e.baseExpression)
        else -> null
    }

    private val ACCESSOR_PREFIXES = listOf("get", "is", "set")

    internal fun isIdentifier(name: String) = name.isNotEmpty() && (name[0].isLetter() || name[0] == '_') && name.all { it.isLetterOrDigit() || it == '_' } && name !in KOTLIN_HARD_KEYWORDS

    private fun cutAccessorPrefix(name: String): String? {
        val unquoted = name.removeSurrounding("`")
        if (unquoted.isEmpty() || !(unquoted[0].isLetter() || unquoted[0] == '_') || !unquoted.all { it.isLetterOrDigit() || it == '_' }) return null
        for (prefix in ACCESSOR_PREFIXES) {
            if (unquoted.startsWith(prefix) && prefix.length < unquoted.length && unquoted[prefix.length].isUpperCase()) return unquoted.substring(prefix.length)
        }
        return unquoted
    }

    private fun camelNames(name: String, valid: (String) -> Boolean): List<String> {
        val s = cutAccessorPrefix(name) ?: return emptyList()
        val out = ArrayList<String>()
        var upperBefore = false
        for (i in s.indices) {
            val upper = s[i].isUpperCase()
            if (i == 0) byIdentifier(s, valid)?.let(out::add)
            else if (upper && !upperBefore) byIdentifier(s.substring(i), valid)?.let(out::add)
            upperBefore = upper
        }
        return out
    }

    /** `suggestNameByValidIdentifierName`: decapitalized, made free. */
    private fun byIdentifier(name: String, valid: (String) -> Boolean): String? {
        val lower = name.decapitalizeSmart()
        val corrected = when {
            isIdentifier(lower) -> lower
            lower == "class" -> "clazz"
            else -> return null
        }
        return byName(corrected, valid)
    }

    /** `suggestNameByName`: the name, or the name with the first number that makes it free. */
    internal fun byName(name: String, valid: (String) -> Boolean): String {
        if (valid(name)) return name
        var i = 1
        while (i <= 1000 && !valid(name + i)) i++
        return name + i
    }

    private val KOTLIN_HARD_KEYWORDS = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object",
        "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
    )

    /** `suggestTypeNames`: names a value of [type] is called by. */
    internal fun typeNames(resolved: KotlinAnalysis.Resolved, given: ConeKotlinType): List<String> {
        val text = KotlinTypeText(resolved)
        val type = lowerBound(text.approximate(given))
        val out = ArrayList<String>()
        fun register(chunks: List<String>) {
            val name = concat(chunks)
            if (name.isEmpty()) return
            if (name in KOTLIN_HARD_KEYWORDS) out += escape(name) else out += name
        }
        val classId = (type as? ConeClassLikeType)?.takeUnless { it is ConeErrorType }?.lookupTag?.classId
        PRIMITIVE_NAMES[classId]?.let { names -> names.drop(1).forEach { register(listOf(it)) }; return out }
        if (classId == StandardClassIds.String || classId == StandardClassIds.CharSequence) {
            listOf("string", "str", "s", "text").forEach { register(listOf(it)) }
            return out
        }
        if (classId != null && isFunctionType(classId)) {
            listOf("function", "fn", "f").forEach { register(listOf(it)) }
            return out
        }
        fun idOf(t: ConeKotlinType): ClassId = when (val l = lowerBound(t)) {
            is ConeErrorType -> ClassId.topLevel(org.jetbrains.kotlin.name.FqName("Value"))
            is ConeClassLikeType -> l.lookupTag.classId
            is ConeTypeParameterType -> ClassId.topLevel(org.jetbrains.kotlin.name.FqName(l.lookupTag.name.asString()))
            else -> ClassId.topLevel(org.jetbrains.kotlin.name.FqName("Value"))
        }
        val element = iterableElement(resolved, type)?.let { lowerBound(text.approximate(it)) }
            ?.takeUnless { (it as? ConeClassLikeType)?.lookupTag?.classId == StandardClassIds.Any }
        if (element != null) {
            classNames(idOf(element)).forEach { register(listOf(pluralize(it))) }
            return out
        }
        val id = idOf(type)
        if (!id.isLocal && !id.isNestedClass) {
            PRIMITIVE_ARRAYS[id]?.let { register(listOf(pluralize(it))); return out }
            SPECIAL_NAMES[id.asFqNameString()]?.let { names -> names.forEach { register(listOf(it)) }; return out }
        }
        classNames(id).forEach { register(listOf(it)) }
        return out
    }

    internal fun escape(name: String): String = when (name) {
        "class" -> "klass"
        "fun" -> "function"
        "null" -> "nothing"
        "this" -> "self"
        "package" -> "pkg"
        else -> "`$name`"
    }

    private fun isFunctionType(id: ClassId): Boolean {
        val pkg = id.packageFqName.asString()
        val name = id.shortClassName.asString()
        return (pkg == "kotlin" || pkg == "kotlin.coroutines") && Regex("(Suspend)?Function[0-9]+").matches(name)
    }

    /** `suggestClassNames`: `Foo.BarBaz` gives Baz, BarBaz, FooBarBaz (Value where none). */
    private fun classNames(id: ClassId): List<String> {
        val out = ArrayList<String>()
        fun chunks(chunks: List<String>, whole: Boolean) {
            for (start in chunks.indices.reversed()) if (start > 0 || whole) out += concat(chunks.subList(start, chunks.size))
        }
        val short = id.shortClassName.asString()
        if (isJavaIdentifier(short)) chunks(nameToWords(short), false)
        chunks(id.relativeClassName.pathSegments().map { it.asString() }, true)
        return out.filter { it.isNotEmpty() }.ifEmpty { listOf("value") }
    }

    private fun isJavaIdentifier(s: String) = s.isNotEmpty() && Character.isJavaIdentifierStart(s[0]) && s.all { Character.isJavaIdentifierPart(it) }

    /** Camel case joined, Companion and non-names left out. */
    private fun concat(names: List<String>): String {
        val out = StringBuilder()
        for (name in names) {
            if (name == "Companion" || !isJavaIdentifier(name)) continue
            out.append(if (out.isEmpty()) name.replaceFirstChar { it.lowercaseChar() }.let { decapitalizeAscii(name) } else name.replaceFirstChar { it.uppercaseChar() })
        }
        return out.toString()
    }

    private fun decapitalizeAscii(name: String): String = if (name.isNotEmpty() && name[0] in 'A'..'Z') name[0].lowercaseChar() + name.substring(1) else name

    /** `NameUtilCore.nameToWords`: a camel-case name's words (`URLConnection` gives URL, Connection). */
    private fun nameToWords(name: String): List<String> {
        val words = ArrayList<String>()
        var i = 0
        while (i < name.length) {
            val start = i
            val c = name[i]
            when {
                c.isUpperCase() -> {
                    i++
                    if (i < name.length && name[i].isUpperCase()) {
                        while (i < name.length && name[i].isUpperCase()) i++
                        if (i < name.length && name[i].isLowerCase()) i--
                    } else while (i < name.length && name[i].isLowerCase()) i++
                }
                c.isLowerCase() -> while (i < name.length && name[i].isLowerCase()) i++
                c.isDigit() -> while (i < name.length && name[i].isDigit()) i++
                else -> i++
            }
            words += name.substring(start, i)
        }
        return words
    }

    /** `Strings.pluralize`, English: box gives boxes, city cities, user users. */
    /** A word's plural as IntelliJ's names make it (`StringUtil.pluralize`: its rules and irregular words, "person" → "people"). */
    private fun pluralize(word: String): String = org.jetbrains.kotlin.com.intellij.openapi.util.text.StringUtil.pluralize(word)

    private val PRIMITIVE_NAMES = mapOf(
        StandardClassIds.Boolean to listOf("boolean", "bool", "b"),
        StandardClassIds.Char to listOf("char", "ch", "c"),
        StandardClassIds.Byte to listOf("byte", "b"), StandardClassIds.UByte to listOf("byte", "b"),
        StandardClassIds.Short to listOf("short", "sh", "s"), StandardClassIds.UShort to listOf("short", "sh", "s"),
        StandardClassIds.Int to listOf("int", "i", "n"), StandardClassIds.UInt to listOf("int", "i", "n"),
        StandardClassIds.Long to listOf("long", "lng", "l"), StandardClassIds.ULong to listOf("long", "lng", "l"),
        StandardClassIds.Float to listOf("float", "f"),
        StandardClassIds.Double to listOf("double", "d"),
    )

    /** A primitive array's element, as its names are made: `IntArray` → "int". */
    private val PRIMITIVE_ARRAYS: Map<ClassId, String> = StandardClassIds.elementTypeByPrimitiveArrayType.mapValues { it.value.shortClassName.asString().lowercase() }

    private val SPECIAL_NAMES = mapOf(
        "kotlin.reflect.KCallable" to listOf("callable", "declaration"),
        "kotlin.reflect.KClass" to listOf("klass", "declaration"),
        "java.lang.Class" to listOf("klass", "declaration"),
    ) + listOf("KProperty", "KProperty0", "KProperty1", "KProperty2", "KMutableProperty", "KMutableProperty0", "KMutableProperty1", "KMutableProperty2")
        .associate { "kotlin.reflect.$it" to listOf("property", "declaration") }

    private val ITERABLE_LIKE = setOf(StandardClassIds.Iterable, StandardClassIds.Array)

    /** The element type of an Iterable or Array [type] is or extends. */
    private fun iterableElement(resolved: KotlinAnalysis.Resolved, type: ConeKotlinType): ConeKotlinType? {
        val classType = lowerBound(type) as? ConeClassLikeType ?: return null
        if (classType.lookupTag.classId in ITERABLE_LIKE) return classType.typeArguments.singleOrNull()?.let { (it as? ConeKotlinType) ?: (it as? org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection)?.type }
        val symbol = classType.lookupTag.toRegularClassSymbol(resolved.session) ?: return null
        val map = HashMap<FirTypeParameterSymbol, ConeKotlinType>()
        symbol.fir.typeParameters.zip(classType.typeArguments).forEach { (parameter, argument) ->
            val t = (argument as? ConeKotlinType) ?: (argument as? org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection)?.type
            if (t != null) map[parameter.symbol] = t
        }
        val substitutor = substitutorByMap(map, resolved.session)
        // Each supertype in terms of the class's own type parameters, which the type's arguments then fill.
        for (supertype in lookupSuperTypes(symbol.fir, lookupInterfaces = true, deep = true, useSiteSession = resolved.session, substituteTypes = true)) {
            if (supertype.lookupTag.classId in ITERABLE_LIKE) {
                val argument = supertype.typeArguments.singleOrNull() ?: return null
                val t = (argument as? ConeKotlinType) ?: (argument as? org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection)?.type ?: return null
                return substitutor.substituteOrSelf(t)
            }
        }
        return null
    }

    /** `suggestDestructuringNames`: names for each value a destructuring declaration takes apart, where there are two or more. */
    private fun destructuringNames(analysis: Analysis, selected: Occurrence, container: KtElement, occurrences: List<Occurrence>): List<String>? {
        if (selected.substring != null) return null
        val resolved = analysis.resolved
        val type = analysis.typeOf(selected.expression)?.let(::lowerBound) as? ConeClassLikeType ?: return null
        if (type is ConeErrorType) return null
        val id = type.lookupTag.classId
        if (id == StandardClassIds.Array || id in PRIMITIVE_ARRAYS) return null
        val symbol = type.lookupTag.toRegularClassSymbol(resolved.session) ?: return null
        val parameters = if (symbol.fir.status.isData) {
            symbol.primaryConstructorIfAny(resolved.session)?.valueParameterSymbols?.map { it.name.asString() }.orEmpty()
        } else emptyList()
        val components = componentFunctions(resolved, selected.expression, type)
        val applicable = ArrayList<FirNamedFunctionSymbol>()
        var i = parameters.size + 1
        while (true) {
            applicable += components.firstOrNull { it.name.asString() == "component$i" } ?: break
            i++
        }
        if (parameters.size + applicable.size <= 1) return null
        // Names valid where the declaration goes, none used twice.
        val anchor = anchorFor(container, listOf(selected), selected.physical) ?: return null
        val validator = Validator(resolved, anchor)
        val names = ArrayList<String>()
        for (p in parameters) names += byName(p, validator::valid).also { validator.taken += it }
        for (component in applicable) {
            val typeNames = typeNames(resolved, component.resolvedReturnType).map { byName(it, validator::valid).also { n -> validator.taken += n } }
            val componentName = byName(component.name.asString(), validator::valid).also { validator.taken += it }
            names += typeNames.firstOrNull() ?: componentName
        }
        return names
    }

    /** The `componentN` operator extensions in scope whose receiver is [type] exactly. */
    private fun componentFunctions(resolved: KotlinAnalysis.Resolved, at: KtExpression, type: ConeKotlinType): List<FirNamedFunctionSymbol> {
        val out = ArrayList<FirNamedFunctionSymbol>()
        val session = resolved.session
        fun consider(symbol: FirNamedFunctionSymbol) {
            if (!symbol.name.asString().startsWith("component") || !symbol.fir.isOperator || symbol.valueParameterSymbols.isNotEmpty()) return
            val receiver = symbol.resolvedReceiverType ?: return
            if (AbstractTypeChecker.equalTypes(session.typeContext, receiver, type)) out += symbol
        }
        // The file's and its package's top-level extensions, and those of the classes round it.
        val provider = session.symbolProvider
        val names = provider.symbolNamesProvider.getTopLevelCallableNamesInPackage(resolved.file.packageFqName).orEmpty()
        for (name in names) if (name.asString().startsWith("component")) {
            provider.getTopLevelFunctionSymbols(resolved.file.packageFqName, name).forEach(::consider)
        }
        for (klass in at.parents.filterIsInstance<KtClassOrObject>()) {
            val symbol = resolved.declarations[klass]?.firstOrNull { it is FirClassSymbol<*> } as? FirClassSymbol<*> ?: continue
            val scope = symbol.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS)
            for (name in scope.getCallableNames()) if (name.asString().startsWith("component")) scope.processFunctionsByName(name) { (it as? FirNamedFunctionSymbol)?.let(::consider) }
        }
        return out.distinct()
    }

    // --- The text it makes ----------------------------------------------------------------------------------------

    /** `calculateAnchorForExpressions`: the statement of [container] the declaration goes before. */
    private fun anchorFor(container: PsiElement, occurrences: List<Occurrence>, commonParent: PsiElement): KtElement? {
        if (commonParent !== container) return commonParent.parentsWithSelf.firstOrNull { it.parent === container } as? KtElement
        val start = occurrences.minOf { it.physical.textRange.startOffset }
        var child = container.lastChild
        while (child != null) {
            if (child.textRange.contains(start)) return child as? KtElement
            child = child.prevSibling
        }
        return null
    }

    /**
     * Where [all] (occurrences in the place [target] stands for) are declared from: the element round them all, the
     * block that holds the declaration, and whether the first is replaced by the variable (its value used) rather than
     * taken into the declaration (a statement whose value nothing reads).
     */
    private fun placement(analysis: Analysis, target: KtElement, all: List<Occurrence>): Triple<PsiElement, KtElement, Boolean>? {
        val commonParent = PsiTreeUtil.findCommonParent(all.map { it.physical }) ?: return null
        var commonContainer: KtElement = commonParent as? KtFile ?: containerOf(commonParent as? KtElement ?: commonParent.getParentOfType<KtElement>(true) ?: return null) ?: return null
        if (commonContainer !== target && PsiTreeUtil.isAncestor(target, commonContainer, true)) commonContainer = target
        val replaceFirst = all.first().let { first -> first.substring != null || shouldReplace(analysis, first.expression, commonContainer) }
        return Triple(commonParent, commonContainer, replaceFirst)
    }

    /**
     * Introduces [target] as a variable in [scope] (one of its scopes), named [name] (or the first name suggested),
     * replacing every occurrence there or, without [Options.all], the selected one alone; null where it cannot.
     * Types and type arguments the analysis of the text made shows it needs are added by [completed].
     */
    fun introduce(resolved: KotlinAnalysis.Resolved, target: Target, scope: Scope, options: Options = Options(), name: String? = null): Introduced? {
        val analysis = Analysis(resolved)
        val selected = target.selected
        val all = if (options.all) scope.found else listOf(scope.found.firstOrNull { it.range == selected.range } ?: selected)
        val (commonParent, commonContainer, replaceFirst) = placement(analysis, scope.target, all) ?: return null
        val anchor = anchorFor(commonContainer, all, commonParent) ?: return null
        val destructuring = scope.destructuring?.takeIf { options.destructure && !(replaceFirst || all.size > 1) }
        val validator = Validator(resolved, anchor)
        val suggestions = destructuring ?: suggestNames(analysis, selected, validator::valid)
        val names = destructuring ?: listOf(name ?: suggestions.first())
        val writer = Writer(resolved, analysis, selected, names, options.isVar, options.explicitType && destructuring == null, destructuring != null)
        val made = writer.write(commonContainer, commonParent, anchor, all, replaceFirst) ?: return null
        return Introduced(made.change, made.declared, made.uses, made.caret, made.names, suggestions)
    }

    /** `shouldReplaceOccurrence`: an occurrence that is a statement of the block itself, its value unused, is taken into the declaration. */
    private fun shouldReplace(analysis: Analysis, e: KtExpression, container: PsiElement): Boolean {
        val effectiveParent = (e.parent as? KtScriptInitializer)?.parent ?: e.parent
        return container !== effectiveParent || analysis.isUsed(e)
    }

    /** Writes the declaration and the occurrences' replacements as edits of the analysed text, laid out as IntelliJ's formatter lays them. */
    private class Writer(
        val resolved: KotlinAnalysis.Resolved, val analysis: Analysis, val selected: Occurrence, val names: List<String>,
        val isVar: Boolean, explicitType: Boolean, val destructuring: Boolean,
    ) {
        val text: String = resolved.file.text
        val name = names.first()
        val typeText = KotlinTypeText(resolved)
        // Written out, as the code names it: the imports it needs are added with the declaration (`shortenReferences`).
        val type: String? = if (explicitType) valueType(analysis, selected)?.let { typeText.render(typeText.approximate(it)) } else null

        /** Where each name the change writes ends up, as offsets into the analysed text with what the edits put there. */
        private val nameMarks = ArrayList<Pair<KotlinEdit, IntRange>>()
        private var declarationMark: Pair<KotlinEdit, IntRange>? = null

        fun write(container: KtElement, commonParent: PsiElement, anchorIn: KtElement, all: List<Occurrence>, replaceFirst: Boolean): Introduced? {
            if (container is KtDeclarationWithBody) return blockBody(container, all, replaceFirst)
            val needBraces = container !is KtBlockExpression && container !is KtClassBody && container !is KtFile
            val edits = ArrayList<KotlinEdit>()
            if (!needBraces) {
                var placed = false
                for ((index, occurrence) in all.withIndex()) {
                    if (index == 0 && !replaceFirst) {
                        val physical = occurrence.physical
                        if (physical === anchorIn || physical.parentsWithSelf.firstOrNull { it.parent === container } === anchorIn && physical.textRange == anchorIn.textRange) {
                            // The declaration takes the statement's place.
                            val declaration = declaration(container, anchorIn)
                            val edit = KotlinEdit(anchorIn.textRange.startOffset, anchorIn.textRange.endOffset, declaration.first)
                            edits += edit
                            declarationMark = edit to declaration.second
                            placed = true
                        } else edits += deletion(physical)
                    } else edits += replacement(occurrence, container)
                }
                if (!placed) edits += insertion(container, anchorIn)
            } else edits += braced(container, anchorIn, all, replaceFirst)
            return finish(edits)
        }

        /** The declaration's text, laid out for [container] before [anchor], and where its first name is in it. */
        fun declaration(container: PsiElement, anchor: PsiElement?): Pair<String, IntRange> {
            val initializer = initializer(container)
            val (head, nameAt) = declarationHead()
            return "$head = $initializer" to nameAt
        }

        /** `val name: Type` (or `var`, or a destructuring), and where its first name is in it. */
        private fun declarationHead(): Pair<String, IntRange> {
            val keyword = if (isVar) "var" else "val"
            val head = if (destructuring) "$keyword (${names.joinToString(", ")})" else "$keyword $name" + (type?.let { ": $it" } ?: "")
            val at = keyword.length + if (destructuring) 2 else 1
            return head to (at until at + name.length)
        }

        /** The expression as the declaration's initializer, parenthesized where a line break before an operator would end it, its further lines laid out at [container]'s indent. */
        private fun initializer(container: PsiElement): String {
            val sub = selected.substring
            if (sub != null) return sub.asCode
            val expression = (selected.expression as? KtParenthesizedExpression)?.expression ?: selected.expression
            val indent = childIndent(container)
            if (mustBeParenthesized(expression)) {
                // Continuation lines, as the formatter indents a binary expression's: eight in from the declaration.
                val lines = expression.text.split('\n')
                return "(" + lines.first() + lines.drop(1).joinToString("") { "\n" + indent + "        " + it.trimStart() } + ")"
            }
            return shifted(expression, indent.length - indentOf(expression).length, spacing(expression))
        }


        /** The indent a statement of [container] has, as the formatter gives it: one in from the line its brace is on. */
        fun childIndent(container: PsiElement): String = when (container) {
            is KtFile -> ""
            is KtBlockExpression -> {
                val brace = container.lBrace ?: (container.parent as? KtFunctionLiteral)?.lBrace
                if (brace == null) "" else indentOf(brace) + "    "
            }
            is KtClassBody -> indentOf(container.lBrace ?: container) + "    "
            else -> indentOf(container) + "    "
        }

        /** The declaration put before [anchor] in [container], on a line of its own. */
        private fun insertion(container: PsiElement, anchor: PsiElement): KotlinEdit {
            val (declaration, nameAt) = declaration(container, anchor)
            val indent = childIndent(container)
            val start = anchor.textRange.startOffset
            val lineStart = text.lastIndexOf('\n', start - 1) + 1
            val firstOnLine = text.substring(lineStart, start).isBlank()
            // A class gets a blank line round it, as the formatter's minimum.
            val classAfter = anchor is KtClassOrObject && (container is KtFile || container is KtClassBody)
            val prev = anchor.getPrevSiblingIgnoringWhitespaceAndComments(false)
            val gapBefore = prev is KtClassOrObject && (container is KtFile || container is KtClassBody) &&
                text.substring(prev.textRange.endOffset, if (firstOnLine) lineStart else start).count { it == '\n' } < 2
            val between = if (classAfter) "\n\n" else "\n"
            val edit = if (firstOnLine) {
                val before = if (gapBefore) "\n" else ""
                KotlinEdit(lineStart, start, before + indent + declaration + between + indent).also { declarationMark = it to (before.length + indent.length + nameAt.first until before.length + indent.length + nameAt.last + 1) }
            } else {
                KotlinEdit(start, start, declaration + between + indent).also { declarationMark = it to nameAt }
            }
            return edit
        }

        /** An occurrence that is a statement of no use, taken away. */
        private fun deletion(physical: PsiElement): KotlinEdit {
            var start = physical.textRange.startOffset
            val end = physical.textRange.endOffset
            val lineStart = text.lastIndexOf('\n', start - 1) + 1
            if (text.substring(lineStart, start).isBlank() && lineStart > 0) start = lineStart - 1
            return KotlinEdit(start, end, "")
        }

        /** The name in [occurrence]'s place (`replaceExpression`): a lambda after the parentheses goes in them, a string's part becomes `${name}`. */
        fun replacement(occurrence: Occurrence, container: PsiElement?): KotlinEdit {
            val sub = occurrence.substring
            if (sub != null) {
                val prefix = sub.template.interpolationPrefix?.text ?: "$"
                val after = text.getOrNull(sub.contentEnd)
                val braces = after != null && (after.isLetterOrDigit() || after == '_')
                val inserted = if (braces) "$prefix{$name}" else "$prefix$name"
                val at = prefix.length + if (braces) 1 else 0
                return KotlinEdit(sub.contentStart, sub.contentEnd, inserted).also { nameMarks += it to (at until at + name.length) }
            }
            val physical = occurrence.expression
            var lambdaArgument: PsiElement? = physical.parent
            while (lambdaArgument is KtLabeledExpression) lambdaArgument = lambdaArgument.parent
            if (lambdaArgument is KtLambdaArgument) {
                val call = lambdaArgument.parent as KtCallExpression
                val named = call.valueArguments.any { it !== lambdaArgument && it.isNamed() }
                val argumentName = if (named) analysis.stableNameFor(lambdaArgument) else null
                val argument = (argumentName?.let { "$it = " } ?: "") + name
                val list = call.valueArgumentList
                val end = lambdaArgument.textRange.endOffset
                return if (list != null) {
                    val rpar = list.rightParenthesis ?: list
                    val comma = if (list.arguments.isNotEmpty()) ", " else ""
                    val start = rpar.textRange.startOffset
                    KotlinEdit(start, end, "$comma$argument)").also { nameMarks += it to (comma.length + argument.length - name.length until comma.length + argument.length) }
                } else {
                    var start = lambdaArgument.textRange.startOffset
                    while (start > 0 && text[start - 1].isWhitespace() && text[start - 1] != '\n') start--
                    KotlinEdit(start, end, "($argument)").also { nameMarks += it to (1 + argument.length - name.length until 1 + argument.length) }
                }
            }
            // `${x}` becomes `$name` where the name can stand alone.
            val entry = physical.parent as? KtBlockStringTemplateEntry
            if (entry != null && KtPsiUtil.safeDeparenthesize(entry.expression ?: physical) === KtPsiUtil.safeDeparenthesize(physical)) {
                val after = text.getOrNull(entry.textRange.endOffset)
                val prefix = entry.firstChild.text.removeSuffix("{")
                val braces = after != null && (after.isLetterOrDigit() || after == '_')
                val inserted = if (braces) "$prefix{$name}" else "$prefix$name"
                val at = prefix.length + if (braces) 1 else 0
                return KotlinEdit(entry.textRange.startOffset, entry.textRange.endOffset, inserted).also { nameMarks += it to (at until at + name.length) }
            }
            val start = physical.textRange.startOffset
            val end = physical.textRange.endOffset
            // Inside a lambda on one line, the formatter keeps a space after `{` and before `}`.
            val before = if (text.getOrNull(start - 1) == '{' && isLambdaBrace(start - 1)) " " else ""
            var afterText = if (text.getOrNull(end) == '}' && isLambdaBrace(end)) " " else ""
            var editEnd = end
            closingBreak(end, container)?.let { (to, inserted) -> editEnd = to; afterText = inserted }
            return KotlinEdit(start, editEnd, before + name + afterText).also { nameMarks += it to (before.length until before.length + name.length) }
        }

        private fun isLambdaBrace(at: Int): Boolean = resolved.file.findElementAt(at)?.parent is KtFunctionLiteral

        /**
         * Where a lambda's `}` follows the replaced occurrence on its line and the declaration goes into that lambda,
         * the formatter breaks the line before it (`lineBreakIfLineBreakInParent`): the end of the spaces and the break.
         */
        private fun closingBreak(end: Int, container: PsiElement?): Pair<Int, String>? {
            var i = end
            while (i < text.length && text[i] == ' ') i++
            if (text.getOrNull(i) != '}') return null
            val literal = resolved.file.findElementAt(i)?.parent as? KtFunctionLiteral ?: return null
            if (container !is KtBlockExpression || container.parent !== literal) return null
            val owner = literal.parent ?: return null
            return i to "\n" + indentOf(owner)
        }

        /** `{`, the declaration, what [anchor] was (its occurrences replaced) and `}` in [anchor]'s place, for a branch or body without braces. */
        private fun braced(container: KtElement, anchor: KtElement, all: List<Occurrence>, replaceFirst: Boolean): List<KotlinEdit> {
            val outer = indentOf(container.parentOfConstruct())
            val inner = "$outer    "
            val edits = ArrayList<KotlinEdit>()
            val (declaration, nameAt) = declaration(container, anchor)
            val have = replaceFirst || all.size > 1
            val anchorRange = anchor.textRange
            val blockEdit: KotlinEdit
            if (have) {
                val inside = ArrayList<KotlinEdit>()
                for ((index, occurrence) in all.withIndex()) {
                    if (index == 0 && !replaceFirst) continue
                    val edit = replacement(occurrence, container)
                    if (anchorRange.contains(TextRange(edit.start, edit.end))) inside += edit else edits += edit
                }
                val body = rewritten(anchor, inside, inner.length - indentOf(anchor).length)
                val prefix = "{\n$inner"
                blockEdit = KotlinEdit(anchorRange.startOffset, anchorRange.endOffset, "$prefix$declaration\n$inner${body.first}\n$outer}")
                declarationMark = blockEdit to (prefix.length + nameAt.first until prefix.length + nameAt.last + 1)
                // The names written inside, where they are in the block's text.
                val base = prefix.length + declaration.length + 1 + inner.length
                for ((edit, at) in body.second) nameMarks += blockEdit to (base + at.first until base + at.last + 1)
                nameMarks.removeAll { (edit, _) -> edit in inside }
            } else {
                val end = container.textRange.endOffset
                val rest = text.substring(anchorRange.endOffset, end)
                val prefix = "{\n$inner"
                blockEdit = KotlinEdit(anchorRange.startOffset, end, "$prefix$declaration$rest\n$outer}")
                declarationMark = blockEdit to (prefix.length + nameAt.first until prefix.length + nameAt.last + 1)
            }
            edits += blockEdit
            // `}` and `else` on one line.
            if (container is KtContainerNode && container.parent is KtIfExpression) {
                val next = container.nextSibling
                if (next is PsiWhiteSpace && next.nextSibling?.node?.elementType == KtTokens.ELSE_KEYWORD) edits += KotlinEdit(next.textRange.startOffset, next.textRange.endOffset, " ")
            }
            return edits
        }

        /** The construct whose line a branch's braces are laid out from: the `if`, the loop, the `when` entry. */
        private fun KtElement.parentOfConstruct(): PsiElement = when (this) {
            is KtWhenEntry -> this
            is KtContainerNode -> parent
            else -> this
        }

        /**
         * [element]'s text with [inside] (edits within it) applied and its further lines moved [by] columns, with where
         * each name those edits wrote is in it.
         */
        fun rewritten(element: PsiElement, inside: List<KotlinEdit>, by: Int): Pair<String, List<Pair<KotlinEdit, IntRange>>> {
            val start = element.textRange.startOffset
            val end = element.textRange.endOffset
            val out = StringBuilder()
            val marks = ArrayList<Pair<KotlinEdit, IntRange>>()
            var at = start
            for (edit in inside.sortedBy { it.start }) {
                appendMoved(out, at, edit.start, by)
                val name = nameMarks.firstOrNull { it.first === edit }?.second
                if (name != null) marks += edit to (out.length + name.first until out.length + name.last + 1)
                out.append(edit.text.replace("\n", "\n" + " ".repeat(maxOf(0, by))))
                at = edit.end
            }
            appendMoved(out, at, end, by)
            return out.toString() to marks
        }

        /** [text] from [from] to [to], each line after a break moved [by] columns (out as far as it has spaces), a string's lines kept. */
        private fun appendMoved(out: StringBuilder, from: Int, to: Int, by: Int) {
            var i = from
            while (i < to) {
                val c = text[i]
                out.append(c)
                i++
                if (c == '\n' && resolved.file.findElementAt(i - 1)?.parent !is KtLiteralStringTemplateEntry) {
                    if (by > 0) out.append(" ".repeat(by))
                    else { var cut = 0; while (cut < -by && i < to && text[i] == ' ') { i++; cut++ } }
                }
            }
        }

        /** `convertToBlockBodyAndSpecifyReturnTypeByAnalyze`, then the declaration in the block it makes. */
        private fun blockBody(declaration: KtDeclarationWithBody, all: List<Occurrence>, replaceFirst: Boolean): Introduced? {
            val body = declaration.bodyExpression ?: return null
            val equals = declaration.equalsToken ?: return null
            val function = declaration as? KtNamedFunction ?: (declaration as? KtFunction)
            val accessor = declaration as? KtPropertyAccessor
            val edits = ArrayList<KotlinEdit>()
            val returnType = (resolved.declarations[declaration]?.firstOrNull { it is FirFunctionSymbol<*> } as? FirFunctionSymbol<*>)?.resolvedReturnType
            val unit = returnType?.isUnit == true
            val nothing = returnType?.let { it is ConeClassLikeType && it.lookupTag.classId == StandardClassIds.Nothing && !it.isMarkedNullable } == true
            var typeWritten = ""
            if (function != null && !function.hasDeclaredReturnType() && !unit && returnType != null) typeWritten = ": " + renderReturn(returnType)
            val returns = if (function != null) !unit && !nothing else accessor?.isGetter == true
            val outer = indentOf(declaration)
            val inner = "$outer    "
            val inside = ArrayList<KotlinEdit>()
            var statementTaken = false
            for ((index, occurrence) in all.withIndex()) {
                if (index == 0 && !replaceFirst) {
                    if (occurrence.physical === body) statementTaken = true else inside += deletion(occurrence.physical)
                } else inside += replacement(occurrence, null)
            }
            // Laid out as a statement of the new block.
            val (declarationHead, nameAt) = declarationHead()
            val declarationText = "$declarationHead = " + initializerFor(inner, body)
            val start = equals.prevSibling?.let { if (it is PsiWhiteSpace) it.textRange.startOffset else equals.textRange.startOffset } ?: equals.textRange.startOffset
            val head = "$typeWritten {\n$inner"
            val (bodyText, marks) = rewritten(body, inside, inner.length - indentOf(body).length)
            val statement = if (statementTaken) "" else "\n$inner" + (if (returns) "return " else "") + bodyText
            val whole = KotlinEdit(start, body.textRange.endOffset, "$head$declarationText$statement\n$outer}")
            declarationMark = whole to (head.length + nameAt.first until head.length + nameAt.last + 1)
            val base = head.length + declarationText.length + 1 + inner.length + (if (returns) "return ".length else 0)
            for ((_, at) in marks) nameMarks += whole to (base + at.first until base + at.last + 1)
            nameMarks.removeAll { (edit, _) -> edit in inside }
            edits += whole
            return finish(edits)
        }

        private fun initializerFor(indent: String, body: PsiElement): String {
            val sub = selected.substring
            if (sub != null) return sub.asCode
            val expression = (selected.expression as? KtParenthesizedExpression)?.expression ?: selected.expression
            if (mustBeParenthesized(expression)) {
                val lines = expression.text.split('\n')
                return "(" + lines.first() + lines.drop(1).joinToString("") { "\n" + indent + "        " + it.trimStart() } + ")"
            }
            return shifted(expression, indent.length - indentOf(expression).length, spacing(expression))
        }

        private fun renderReturn(type: ConeKotlinType): String {
            if (type is ConeErrorType) {
                val diagnostic = type.diagnostic
                if (diagnostic is org.jetbrains.kotlin.fir.resolve.diagnostics.ConeUnresolvedTypeQualifierError) return diagnostic.qualifiers.joinToString(".") { it.name.asString() }
                if (diagnostic is org.jetbrains.kotlin.fir.resolve.diagnostics.ConeUnresolvedNameError) return diagnostic.name.asString()
            }
            return typeText.render(typeText.approximate(type))
        }

        /** The edits, sorted, with where the names they wrote end up in the text made. */
        private fun finish(raw: List<KotlinEdit>): Introduced {
            val edits = (raw + importEdits(resolved.file, typeText.imports)).sortedBy { it.start }
            val placed = HashMap<KotlinEdit, Int>()
            var shift = 0
            for (edit in edits) {
                placed[edit] = edit.start + shift
                shift += edit.text.length - (edit.end - edit.start)
            }
            fun where(mark: Pair<KotlinEdit, IntRange>): IntRange {
                val at = placed.getValue(mark.first)
                return at + mark.second.first until at + mark.second.last + 1
            }
            val declared = declarationMark?.let(::where) ?: (0 until 0)
            val uses = nameMarks.map(::where).sortedBy { it.first }
            return Introduced(KotlinChange(edits), declared, uses, declared.first, names)
        }
    }

    // --- After the text is made -------------------------------------------------------------------------------

    /**
     * What [introduced] needs once the text it made is analysed ([after]): `analyzeDeclarationAndSpecifyTypeIfNeeded`
     * writes the type where the value's would not be inferred alone (a lambda, an object of two supertypes), and the
     * type arguments of a call whose would not (`listOf<Int>()`); the same where nothing is needed.
     */
    fun completed(before: KotlinAnalysis.Resolved, target: Target, introduced: Introduced, after: KotlinAnalysis.Resolved, options: Options = Options()): Introduced {
        if (introduced.declared.isEmpty() || options.explicitType) return introduced
        val selected = target.selected
        val analysis = Analysis(before)
        val expected = renderedType(analysis, selected) ?: return introduced
        val property = after.file.findElementAt(introduced.declared.first)?.getParentOfType<KtProperty>(false) ?: return introduced
        if (property.typeReference != null) return introduced
        val initializer = property.initializer ?: return introduced
        val afterAnalysis = Analysis(after)
        val text = KotlinTypeText(after)
        val propertyType = afterAnalysis.declaredType(property)
        // Read as the expression's is (a platform type by its lower bound).
        val rendered = propertyType?.takeIf { it !is ConeErrorType }?.let { text.render(text.approximate(lowerBound(it))) }
        val ambiguous = initializer is KtObjectLiteralExpression && after.diagnostics.any { it.name == "AMBIGUOUS_ANONYMOUS_TYPE_INFERRED" && it.ranges.any { r -> property.textRange.contains(r) } }
        val madeText = KotlinChanges.apply(before.file.text, introduced.change)
        if (ambiguous || (rendered != expected && initializer is KtLambdaExpression)) {
            // `val name: Type = ...`, the type written as the code names it (imports added).
            val beforeText = KotlinTypeText(before)
            val type = valueType(analysis, selected) ?: return introduced
            val written = beforeText.render(beforeText.approximate(type))
            val nameEnd = property.nameIdentifier?.textRange?.endOffset ?: return introduced
            val extra = listOf(KotlinEdit(nameEnd, nameEnd, ": $written")) + importEdits(after.file, beforeText.imports)
            return reapplied(madeText, introduced, extra)
        }
        if (rendered == expected) return introduced
        // Type arguments the call has from what it was given to, written where it no longer has them.
        val call = callOf(selected.expression) ?: return introduced
        if (call.typeArgumentList != null) return introduced
        val fir = before.callExpressions[call] ?: return introduced
        val arguments = fir.typeArguments.map { (it as? org.jetbrains.kotlin.fir.types.FirTypeProjectionWithVariance)?.typeRef?.coneType ?: return introduced }
        if (arguments.isEmpty() || arguments.any { it is ConeErrorType }) return introduced
        val beforeText = KotlinTypeText(before)
        val written = arguments.joinToString(", ", "<", ">") { beforeText.render(beforeText.approximate(lowerBound(it))) }
        val newCall = callOf(initializer) ?: return introduced
        val calleeEnd = newCall.calleeExpression?.textRange?.endOffset ?: return introduced
        val extra = listOf(KotlinEdit(calleeEnd, calleeEnd, written)) + importEdits(after.file, beforeText.imports)
        return reapplied(madeText, introduced, extra)
    }

    /** `getPossiblyQualifiedCallExpression`. */
    private fun callOf(e: KtExpression): KtCallExpression? = when (val d = KtPsiUtil.safeDeparenthesize(e)) {
        is KtCallExpression -> d
        is KtQualifiedExpression -> d.selectorExpression as? KtCallExpression
        else -> null
    }

    /** [introduced] with [extra] edits of the text it made folded in: one change of the original text still. */
    private fun reapplied(made: String, introduced: Introduced, extra: List<KotlinEdit>): Introduced {
        // The original's edits stay; the extra ones, of the made text, map back where they fall in an edit's text or between edits.
        val edits = introduced.change.edits.sortedBy { it.start }.map { KotlinEdit(it.start, it.end, it.text) }.toMutableList()
        fun shiftOf(offset: Int) = extra.filter { it.start < offset || it.start == offset && it.end > it.start }.sumOf { it.text.length - (it.end - it.start) }
        for (x in extra.sortedByDescending { it.start }) {
            var shift = 0
            var placed = false
            for ((i, edit) in edits.withIndex()) {
                val startMade = edit.start + shift
                val endMade = startMade + edit.text.length
                if (x.start >= startMade && x.end <= endMade) {
                    val local = x.start - startMade
                    edits[i] = KotlinEdit(edit.start, edit.end, edit.text.substring(0, local) + x.text + edit.text.substring(local + (x.end - x.start)))
                    placed = true
                    break
                }
                if (x.end <= startMade) {
                    edits.add(i, KotlinEdit(x.start - shift, x.end - shift, x.text))
                    placed = true
                    break
                }
                shift += edit.text.length - (edit.end - edit.start)
            }
            if (!placed) edits += KotlinEdit(x.start - shift, x.end - shift, x.text)
        }
        fun moved(r: IntRange): IntRange {
            val s = shiftOf(r.first)
            return r.first + s..r.last + s
        }
        return Introduced(KotlinChange(edits.sortedBy { it.start }), moved(introduced.declared), introduced.uses.map(::moved), moved(introduced.declared).first, introduced.names, introduced.suggestions)
    }
}
