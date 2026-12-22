@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.FirElementWithResolveState
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.SessionConfiguration
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.FirScript
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.resolve.ResolutionMode
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.transformers.body.resolve.FirBodyResolveTransformer
import org.jetbrains.kotlin.fir.resolve.transformers.body.resolve.FirImplicitAwareBodyResolveTransformer
import org.jetbrains.kotlin.fir.resolve.transformers.body.resolve.ImplicitBodyResolveComputationSession
import org.jetbrains.kotlin.fir.resolve.transformers.body.resolve.ReturnTypeCalculatorWithJump
import org.jetbrains.kotlin.fir.symbols.FirLazyDeclarationResolver
import org.jetbrains.kotlin.fir.symbols.lazyDeclarationResolver
import org.jetbrains.kotlin.fir.types.FirImplicitTypeRef
import org.jetbrains.kotlin.fir.types.FirResolvedTypeRef
import org.jetbrains.kotlin.fir.withFileAnalysisExceptionWrapping

/**
 * The types a session's code leaves out (`val x = f()`, `fun g() = x`), each worked out as something asks for it, with
 * what it is made of, as IntelliJ's analysis does: the compiler works out every one of the module's before it resolves
 * a body, which for one file of a module of 190 took a third of its first analysis and most of the next ones.
 *
 * It is the session's own [FirLazyDeclarationResolver], which the compiler's code asks before it reads what a phase
 * makes (nothing in the compiler itself, which runs each phase over every file). Every phase before the implicit types'
 * is still run over all files; bodies are resolved only where asked ([resolveBodies]). On the analysis' thread.
 */
internal class KotlinLazyTypes private constructor(private val session: FirSession, private val scopeSession: ScopeSession) : FirLazyDeclarationResolver() {
    private val computations = ImplicitBodyResolveComputationSession()
    private val calculator = Calculator()

    // The declarations being resolved, so one whose type leads back to it is not begun again: the compiler says so itself.
    private val resolving = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<FirCallableDeclaration, Boolean>())

    private inner class Calculator : ReturnTypeCalculatorWithJump(scopeSession, computations) {
        /** Another module's declaration is resolved by its own session's types, over that session's scopes. */
        override fun resolveDeclaration(declaration: FirCallableDeclaration): FirResolvedTypeRef {
            val own = declaration.moduleData.session.lazyDeclarationResolver as? KotlinLazyTypes
            return if (own == null || own === this@KotlinLazyTypes) super.resolveDeclaration(declaration) else own.calculator.tryCalculateReturnType(declaration)
        }

        fun resolve(declaration: FirCallableDeclaration) {
            if (!resolving.add(declaration)) return
            try {
                if (declaration.returnTypeRef is FirImplicitTypeRef) tryCalculateReturnType(declaration) else super.resolveDeclaration(declaration)
            } finally {
                resolving.remove(declaration)
            }
        }
    }

    /** Works out [declaration]'s type where its code leaves it out, a constant's value too. */
    private fun type(declaration: FirCallableDeclaration) {
        if (declaration is FirPropertyAccessor) return type(declaration.propertySymbol.fir)
        val left = declaration.returnTypeRef is FirImplicitTypeRef || declaration is FirProperty && declaration.backingField?.returnTypeRef is FirImplicitTypeRef
        if (left) calculator.resolve(declaration)
    }

    /** Works out the constants of [file]: their values are read by the phases after, wherever they are used. */
    fun constants(file: FirFile) {
        fun of(declarations: List<FirDeclaration>) {
            for (declaration in declarations) when (declaration) {
                is FirProperty -> if (declaration.isConst) calculator.resolve(declaration)
                is FirRegularClass -> of(declaration.declarations)
                is FirScript -> of(declaration.declarations)
                else -> {}
            }
        }
        of(file.declarations)
    }

    /** Works out every type [file]'s declarations leave out, as the compiler's own phase for them. */
    fun types(file: FirFile) {
        val transformer = FirImplicitAwareBodyResolveTransformer(session, scopeSession, computations, FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE, implicitTypeOnly = true, calculator)
        withFileAnalysisExceptionWrapping(file) { file.transform<FirFile, ResolutionMode>(transformer, ResolutionMode.ContextIndependent) }
    }

    /** Resolves the bodies of [file], whose own types and constants are worked out ([types]). */
    fun resolveBodies(file: FirFile) {
        val transformer = FirBodyResolveTransformer(session, FirResolvePhase.BODY_RESOLVE, implicitTypeOnly = false, scopeSession, calculator)
        withFileAnalysisExceptionWrapping(file) { file.transform<FirFile, ResolutionMode>(transformer, ResolutionMode.ContextIndependent) }
    }

    override fun startResolvingPhase(phase: FirResolvePhase) {}
    override fun finishResolvingPhase(phase: FirResolvePhase) {}

    override fun lazyResolveToPhase(element: FirElementWithResolveState, toPhase: FirResolvePhase) {
        if (toPhase >= FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE && element is FirCallableDeclaration) type(element)
    }

    override fun lazyResolveToPhaseWithCallableMembers(clazz: FirClass, toPhase: FirResolvePhase) {
        if (toPhase >= FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE) for (member in clazz.declarations) if (member is FirCallableDeclaration) type(member)
    }

    override fun lazyResolveToPhaseRecursively(element: FirElementWithResolveState, toPhase: FirResolvePhase) {
        if (element is FirClass) lazyResolveToPhaseWithCallableMembers(element, toPhase) else lazyResolveToPhase(element, toPhase)
    }

    companion object {
        /** Gives [session] its lazy types, over [scopeSession], once the phases before the implicit types' have run. */
        @OptIn(SessionConfiguration::class)
        fun of(session: FirSession, scopeSession: ScopeSession): KotlinLazyTypes =
            KotlinLazyTypes(session, scopeSession).also { session.register(FirLazyDeclarationResolver::class, it) }
    }
}
