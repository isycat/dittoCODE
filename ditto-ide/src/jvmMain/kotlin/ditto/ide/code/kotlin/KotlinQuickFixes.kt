package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinIntentions.Action
import ditto.ide.code.kotlin.KotlinIntentions.Analysis
import ditto.ide.code.kotlin.KotlinIntentions.Intention
import ditto.ide.code.kotlin.KotlinActionKind
import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtArrayAccessExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtDestructuringDeclaration
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtIsExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtOperationReferenceExpression
import org.jetbrains.kotlin.psi.KtPostfixExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPropertyDelegate
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTryExpression
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUnaryExpression
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.types.expressions.OperatorConventions
import toolkit.text.SourceText
import toolkit.text.loc

/**
 * The quick fixes for the commonest compiler errors and inspection findings (Alt+Enter on the marked code): an
 * unnecessary cast or `!!`, an unused variable, a `var` never assigned again, a member that hides one of its
 * supertype's without `override`, and an expression that is not the type its declaration says (cast it, or change the
 * declaration's type). Each is offered where the caret is in the range the finding marks, and is made of edits like the
 * rest of [KotlinIntentions].
 */
internal object KotlinQuickFixes {
    val ALL: List<Intention<*>> = listOf(
        AddImport, ImportConvention, UseKotlinsMath, RemoveUselessCast, RemoveUnnecessaryAssertion, RemoveUnusedVariable, ChangeToVal, AddOverride, CastToExpected, ChangeDeclaredType,
    )

    private fun Analysis.diagnostic(vararg names: String): List<TextRange> =
        resolved.diagnostics.filter { it.name in names }.flatMap { it.ranges }

    /** Whether the caret is in [range] (its ends in). */
    private fun Analysis.within(range: TextRange) = caret in range.startOffset..range.endOffset

    /** The edit that deletes [element]'s line, where it alone is on it, else [element] and the spaces after it. */
    private fun deleteStatement(element: PsiElement): KotlinEdit {
        val text = element.containingFile.text
        val start = element.textRange.startOffset
        var end = element.textRange.endOffset
        var from = start
        while (from > 0 && (text[from - 1] == ' ' || text[from - 1] == '\t')) from--
        val whole = from == 0 || text[from - 1] == '\n'
        var after = end
        while (after < text.length && (text[after] == ' ' || text[after] == '\t')) after++
        if (whole && (after == text.length || text[after] == '\n')) return KotlinEdit(from, if (after < text.length) after + 1 else after, "")
        end = after
        return KotlinEdit(start, end, "")
    }

    /** `useless cast`: the cast the compiler says changes nothing. */
    object RemoveUselessCast : Intention<KtBinaryExpressionWithTypeRHS>(KtBinaryExpressionWithTypeRHS::class.java) {
        override val family: SourceText = "Remove redundant cast"
        override val kind = KotlinActionKind.INSPECTION_FIX
        override fun byPsi(element: KtBinaryExpressionWithTypeRHS) = true

        override fun offer(analysis: Analysis, element: KtBinaryExpressionWithTypeRHS): Action? {
            analysis.diagnostic("USELESS_CAST").firstOrNull { element.textRange.contains(it) && analysis.within(it) } ?: return null
            return action(family.loc) { KotlinChange(listOf(KotlinEdit(element.textRange.startOffset, element.textRange.endOffset, element.left.text))) }
        }
    }

    /** A `!!` on what cannot be null. */
    object RemoveUnnecessaryAssertion : Intention<KtPostfixExpression>(KtPostfixExpression::class.java) {
        override val family: SourceText = "Remove unnecessary non-null assertion (!!)"
        override val kind = KotlinActionKind.INSPECTION_FIX
        override fun byPsi(element: KtPostfixExpression) = element.operationToken == KtTokens.EXCLEXCL

        override fun offer(analysis: Analysis, element: KtPostfixExpression): Action? {
            analysis.diagnostic("UNNECESSARY_NOT_NULL_ASSERTION").firstOrNull { element.operationReference.textRange.contains(it) && analysis.within(it) } ?: return null
            val operation = element.operationReference.textRange
            return action(family.loc) { KotlinChange(listOf(KotlinEdit(operation.startOffset, operation.endOffset, ""))) }
        }
    }

    /** What the variable's symbol is named by in the code: the references to it. */
    private fun references(analysis: Analysis, property: KtProperty): List<PsiElement> {
        val symbol = analysis.resolved.declarations[property]?.firstOrNull() ?: return emptyList()
        return analysis.resolved.references.filter { it.value === symbol }.keys.toList()
    }

    /** Whether running [e] may do something besides make its value: a call, an assignment, a `++`, a `!!`, an index, a `throw`. */
    private fun mayAct(e: KtExpression): Boolean = (listOf(e) + e.collectDescendantsOfType<KtExpression>()).any {
        it is KtCallExpression || it is KtUnaryExpression || it is KtArrayAccessExpression || it is KtThrowExpression ||
            (it is KtBinaryExpression && it.operationToken in KtTokens.ALL_ASSIGNMENTS)
    }

    /** A local variable nothing reads or writes. */
    object RemoveUnusedVariable : Intention<KtProperty>(KtProperty::class.java) {
        override val family: SourceText = "Remove variable"
        override val kind = KotlinActionKind.INSPECTION_FIX
        override fun byPsi(element: KtProperty) = element.isLocal && element.nameIdentifier != null && !element.hasDelegate()

        override fun offer(analysis: Analysis, element: KtProperty): Action? {
            if (!analysis.within(element.nameIdentifier!!.textRange)) return null
            if (references(analysis, element).isNotEmpty()) return null
            if (analysis.resolved.declarations[element].isNullOrEmpty()) return null
            val initializer = element.initializer
            val label = "Remove variable '${element.name}'"
            // What the initializer does stays, as a statement of its own. As IntelliJ names it, its family is its text.
            return Action(label, label, kind, {
                if (initializer != null && mayAct(initializer)) KotlinChange(listOf(KotlinEdit(element.textRange.startOffset, element.textRange.endOffset, initializer.text)))
                else KotlinChange(listOf(deleteStatement(element)))
            })
        }
    }

    /** A local `var` that is never assigned again. */
    object ChangeToVal : Intention<KtProperty>(KtProperty::class.java) {
        override val family: SourceText = "Change to 'val'"
        override val kind = KotlinActionKind.INSPECTION_FIX
        override fun byPsi(element: KtProperty) = element.isLocal && element.isVar && element.initializer != null && !element.hasDelegate()

        private fun assigns(reference: PsiElement): Boolean {
            val parent = reference.parent
            return (parent is KtBinaryExpression && parent.left === reference && parent.operationToken in KtTokens.ALL_ASSIGNMENTS) ||
                (parent is KtUnaryExpression && parent.baseExpression === reference && parent.operationToken in setOf(KtTokens.PLUSPLUS, KtTokens.MINUSMINUS))
        }

        override fun offer(analysis: Analysis, element: KtProperty): Action? {
            val keyword = element.valOrVarKeyword.textRange
            if (!analysis.within(keyword)) return null
            val used = references(analysis, element)
            if (used.isEmpty() || used.any(::assigns)) return null
            return action(family.loc) { KotlinChange(listOf(KotlinEdit(keyword.startOffset, keyword.endOffset, "val"))) }
        }
    }

    /** A member that hides its supertype's without saying `override`. */
    object AddOverride : Intention<KtCallableDeclaration>(KtCallableDeclaration::class.java) {
        override val family: SourceText = "Add 'override' modifier"
        override val kind = KotlinActionKind.ERROR_FIX
        override fun byPsi(element: KtCallableDeclaration) = element is KtNamedFunction || element is KtProperty

        override fun offer(analysis: Analysis, element: KtCallableDeclaration): Action? {
            val name = element.nameIdentifier?.textRange ?: return null
            analysis.diagnostic("VIRTUAL_MEMBER_HIDDEN").firstOrNull { name.contains(it) && analysis.within(it) } ?: return null
            return action(family.loc, KotlinIntentions.Priority.TOP) { KotlinChange(KotlinIntentions.addModifier(element, KtTokens.OVERRIDE_KEYWORD)) }
        }
    }

    /** The type reference an expression's value is meant to have, where the compiler found the value is not it. */
    private class Mismatch(val expected: KtTypeReference, val owner: KtCallableDeclaration, val actual: ConeKotlinType, val expectedType: ConeKotlinType)

    private fun mismatch(analysis: Analysis, element: PsiElement): Mismatch? {
        if (element !is KtExpression) return null
        val range = element.textRange
        val parent = element.parent
        // Since 2.3.20 the compiler puts an initializer's mismatch on the property's `=`, the value's on the value.
        val at = listOfNotNull(range, (parent as? KtProperty)?.takeIf { it.initializer === element }?.equalsToken?.textRange)
        val names = analysis.resolved.diagnostics.filter { it.name == "INITIALIZER_TYPE_MISMATCH" || it.name == "RETURN_TYPE_MISMATCH" }
        if (names.none { d -> d.ranges.any { it in at } } || !analysis.within(range)) return null
        val owner: KtCallableDeclaration = when {
            parent is KtProperty && parent.initializer === element -> parent
            parent is KtNamedFunction && parent.bodyExpression === element -> parent
            parent is KtReturnExpression && parent.returnedExpression === element -> parent.getParentOfFunction() ?: return null
            else -> return null
        }
        val typeReference = owner.typeReference ?: return null
        val expected = analysis.resolved.types[typeReference]?.takeIf { it !is ConeErrorType } ?: return null
        val actual = analysis.resolved.expressionTypes[element]?.takeIf { it !is ConeErrorType } ?: return null
        return Mismatch(typeReference, owner, actual, expected)
    }

    /** The function a `return` leaves, where that is a named one (a lambda's is not changed). */
    private fun KtReturnExpression.getParentOfFunction(): KtNamedFunction? {
        var up: PsiElement? = parent
        while (up != null) {
            if (up is org.jetbrains.kotlin.psi.KtFunctionLiteral) return null
            if (up is KtNamedFunction) return up.takeIf { it.hasDeclaredReturnType() }
            up = up.parent
        }
        return null
    }

    /** `x` where `x as T` says what the declaration asks, T being a type `x`'s own is a supertype of. */
    object CastToExpected : Intention<KtExpression>(KtExpression::class.java) {
        override val family: SourceText = "Cast expression"
        override val kind = KotlinActionKind.ERROR_FIX
        override fun byPsi(element: KtExpression) = true

        override fun offer(analysis: Analysis, element: KtExpression): Action? {
            val m = mismatch(analysis, element) ?: return null
            val types = analysis.resolved.session.typeContext
            if (!org.jetbrains.kotlin.types.AbstractTypeChecker.isSubtypeOf(types, m.expectedType, m.actual)) return null
            val wrapped = element is KtBinaryExpression || element is KtIsExpression || element is KtIfExpression || element is KtWhenExpression || element is KtTryExpression
            val expression = if (wrapped) "(${element.text})" else element.text
            return action("Cast expression '{expression}' to '{type}'".loc("expression" to element.text, "type" to m.expected.text)) {
                KotlinChange(listOf(KotlinEdit(element.textRange.startOffset, element.textRange.endOffset, "$expression as ${m.expected.text}")))
            }
        }
    }

    /** The declaration's type changed to the one its value has. */
    object ChangeDeclaredType : Intention<KtExpression>(KtExpression::class.java) {
        override val family: SourceText = "Change type"
        override val kind = KotlinActionKind.ERROR_FIX
        override fun byPsi(element: KtExpression) = true

        override fun offer(analysis: Analysis, element: KtExpression): Action? {
            val m = mismatch(analysis, element) ?: return null
            val text = KotlinTypeText(analysis.resolved)
            val written = text.render(text.approximate(m.actual))
            val name = m.owner.name ?: return null
            val label = if (m.owner is KtNamedFunction) "Change return type of enclosing function '$name' to '$written'" else "Change type of '$name' to '$written'"
            return action(label) {
                val range = m.expected.textRange
                KotlinChange(KotlinIntentions.importEdits(m.owner.containingKtFile, text.imports) + KotlinEdit(range.startOffset, range.endOffset, written))
            }
        }
    }

    /** The imports for [names], all from one place, that code at [element] could use: each of [found], of which one is chosen where there are several. */
    private fun Intention<*>.import(element: KtElement, found: List<List<FqName>>): Action? {
        fun import(names: List<FqName>) =
            action("Import '{name}'".loc("name" to names.joinToString("', '") { it.asString() }), KotlinIntentions.Priority.TOP) { KotlinChange(KotlinIntentions.importEdits(element.containingKtFile, names)) }
        return when (found.size) {
            0 -> null
            1 -> import(found.single())
            else -> Action("Import…".loc, family, kind, { error("choose one of its actions") }, KotlinIntentions.Priority.TOP, KotlinIntentions.Choice("Import".loc, found.map(::import)))
        }
    }

    /** What importing [name] may bring for [receivers], where the functions for them [fit]; not what the file sees and cannot use. */
    private fun Analysis.imports(name: String, wanted: KotlinImportIndex.Wanted, receivers: List<ConeKotlinType>, file: KtFile, fit: (FirCallableSymbol<*>) -> Boolean = { true }): List<FqName> {
        val seen = file.importDirectives.mapNotNull { it.importedFqName }.toSet() + KotlinCompletions.packagesSeenWhole(resolved)
        return KotlinImportIndex.candidates(name, resolved, wanted, receivers).filter { it !in seen && it.parent() !in seen && (wanted != KotlinImportIndex.Wanted.MEMBER || KotlinImportIndex.callables(resolved, it).any(fit)) }
    }

    /** The type of [expression]'s value, or of an object or class it names; null where it has none. */
    private fun Analysis.receiverType(expression: KtExpression): ConeKotlinType? =
        KotlinCompletions.valueType(resolved, expression) ?: (resolved.references[expression] as? FirClassSymbol<*>)?.defaultType()

    /** A name nothing declares, or an operator's function, imported from where the project or its libraries do. */
    object AddImport : Intention<KtSimpleNameExpression>(KtSimpleNameExpression::class.java) {
        override val family: SourceText = "Import"
        override val kind = KotlinActionKind.ERROR_FIX
        override fun byPsi(element: KtSimpleNameExpression) = element.text.isNotEmpty() && element.parent !is org.jetbrains.kotlin.psi.KtImportDirective

        /** What the compiler says where nothing it sees fits. */
        private val UNRESOLVED = setOf("UNRESOLVED_REFERENCE", "UNRESOLVED_REFERENCE_WRONG_RECEIVER", "NONE_APPLICABLE")

        override fun offer(analysis: Analysis, element: KtSimpleNameExpression): Action? {
            val range = element.textRange
            val problems = analysis.resolved.diagnostics.filter { it.name in UNRESOLVED && it.ranges.any { r -> r == range } }.map { it.name }
            if (problems.isEmpty() || !analysis.within(range)) return null
            val file = element.containingKtFile
            if (element is KtOperationReferenceExpression) return import(element, operator(analysis, element, file).map(::listOf))
            val name = element.getReferencedName()
            val type = element.parent as? org.jetbrains.kotlin.psi.KtUserType
            val before = KotlinCompletions.receiverOf(element)
            val found = when {
                before != null -> analysis.imports(name, KotlinImportIndex.Wanted.MEMBER, listOf(analysis.receiverType(before) ?: return null), file)
                // Not the end of a qualified type, nor a function given what it does not take.
                type?.qualifier != null || "UNRESOLVED_REFERENCE" !in problems -> return null
                type != null -> analysis.imports(name, KotlinImportIndex.Wanted.TYPE, emptyList(), file)
                else -> analysis.imports(name, KotlinImportIndex.Wanted.NAME, KotlinCompletions.receiversAround(analysis.resolved, element), file)
            }
            return import(element, found.map(::listOf))
        }

        /** The functions for [element]: an infix one by its name, an operator's by what it stands for (`+` is `plus`, `+=` `plusAssign` or `plus`). */
        private fun operator(analysis: Analysis, element: KtOperationReferenceExpression, file: KtFile): List<FqName> {
            val binary = element.parent as? KtBinaryExpression
            val operand = when {
                binary == null -> (element.parent as? KtUnaryExpression)?.baseExpression
                element.getReferencedNameElementType() in OperatorConventions.IN_OPERATIONS -> binary.right
                else -> binary.left
            } ?: (element.parent as? org.jetbrains.kotlin.psi.KtWhenConditionInRange)?.rangeExpression ?: return emptyList()
            val receiver = listOf(analysis.receiverType(operand) ?: return emptyList())
            if (element.getReferencedNameElementType() == KtTokens.IDENTIFIER) return analysis.imports(element.getReferencedName(), KotlinImportIndex.Wanted.MEMBER, receiver, file) { (it as? FirNamedFunctionSymbol)?.rawStatus?.isInfix == true }
            val token = element.getReferencedNameElementType() as? org.jetbrains.kotlin.lexer.KtToken ?: return emptyList()
            return listOfNotNull(token, OperatorConventions.ASSIGNMENT_OPERATION_COUNTERPARTS[token])
                .mapNotNull { OperatorConventions.getNameForOperationSymbol(it, binary == null && element.parent is KtUnaryExpression, binary != null || element.parent !is KtUnaryExpression)?.asString() }.distinct()
                .flatMap { name -> analysis.imports(name, KotlinImportIndex.Wanted.MEMBER, receiver, file, ::isOperator) }
        }
    }

    private fun isOperator(symbol: FirCallableSymbol<*>) = (symbol as? FirNamedFunctionSymbol)?.rawStatus?.isOperator == true

    /** The functions the language calls by itself, imported where they are missing: `getValue` for `by`, `get` for `a[i]`, `component1` for `(a, b)`, `iterator` for a loop. */
    object ImportConvention : Intention<KtElement>(KtElement::class.java) {
        override val family: SourceText = "Import"
        override val kind = KotlinActionKind.ERROR_FIX
        override fun byPsi(element: KtElement) = element is KtPropertyDelegate || element is KtDestructuringDeclaration || element is KtForExpression || element is KtArrayAccessExpression

        override fun offer(analysis: Analysis, element: KtElement): Action? {
            val (receiver, problem) = when (element) {
                is KtPropertyDelegate -> element.expression to "DELEGATE_SPECIAL_FUNCTION_MISSING"
                is KtDestructuringDeclaration -> element.initializer to "COMPONENT_FUNCTION_MISSING"
                is KtForExpression -> element.loopRange to "ITERATOR_MISSING"
                is KtArrayAccessExpression -> element.arrayExpression to "NO_[GS]ET_METHOD"
                else -> return null
            }
            // A lambda's or a loop's parameter taken apart has no value written: it has its own type.
            val type = listOf((if (receiver != null) analysis.receiverType(receiver) else analysis.resolved.declarations[element.parent]?.firstNotNullOfOrNull { it as? FirVariableSymbol<*> }?.resolvedReturnType) ?: return null)
            // Each says which function is missing; the caret is not in the loop's or the value's own code.
            val missing = analysis.resolved.diagnostics.filter { problem.toRegex().matches(it.name) && it.ranges.any(element.textRange::contains) && (element !is KtForExpression || it.ranges.any { range -> analysis.within(range) }) }
            val names = missing.mapNotNull { FUNCTION.find(it.message)?.value }.distinct().ifEmpty { return null }
            val found = names.map { name -> analysis.imports(name, KotlinImportIndex.Wanted.MEMBER, type, element.containingKtFile, ::isOperator) }
            // All from the same place.
            return import(element, found.first().map { first -> names.map { first.parent().child(org.jetbrains.kotlin.name.Name.identifier(it)) } }.filter { all -> all.withIndex().all { (i, one) -> one in found[i] } })
        }

        private val FUNCTION = Regex("(?<=')(getValue|setValue|provideDelegate|component\\d+|iterator|get|set)\\b")
    }

    /** Java's `Math`, where the code has no Java: its functions are `kotlin.math`'s, by the same names. */
    object UseKotlinsMath : Intention<KtQualifiedExpression>(KtQualifiedExpression::class.java) {
        override val family: SourceText = "Replace with Kotlin's function"
        override val kind = KotlinActionKind.ERROR_FIX
        private val MATH = org.jetbrains.kotlin.name.FqName("kotlin.math")
        override fun byPsi(element: KtQualifiedExpression) = (element.receiverExpression as? KtNameReferenceExpression)?.getReferencedName() == "Math"

        override fun ranges(element: KtQualifiedExpression): List<IntRange> = listOf(0..((name(element) ?: element).textRange.endOffset - element.textRange.startOffset))

        private fun name(element: KtQualifiedExpression): KtNameReferenceExpression? =
            element.selectorExpression.let { (it as? KtCallExpression)?.calleeExpression ?: it } as? KtNameReferenceExpression

        override fun offer(analysis: Analysis, element: KtQualifiedExpression): Action? {
            val math = element.receiverExpression.textRange
            if (analysis.resolved.diagnostics.none { it.name == "UNRESOLVED_REFERENCE" && math in it.ranges }) return null
            // Java's rounds to a whole number's type, Kotlin's to a Double.
            val name = name(element)?.getReferencedName()?.takeIf { it != "round" } ?: return null
            val given = (element.selectorExpression as? KtCallExpression)?.valueArguments?.size
            val found = MATH.child(org.jetbrains.kotlin.name.Name.identifier(name))
            val there = KotlinImportIndex.callables(analysis.resolved, found).any {
                it.receiverParameterSymbol == null && (it as? org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol<*>)?.valueParameterSymbols?.size == given
            }
            if (!there) return null
            return action("Replace with '{name}'".loc("name" to found.asString()), KotlinIntentions.Priority.TOP) {
                KotlinChange(KotlinIntentions.importEdits(element.containingKtFile, listOf(found)) + KotlinEdit(math.startOffset, element.selectorExpression!!.textRange.startOffset, ""))
            }
        }
    }
}
