package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinIntentions.Action
import ditto.ide.code.kotlin.KotlinIntentions.Analysis
import ditto.ide.code.kotlin.KotlinIntentions.Intention
import ditto.ide.code.kotlin.KotlinActionKind
import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtArrayAccessExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtIsExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtPostfixExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTryExpression
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUnaryExpression
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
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
        AddImport, UseKotlinsMath, RemoveUselessCast, RemoveUnnecessaryAssertion, RemoveUnusedVariable, ChangeToVal, AddOverride, CastToExpected, ChangeDeclaredType,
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

    /** A name nothing declares, imported from where the project or its libraries do. */
    object AddImport : Intention<KtNameReferenceExpression>(KtNameReferenceExpression::class.java) {
        override val family: SourceText = "Import"
        override val kind = KotlinActionKind.ERROR_FIX
        override fun byPsi(element: KtNameReferenceExpression) = element.getReferencedName().isNotEmpty() && element.parent !is org.jetbrains.kotlin.psi.KtImportDirective

        override fun offer(analysis: Analysis, element: KtNameReferenceExpression): Action? {
            val range = element.textRange
            if (analysis.resolved.diagnostics.none { it.name == "UNRESOLVED_REFERENCE" && it.ranges.any { r -> r == range } } || !analysis.within(range)) return null
            val file = element.containingKtFile
            val name = element.getReferencedName()
            // A call's name is its callee: `a.f()` is `f()` after a dot, as `a.p` is `p`.
            val selector = (element.parent as? KtCallExpression)?.takeIf { it.calleeExpression === element } ?: element
            val qualified = (selector.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression === selector }
            val type = element.parent as? org.jetbrains.kotlin.psi.KtUserType
            val found = when {
                qualified != null -> {
                    val receiver = analysis.typeOf(qualified.receiverExpression)?.takeIf { it !is ConeErrorType } ?: return null
                    KotlinImportIndex.candidates(name, analysis.resolved, KotlinImportIndex.Wanted.MEMBER, receiver)
                }
                // Not the end of a qualified type.
                type?.qualifier != null -> return null
                else -> KotlinImportIndex.candidates(name, analysis.resolved, if (type != null) KotlinImportIndex.Wanted.TYPE else KotlinImportIndex.Wanted.NAME)
            }
            if (found.isEmpty()) return null
            fun import(fq: org.jetbrains.kotlin.name.FqName) = action("Import '{name}'".loc("name" to fq.asString()), KotlinIntentions.Priority.TOP) { KotlinChange(KotlinIntentions.importEdits(file, listOf(fq))) }
            if (found.size == 1) return import(found.first())
            return Action("Import…".loc, family, kind, { error("choose one of its actions") }, KotlinIntentions.Priority.TOP, KotlinIntentions.Choice("Import".loc, found.map(::import)))
        }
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
