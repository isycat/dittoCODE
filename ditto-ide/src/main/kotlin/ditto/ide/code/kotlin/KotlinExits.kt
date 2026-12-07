@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.fir.declarations.InlineStatus
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtBreakExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody
import org.jetbrains.kotlin.psi.KtContinueExpression
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtDoWhileExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtExpressionWithLabel
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtFunction
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLabelReferenceExpression
import org.jetbrains.kotlin.psi.KtLabeledExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtPropertyAccessor
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtTryExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtVisitorVoid
import org.jetbrains.kotlin.psi.KtWhenEntry
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.KtWhileExpression
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

/**
 * A function's or a loop's exits, highlighted with the caret on `fun`, `return`, `throw`, a lambda's brace, an
 * accessor, a return's label, or `break`, `continue`, `for`, `while` and `do`: a port of the Kotlin plugin's
 * `AbstractKotlinHighlightExitPointsHandlerFactory` (IntelliJ IDEA 2025.3, Apache 2.0), all read.
 */
internal class KotlinExits(private val resolved: KotlinAnalysis.Resolved) {
    private val found = java.util.TreeMap<Int, KotlinOccurrences.Occurrence>()

    private fun add(element: PsiElement?) {
        if (element == null) return
        val range = element.textRange
        found.putIfAbsent(range.startOffset, KotlinOccurrences.Occurrence(range.startOffset, range.endOffset, false))
    }

    /** The exits for the caret on [leaf], or null where the caret is on none of the places above. */
    fun at(leaf: PsiElement): List<KotlinOccurrences.Occurrence>? {
        val exit = exitTarget(leaf)
        if (exit != null) {
            exits(exit)
            return found.values.toList()
        }
        val loop = loopTarget(leaf) ?: return null
        loopExits(loop)
        return found.values.toList()
    }

    /** `getOnReturnOrThrowOrLambdaUsageHandler`'s target. */
    private fun exitTarget(leaf: PsiElement): KtExpression? = when (val parent = leaf.parent) {
        is KtNamedFunction -> parent.takeIf { leaf.node.elementType == KtTokens.FUN_KEYWORD }
        is KtPropertyAccessor -> parent
        is KtReturnExpression, is KtThrowExpression -> parent as KtExpression
        is KtFunctionLiteral -> parent.takeIf { leaf.node.elementType == KtTokens.LBRACE || leaf.node.elementType == KtTokens.RBRACE }
        is KtLabelReferenceExpression -> leaf.parents.firstOrNull { it is KtReturnExpression || it is KtThrowExpression || it is KtFunction }?.takeIf { it !is KtFunction } as KtExpression?
        else -> null
    }

    /** `getOnBreakOrContinueUsageHandler`'s target. */
    private fun loopTarget(leaf: PsiElement): KtExpression? = when (val parent = leaf.parent) {
        is KtBreakExpression, is KtContinueExpression -> parent as KtExpression
        is KtDoWhileExpression -> parent.takeIf { leaf.node.elementType == KtTokens.DO_KEYWORD }
        is KtLoopExpression -> parent
        else -> null
    }

    /** The declaration a `return` returns from: the one its label names, else the function around it. */
    private fun returnDeclaration(returned: KtReturnExpression): KtDeclarationWithBody? {
        val label = returned.getLabelName()
        for (parent in returned.parents) {
            if (label == null) {
                if (parent is KtNamedFunction || parent is KtPropertyAccessor) return parent as KtDeclarationWithBody
                continue
            }
            if (parent is KtFunctionLiteral && labelOf(parent) == label) return parent
            if (parent is KtNamedFunction && (parent.name == label || (parent.parent as? KtLabeledExpression)?.getLabelName() == label)) return parent
        }
        return null
    }

    /** A lambda's label: its explicit one, else the name of the function it is passed to. */
    private fun labelOf(literal: KtFunctionLiteral): String? {
        val lambda = literal.parent as? KtLambdaExpression ?: return null
        (lambda.parent as? KtLabeledExpression)?.let { return it.getLabelName() }
        val argument = lambda.parent as? KtLambdaArgument ?: lambda.parent as? KtValueArgument ?: return null
        val call = argument.getParentOfType<KtCallExpression>(true) ?: return null
        return (call.calleeExpression as? KtSimpleNameExpression)?.getReferencedName()
    }

    /** Whether a lambda is passed to an inline function, so a `return` or `throw` in it leaves the function around it. */
    private fun isInlinedArgument(declaration: KtDeclarationWithBody): Boolean {
        val symbol = resolved.declarations[declaration]?.firstOrNull() as? FirAnonymousFunctionSymbol ?: return false
        return symbol.fir.inlineStatus == InlineStatus.Inline
    }

    private fun hasNonUnitReturnType(literal: KtFunctionLiteral): Boolean {
        val symbol = resolved.declarations[literal]?.firstOrNull() as? FirAnonymousFunctionSymbol ?: return false
        return !symbol.fir.returnTypeRef.coneType.isUnit
    }

    /** `getRelevantDeclaration`. */
    private fun relevantDeclaration(expression: KtExpression): KtDeclarationWithBody? {
        if (expression is KtReturnExpression) returnDeclaration(expression)?.let { return it }
        if (expression !is KtThrowExpression && expression !is KtReturnExpression) return expression.parents.filterIsInstance<KtDeclarationWithBody>().firstOrNull()
        for (parent in expression.parents) {
            if (parent !is KtDeclarationWithBody) continue
            if (parent is KtPropertyAccessor) return parent
            if ((parent is KtFunctionLiteral || parent is KtNamedFunction) && !isInlinedArgument(parent)) return parent
        }
        return null
    }

    private fun lastStatementOrNull(block: KtBlockExpression): KtExpression? {
        var expression: KtExpression? = null
        var child = block.firstChild
        while (child != null) {
            if (child is KtExpression) expression = child
            child = child.nextSibling
        }
        return expression
    }

    /** `KtPsiUtil.isStatement`. */
    private fun isStatement(element: PsiElement): Boolean {
        val container = element.parent
        return container is KtBlockExpression || container is KtContainerNodeForControlStructureBody || container is KtWhenEntry
    }

    /** `OnExitUsagesHandler.computeUsages`. */
    private fun exits(target: KtExpression) {
        val relevant: KtDeclarationWithBody? = when (target) {
            is KtFunctionLiteral, is KtPropertyAccessor, is KtNamedFunction -> target as KtDeclarationWithBody
            else -> relevantDeclaration(target)
        }
        var targetAdded = false
        if (target is KtReturnExpression || target is KtThrowExpression || target is KtNamedFunction || target is KtPropertyAccessor) {
            when (relevant) {
                is KtNamedFunction -> relevant.funKeyword?.let { targetAdded = true; add(it) }
                is KtPropertyAccessor -> { targetAdded = true; add(relevant.namePlaceholder) }
                is KtFunctionLiteral -> { targetAdded = true; add(relevant.lBrace); add(relevant.rBrace) }
                else -> {}
            }
        }
        val lastStatements: Set<PsiElement> = if (relevant is KtFunctionLiteral && hasNonUnitReturnType(relevant) || relevant is KtNamedFunction && relevant.bodyBlockExpression == null) {
            val last = HashSet<PsiElement>()
            last += relevant
            fun addIfNotBlock(element: PsiElement?) {
                if (element != null && element !is KtBlockExpression) last += element
            }
            relevant.acceptChildren(object : KtVisitorVoid() {
                override fun visitKtElement(element: KtElement) = element.acceptChildren(this)

                override fun visitExpression(expression: KtExpression) {
                    when (expression) {
                        is KtBinaryExpression -> {
                            expression.left?.let { addIfNotBlock(it); visitExpression(it) }
                            expression.right?.let { addIfNotBlock(it); visitExpression(it) }
                        }
                        is KtCallExpression -> expression.calleeExpression?.let { addIfNotBlock(it); visitExpression(it) }
                        is KtBlockExpression -> lastStatementOrNull(expression)?.let { addIfNotBlock(it); visitExpression(it) }
                        is KtIfExpression -> {
                            expression.then?.let { addIfNotBlock(it); visitExpression(it) }
                            expression.`else`?.let { addIfNotBlock(it); visitExpression(it) }
                        }
                        is KtWhenExpression -> for (entry in expression.entries) entry.expression?.let { addIfNotBlock(it); visitExpression(it) }
                        else -> super.visitExpression(expression)
                    }
                }
            })
            if (target !is KtReturnExpression && target !is KtThrowExpression && target !in last) return
            last
        } else emptySet()
        if (relevant == null) return
        fun addTargetIfNeeded() {
            if (!targetAdded) (relevant as? KtNamedFunction)?.funKeyword?.let { targetAdded = true; add(it) }
        }
        relevant.accept(object : KtVisitorVoid() {
            override fun visitKtElement(element: KtElement) = element.acceptChildren(this)

            override fun visitExpression(expression: KtExpression) {
                if ((relevant is KtFunctionLiteral || relevant is KtNamedFunction) && returnOccurrence(expression, expression in lastStatements)) {
                    addTargetIfNeeded()
                } else {
                    super.visitExpression(expression)
                }
            }

            private fun returnOccurrence(expression: KtExpression, last: Boolean): Boolean {
                if (!isStatement(expression)) return false
                if (expression is KtIfExpression || expression is KtWhenExpression || expression is KtBlockExpression) return false
                if (!last || relevantDeclaration(expression) != relevant) return false
                add(expression)
                return true
            }

            override fun visitReturnExpression(expression: KtReturnExpression) {
                if (relevantDeclaration(expression) != relevant) return
                val returned = expression.returnedExpression
                if (returned !is KtIfExpression && returned !is KtWhenExpression && returned !is KtTryExpression) {
                    add(expression)
                } else {
                    add(expression.returnKeyword)
                    expression.acceptChildren(object : KtVisitorVoid() {
                        override fun visitKtElement(element: KtElement) = element.acceptChildren(this)

                        override fun visitExpression(expression: KtExpression) {
                            when (expression) {
                                is KtBlockExpression -> lastStatementOrNull(expression)?.let { visitExpression(it) }
                                is KtIfExpression -> {
                                    expression.then?.let { visitExpression(it) }
                                    expression.`else`?.let { visitExpression(it) }
                                }
                                is KtTryExpression -> {
                                    lastStatementOrNull(expression.tryBlock)?.let { visitExpression(it) }
                                    for (catch in expression.catchClauses) catch.catchBody?.let { visitExpression(it) }
                                }
                                is KtWhenExpression -> for (entry in expression.entries) entry.expression?.let { visitExpression(it) }
                                else -> add(expression)
                            }
                        }
                    })
                }
                addTargetIfNeeded()
            }

            override fun visitThrowExpression(expression: KtThrowExpression) {
                if (relevantDeclaration(expression) == relevant) add(expression)
            }
        })
    }

    /** `findRelevantLoopForExpression`. */
    private fun relevantLoop(expression: KtExpression): KtLoopExpression? {
        val label = when (expression) {
            is KtExpressionWithLabel -> expression.getLabelName()
            is KtLoopExpression -> (expression.parent as? KtLabeledExpression)?.getLabelName()
            else -> null
        }
        return (sequenceOf<PsiElement>(expression) + expression.parents).filterIsInstance<KtLoopExpression>()
            .firstOrNull { label == null || (it.parent as? KtLabeledExpression)?.getLabelName() == label }
    }

    /** `OnLoopUsagesHandler.computeUsages`. */
    private fun loopExits(target: KtExpression) {
        val loop = relevantLoop(target) ?: return
        val loopLabel = (loop.parent as? KtLabeledExpression)?.getLabelName()
        when (loop) {
            is KtForExpression -> add(loop.forKeyword)
            is KtDoWhileExpression -> add(loop.node.findChildByType(KtTokens.DO_KEYWORD)?.psi)
            is KtWhileExpression -> add(loop.node.findChildByType(KtTokens.WHILE_KEYWORD)?.psi)
            else -> {}
        }
        val nested = java.util.ArrayDeque<KtLoopExpression>()
        loop.accept(object : KtTreeVisitorVoid() {
            override fun visitKtElement(element: KtElement) = element.acceptChildren(this)

            override fun visitExpression(expression: KtExpression) {
                var pushed = false
                if (expression != loop && expression is KtLoopExpression) {
                    val nestedLabel = (expression.parent as? KtLabeledExpression)?.getLabelName()
                    if (loopLabel == null || loopLabel == nestedLabel) return
                    nested.push(expression)
                    pushed = true
                }
                if (expression is KtBreakExpression || expression is KtContinueExpression) {
                    val label = (expression as KtExpressionWithLabel).getLabelName()
                    if (nested.isEmpty()) {
                        if (label == null || label == loopLabel) add(expression)
                    } else if (label == loopLabel) {
                        add(expression)
                    }
                }
                try {
                    super.visitExpression(expression)
                } finally {
                    if (pushed) nested.pop()
                }
            }
        })
    }
}
