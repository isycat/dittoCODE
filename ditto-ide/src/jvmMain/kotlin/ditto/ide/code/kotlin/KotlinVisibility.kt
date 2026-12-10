// Ported from IntelliJ IDEA's Kotlin plugin (ChangeVisibilityModifierIntention.kt and visibilityUtil.kt), intellij-community
// idea/253.30387.90 (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
@file:OptIn(org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm::class)

package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinIntentions.Action
import ditto.ide.code.kotlin.KotlinIntentions.Analysis
import ditto.ide.code.kotlin.KotlinIntentions.Change
import ditto.ide.code.kotlin.KotlinIntentions.Choice
import ditto.ide.code.kotlin.KotlinIntentions.Edit
import ditto.ide.code.kotlin.KotlinIntentions.Intention
import ditto.ide.code.kotlin.KotlinIntentions.Kind
import org.jetbrains.kotlin.com.intellij.psi.PsiFile
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.descriptors.Visibility
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.scopes.ProcessorAction
import org.jetbrains.kotlin.fir.scopes.processOverriddenFunctions
import org.jetbrains.kotlin.fir.scopes.processOverriddenProperties
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.lexer.KtModifierKeywordToken
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotated
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtConstructor
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtModifierListOwner
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParameterList
import org.jetbrains.kotlin.psi.KtPrimaryConstructor
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPropertyAccessor
import org.jetbrains.kotlin.psi.KtPsiUtil
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtTypeParameter
import org.jetbrains.kotlin.psi.psiUtil.containingClass
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType
import org.jetbrains.kotlin.psi.psiUtil.hasActualModifier
import org.jetbrains.kotlin.psi.psiUtil.hasBody
import org.jetbrains.kotlin.psi.psiUtil.isExpectDeclaration
import org.jetbrains.kotlin.psi.psiUtil.modalityModifierType
import org.jetbrains.kotlin.psi.psiUtil.visibilityModifierType

/**
 * Change visibility (Alt+Enter on a declaration's modifiers or keyword): IntelliJ's `ChangeVisibilityModifierIntentionChooser`,
 * listed as "Change visibility…" where any of `public`, `private`, `protected` and `internal` applies, each then chosen
 * from a list as IntelliJ's chooser lists them; choosing one makes the declaration that, dropping the modifier where it
 * is the declaration's visibility without one.
 */
internal object KotlinVisibility {
    private const val FAMILY = "Change visibility"

    /** The chooser for the caret, where one of its choices applies there. */
    fun chooser(resolved: KotlinAnalysis.Resolved, file: PsiFile, offset: Int): Action? {
        val choices = CHOICES.mapNotNull { runCatching { it.find(resolved, file, offset) }.getOrNull()?.takeIf { action -> action !== KotlinIntentions.NONE } }
        if (choices.isEmpty()) return null
        return Action("$FAMILY…", FAMILY, Kind.INTENTION, { error("choose one of its actions") }, choose = Choice("Change Visibility", choices))
    }

    private val CHOICES = listOf(
        ChangeVisibility(KtTokens.PUBLIC_KEYWORD) { canBePublic(it) },
        ChangeVisibility(KtTokens.PRIVATE_KEYWORD) { canBePrivate(it) },
        ChangeVisibility(KtTokens.PROTECTED_KEYWORD) { canBeProtected(it) },
        ChangeVisibility(KtTokens.INTERNAL_KEYWORD) { canBeInternal(it) },
    )

    /** `ChangeVisibilityModifierIntention`: one of the chooser's actions, making a declaration [modifier]. */
    private class ChangeVisibility(val modifier: KtModifierKeywordToken, val can: (KtDeclaration) -> Boolean) : Intention<KtDeclaration>(KtDeclaration::class.java) {
        override val family = "Make ${modifier.value}"

        override fun ranges(element: KtDeclaration): List<IntRange> {
            val keyword = when (element) {
                is KtNamedFunction -> element.funKeyword?.textRange
                is KtProperty -> element.valOrVarKeyword.textRange
                is KtPropertyAccessor -> element.namePlaceholder.textRange
                is KtClass -> element.getClassOrInterfaceKeyword()?.textRange
                is KtObjectDeclaration -> element.getObjectKeyword()?.textRange
                is KtPrimaryConstructor -> element.getConstructorKeyword()?.textRange
                is KtSecondaryConstructor -> element.getConstructorKeyword().textRange
                is KtParameter -> element.valOrVarKeyword?.textRange
                is KtTypeAlias -> element.getTypeAliasKeyword()?.textRange
                else -> null
            }
            // Before a primary constructor's parameters where it has no keyword (`Foo<caret>()`).
            val withoutKeyword = (element as? KtPrimaryConstructor)?.valueParameterList?.textRange?.let { it.startOffset..it.startOffset }
            val start = element.textRange.startOffset
            return listOfNotNull(element.modifierList?.textRange?.let { it.startOffset..it.endOffset }, keyword?.let { it.startOffset..it.endOffset }, withoutKeyword)
                .map { (it.first - start)..(it.last - start) }
        }

        override fun byPsi(element: KtDeclaration): Boolean {
            if (!can(element)) return false
            if (element is KtTypeParameter) return false
            if (element.modifierList?.hasModifier(modifier) == true) return false
            return !KtPsiUtil.isLocal((element as? KtPropertyAccessor)?.property ?: element)
        }

        override fun offer(analysis: Analysis, element: KtDeclaration): Action? {
            val symbol = symbolOf(analysis, element) ?: return null
            val target = visibilityOf(modifier)
            if (visibility(symbol) == target) return null
            if (element.modifierList?.hasModifier(KtTokens.OVERRIDE_KEYWORD) == true) {
                val callable = symbol as? FirCallableSymbol<*> ?: return null
                // Never less visible than (or not comparable with) any it overrides.
                if (allOverridden(analysis, callable).map { it.visibility.compareTo(target) }.any { it == null || it > 0 }) return null
            }
            if (element is KtPropertyAccessor) {
                if (element.isGetter) return null
                if (target == Visibilities.Public) {
                    if (element.modifierList?.visibilityModifierType()?.value == null) return null
                } else {
                    val property = symbolOf(analysis, element.property) ?: return null
                    val propertyVisibility = visibility(property)
                    if (propertyVisibility == target) return null
                    val compare = target.compareTo(propertyVisibility)
                    if (compare == null || compare > 0) return null
                }
            }
            return action(modifier.value) { Change(setVisibility(analysis, element, modifier)) }
        }
    }

    /** `KtModifierListOwner.setVisibility`: [modifier] added, or, where it is the declaration's visibility without one, the one written dropped. */
    private fun setVisibility(analysis: Analysis, declaration: KtDeclaration, modifier: KtModifierKeywordToken): List<Edit> {
        val edits = if (modifier == implicitVisibility(analysis, declaration)) {
            declaration.visibilityModifierType()?.let { removeModifier(declaration, it) } ?: emptyList()
        } else if (declaration is KtPrimaryConstructor && declaration.modifierList == null && declaration.getConstructorKeyword() == null) {
            // A primary constructor written without its keyword takes it with the modifier (`Foo private constructor(`).
            val at = declaration.textRange.startOffset
            listOf(Edit(at, at, " ${modifier.value} constructor"))
        } else {
            KotlinIntentions.addModifier(declaration, modifier)
        }
        // An accessor's modifiers stand one space from its `get` or `set`.
        if (declaration is KtPropertyAccessor && edits.isNotEmpty()) {
            val list = declaration.modifierList
            val after = list?.nextSibling
            if (list != null && after is PsiWhiteSpace && after.text != " " && modifier != implicitVisibility(analysis, declaration)) return edits + Edit(after.textRange.startOffset, after.textRange.endOffset, " ")
        }
        return edits
    }

    /**
     * `removeModifier` (the compiler's `AddRemoveModifier`): the modifier deleted, and the list with it where nothing is
     * left of it; the white space around them is the formatter's, which takes the space the list stood in.
     */
    private fun removeModifier(owner: KtModifierListOwner, modifier: KtModifierKeywordToken): List<Edit> {
        val list = owner.modifierList ?: return emptyList()
        val token = list.getModifier(modifier) ?: return emptyList()
        val others = generateSequence(list.firstChild) { it.nextSibling }.filter { it !== token && it !is PsiWhiteSpace }.toList()
        if (others.isEmpty() && owner is KtPrimaryConstructor && owner.getConstructorKeyword() != null) {
            // A primary constructor left with nothing but its keyword loses that too, and the space before them
            // (`removeRedundantConstructorKeywordAndSpace`).
            val before = owner.prevSibling as? PsiWhiteSpace
            return listOf(Edit(before?.textRange?.startOffset ?: owner.textRange.startOffset, owner.getConstructorKeyword()!!.textRange.endOffset, ""))
        }
        if (others.isEmpty()) {
            // The list goes, and the space after it.
            val after = list.nextSibling as? PsiWhiteSpace
            val end = if (after != null && '\n' !in after.text) after.textRange.endOffset else list.textRange.endOffset
            return listOf(Edit(list.textRange.startOffset, end, ""))
        }
        // The modifier goes, with the space after it, or the one before where it is last.
        val after = token.nextSibling as? PsiWhiteSpace
        val before = token.prevSibling as? PsiWhiteSpace
        return when {
            after != null -> listOf(Edit(token.textRange.startOffset, after.textRange.endOffset, ""))
            before != null -> listOf(Edit(before.textRange.startOffset, token.textRange.endOffset, ""))
            else -> listOf(Edit(token.textRange.startOffset, token.textRange.endOffset, ""))
        }
    }

    /** `KtDeclaration.implicitVisibility`: what the declaration's visibility is where none is written. */
    private fun implicitVisibility(analysis: Analysis, declaration: KtDeclaration): KtModifierKeywordToken? = when {
        declaration is KtPropertyAccessor && declaration.isSetter && declaration.property.hasModifier(KtTokens.OVERRIDE_KEYWORD) -> {
            val property = symbolOf(analysis, declaration.property) as? FirPropertySymbol
            property?.let { allOverridden(analysis, it) }.orEmpty().firstNotNullOfOrNull { (it as? FirPropertySymbol)?.setterSymbol?.visibility?.let(::keywordOf) }
                ?: KtTokens.DEFAULT_VISIBILITY_KEYWORD
        }
        declaration is KtConstructor<*> -> {
            val owner = declaration.getContainingClassOrObject() as? KtClass
            when {
                owner == null -> KtTokens.DEFAULT_VISIBILITY_KEYWORD
                owner.isEnum() -> KtTokens.PRIVATE_KEYWORD
                // Sealed interfaces are in the language: a sealed class's constructors are protected.
                owner.isSealed() -> KtTokens.PROTECTED_KEYWORD
                else -> KtTokens.DEFAULT_VISIBILITY_KEYWORD
            }
        }
        declaration.hasModifier(KtTokens.OVERRIDE_KEYWORD) -> {
            val callable = symbolOf(analysis, declaration) as? FirCallableSymbol<*>
            callable?.let { allOverridden(analysis, it) }.orEmpty().map { it.visibility }
                .maxWithOrNull { v1, v2 -> Visibilities.compare(v1, v2) ?: -1 }?.let(::keywordOf)
        }
        else -> KtTokens.DEFAULT_VISIBILITY_KEYWORD
    }

    /** The symbol the analysis has for [declaration], as the Analysis API's `symbol` gives it (a parameter's own, not its property's). */
    private fun symbolOf(analysis: Analysis, declaration: KtDeclaration): FirBasedSymbol<*>? {
        val symbols = analysis.resolved.declarations[declaration] ?: return null
        return if (declaration is KtParameter) symbols.firstOrNull { it is FirValueParameterSymbol } ?: symbols.firstOrNull() else symbols.firstOrNull()
    }

    /** `compilerVisibility`: a value parameter's public, as the Analysis API gives it, whatever its property's. */
    private fun visibility(symbol: FirBasedSymbol<*>): Visibility = when (symbol) {
        is FirValueParameterSymbol -> Visibilities.Public
        is FirPropertyAccessorSymbol -> symbol.visibility
        is FirCallableSymbol<*> -> symbol.visibility
        is FirClassLikeSymbol<*> -> symbol.visibility
        else -> Visibilities.Unknown
    }

    /** `allOverriddenSymbols`: what [symbol] overrides, and what those override, up every supertype. */
    private fun allOverridden(analysis: Analysis, symbol: FirCallableSymbol<*>): List<FirCallableSymbol<*>> {
        val out = LinkedHashSet<FirCallableSymbol<*>>()
        val session = analysis.resolved.session
        fun visit(s: FirCallableSymbol<*>) {
            val owner = s.containingClassLookupTag()?.toClassSymbol(session) ?: return
            val scope = owner.unsubstitutedScope(session, analysis.resolved.scopeSession, false, FirResolvePhase.STATUS)
            when (s) {
                is FirNamedFunctionSymbol -> {
                    scope.processFunctionsByName(s.name) {}
                    scope.processOverriddenFunctions(s) { if (out.add(it)) visit(it); ProcessorAction.NEXT }
                }
                is FirPropertySymbol -> {
                    scope.processPropertiesByName(s.name) {}
                    scope.processOverriddenProperties(s) { if (out.add(it)) visit(it); ProcessorAction.NEXT }
                }
                else -> {}
            }
        }
        visit(symbol)
        return out.toList()
    }

    private fun visibilityOf(token: KtModifierKeywordToken): Visibility = when (token) {
        KtTokens.PUBLIC_KEYWORD -> Visibilities.Public
        KtTokens.PRIVATE_KEYWORD -> Visibilities.Private
        KtTokens.PROTECTED_KEYWORD -> Visibilities.Protected
        else -> Visibilities.Internal
    }

    private fun keywordOf(visibility: Visibility): KtModifierKeywordToken = when (visibility.normalize()) {
        Visibilities.Public -> KtTokens.PUBLIC_KEYWORD
        Visibilities.Protected -> KtTokens.PROTECTED_KEYWORD
        Visibilities.Internal -> KtTokens.INTERNAL_KEYWORD
        else -> KtTokens.PRIVATE_KEYWORD
    }

    private fun canBePrivate(owner: KtModifierListOwner): Boolean {
        if (owner.modifierList?.hasModifier(KtTokens.ABSTRACT_KEYWORD) == true) return false
        if (isAnnotationClassPrimaryConstructor(owner)) return false
        if (owner is KtProperty && hasJvmField(owner)) return false
        if (owner is KtDeclaration) {
            if (owner.hasActualModifier() || owner.isExpectDeclaration()) return false
            val containing = owner.containingClassOrObject as? KtClass ?: return true
            if (containing.isAnnotation()) return false
            if (containing.isInterface() && !owner.hasBody()) return false
        }
        return true
    }

    private fun canBePublic(owner: KtModifierListOwner) = !isSealedClassConstructor(owner)

    private fun canBeProtected(owner: KtModifierListOwner): Boolean = when (val parent = if (owner is KtPropertyAccessor) owner.property.parent else owner.parent) {
        is KtClassBody -> {
            val parentClass = parent.parent as? KtClass
            parentClass != null && !parentClass.isInterface() && !isFinalClassConstructor(owner)
        }
        is KtParameterList -> parent.parent is KtPrimaryConstructor
        is KtClass -> !isAnnotationClassPrimaryConstructor(owner) && !isFinalClassConstructor(owner)
        else -> false
    }

    private fun canBeInternal(owner: KtModifierListOwner): Boolean {
        if (owner.containingClass()?.isInterface() == true) {
            val objectDeclaration = owner.getStrictParentOfType<KtObjectDeclaration>() ?: return false
            if (objectDeclaration.isCompanion() && hasJvmField(owner)) return false
        }
        return !isAnnotationClassPrimaryConstructor(owner) && !isSealedClassConstructor(owner)
    }

    private fun isAnnotationClassPrimaryConstructor(owner: KtModifierListOwner) =
        owner is KtPrimaryConstructor && (owner.parent as? KtClass)?.hasModifier(KtTokens.ANNOTATION_KEYWORD) == true

    private fun isFinalClassConstructor(owner: KtModifierListOwner): Boolean {
        if (owner !is KtConstructor<*>) return false
        val ktClass = owner.getContainingClassOrObject() as? KtClass ?: return false
        return ktClass.modalityModifierType()?.equals(KtTokens.FINAL_KEYWORD) ?: true
    }

    private fun isSealedClassConstructor(owner: KtModifierListOwner): Boolean {
        if (owner !is KtConstructor<*>) return false
        val ktClass = owner.getContainingClassOrObject() as? KtClass ?: return false
        return ktClass.isSealed()
    }

    /** `KotlinPsiHeuristics.hasJvmFieldAnnotation`: an annotation named `JvmField` (or `kotlin.jvm.JvmField`). */
    private fun hasJvmField(owner: KtModifierListOwner): Boolean =
        (owner as? KtAnnotated)?.annotationEntries?.any { it.shortName?.asString() == "JvmField" } == true
}
