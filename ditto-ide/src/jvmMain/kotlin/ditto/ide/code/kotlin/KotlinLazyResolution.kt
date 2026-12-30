@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirElementWithResolveState
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.SessionConfiguration
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirField
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.FirScript
import org.jetbrains.kotlin.fir.declarations.FirTypeAlias
import org.jetbrains.kotlin.fir.declarations.FirTypeParameter
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.resolve.ResolutionMode
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.lookupSuperTypes
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.resolve.transformers.body.resolve.FirBodyResolveTransformer
import org.jetbrains.kotlin.fir.resolve.transformers.body.resolve.ImplicitBodyResolveComputationSession
import org.jetbrains.kotlin.fir.resolve.transformers.body.resolve.ReturnTypeCalculatorWithJump
import org.jetbrains.kotlin.fir.symbols.FirLazyDeclarationResolver
import org.jetbrains.kotlin.fir.symbols.lazyDeclarationResolver
import org.jetbrains.kotlin.fir.types.FirImplicitTypeRef
import org.jetbrains.kotlin.fir.types.FirResolvedTypeRef
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.fir.withFileAnalysisExceptionWrapping

/**
 * The types a session's code leaves out (`val x = f()`, `fun g() = x`), each worked out as something asks for it, with
 * what it is made of, as IntelliJ's analysis does: the compiler works out every one of the module's before it resolves
 * a body, which for one file of a module of 190 took a third of its first analysis and most of the next ones.
 *
 * It is the session's own [FirLazyDeclarationResolver], which the compiler's code asks before it reads what a phase
 * makes (nothing in the compiler itself, which runs each phase over every file). The other phases before the bodies' are
 * run over all files; bodies are resolved only where asked ([resolveBodies], [resolveBodiesOf]). On the analysis' thread.
 */
internal class KotlinLazyResolution private constructor(private val session: FirSession, private val scopeSession: ScopeSession) : FirLazyDeclarationResolver() {
    private val computations = ImplicitBodyResolveComputationSession()
    private val calculator = Calculator()

    // The declarations being resolved, so one whose type leads back to it is not begun again: the compiler says so itself.
    private val resolving = identitySet<FirCallableDeclaration>()

    private inner class Calculator : ReturnTypeCalculatorWithJump(scopeSession, computations) {
        /** Another module's declaration is resolved by its own session's resolution, over that session's scopes. */
        override fun resolveDeclaration(declaration: FirCallableDeclaration): FirResolvedTypeRef {
            val own = declaration.moduleData.session.lazyDeclarationResolver as? KotlinLazyResolution
            return if (own == null || own === this@KotlinLazyResolution) super.resolveDeclaration(declaration) else own.calculator.tryCalculateReturnType(declaration)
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

    // The files whose every body is resolved, and of the others the members whose bodies are: each is resolved once in
    // a session, however often its analysis is asked for.
    private val resolved = identitySet<FirFile>()
    private val members = identitySet<FirDeclaration>()
    private val inParts = identitySet<FirFile>()

    /** Whether [file]'s bodies were not resolved in one pass: a check of it would find faults the code has not. */
    fun isInParts(file: FirFile): Boolean = file in inParts

    /** The members of [file] whose bodies are not resolved: the classes and types in those are as written. */
    fun unresolved(file: FirFile): Set<FirDeclaration> = membersOf(file).filterTo(identitySet()) { it !in members }

    /** Resolves every body of [file] not yet resolved, as the compiler's body phase does. */
    fun resolveBodies(file: FirFile) {
        if (file in resolved) return
        resolveBodies(file, null)
    }

    /** Re-resolves a single already-declared function or property accessor [target] in [file] after an in-block body swap, with CFG. */
    fun resolveOne(file: FirFile, ancestors: Set<FirDeclaration>, target: FirFunction) {
        val ownerMember: FirDeclaration = if (target is FirPropertyAccessor) target.propertySymbol.fir else target
        val skipped = membersOf(file).filterTo(identitySet()) { it !== ownerMember }
        val skippedParameters = if (target is FirNamedFunction) target.valueParameters.filterTo(identitySet()) { it.defaultValue != null } else null
        val skippedAccessors = if (target is FirPropertyAccessor) {
            val prop = target.propertySymbol.fir
            listOfNotNull(prop.getter, prop.setter).filterTo(identitySet()) { it !== target }
        } else null
        val transformer = Bodies(skipped, controlFlow = true, stop = null, allowedClasses = ancestors, skippedParameters = skippedParameters, skippedAccessors = skippedAccessors)
        withFileAnalysisExceptionWrapping(file) { file.transform<FirFile, ResolutionMode>(transformer, ResolutionMode.ContextIndependent) }
        members += ownerMember
    }

    /**
     * Works out the types left out by what [file]'s classes, local ones and objects too, take from theirs above: the
     * compiler's checks compare an override with what it overrides, whose type they take as it stands. [file]'s bodies
     * are resolved.
     */
    fun inherited(file: FirFile) = file.accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            if (element is FirClass) lazyResolveToPhaseWithCallableMembersInSupertypes(element, session, FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE)
            element.acceptChildren(this)
        }
    })

    /**
     * Resolves the bodies of [file]'s members (functions, properties, constructors, initializers, of the file and its
     * classes) that [wanted] says, not yet resolved: enough to find what those use, never to check the file, whose control
     * flow is made of all its bodies in one pass ([isInParts]). False where it says none of them. [stop], asked before each,
     * ends it with a [java.util.concurrent.CancellationException]: those resolved by then stay so.
     */
    fun resolveBodiesOf(file: FirFile, stop: () -> Boolean = { false }, wanted: (FirDeclaration) -> Boolean): Boolean {
        val found = membersOf(file).filterTo(identitySet(), wanted)
        val any = found.isNotEmpty() || file.declarations.any { it is FirScript }
        if (any && file !in resolved) resolveBodies(file, found, stop)
        return any
    }

    /** The members of [file] and of its classes, those of a script left to it. */
    private fun membersOf(file: FirFile): List<FirDeclaration> {
        val out = ArrayList<FirDeclaration>()
        fun of(declarations: List<FirDeclaration>) {
            for (declaration in declarations) when (declaration) {
                is FirRegularClass -> of(declaration.declarations)
                is FirScript, is FirTypeAlias -> {}
                else -> out += declaration
            }
        }
        of(file.declarations)
        return out
    }

    /** Resolves the bodies of [file]'s members in [wanted] not yet resolved; where null, or in a script, whose statements are resolved in their order, all. */
    private fun resolveBodies(file: FirFile, wanted: Set<FirDeclaration>?, stop: () -> Boolean = { false }) {
        val all = wanted == null || file.declarations.any { it is FirScript }
        val (before, left) = membersOf(file).partition { it in members }
        val (resolving, others) = left.partition { all || it in wanted!! }
        if (!all && resolving.isEmpty()) return
        if (!all) for (member in resolving) if (member is FirCallableDeclaration) type(member)
        val transformer = Bodies(identitySet<FirDeclaration>().apply { addAll(before); addAll(others) }, controlFlow = all, stop = if (all) null else stop)
        withFileAnalysisExceptionWrapping(file) { file.transform<FirFile, ResolutionMode>(transformer, ResolutionMode.ContextIndependent) }
        members += resolving.filter { it !in transformer.left }
        if (all) resolved += file
        if (!all || before.isNotEmpty()) inParts += file
        if (transformer.left.isNotEmpty()) throw java.util.concurrent.CancellationException("the analysis was stopped")
    }

    /** Resolves a file's bodies but those of the members [skipped], as the compiler's body phase resolves a file; once [stop] says so, no further one of its members: those are [left]. */
    private inner class Bodies(
        private val skipped: Set<FirDeclaration>,
        private val controlFlow: Boolean,
        private val stop: (() -> Boolean)?,
        private val allowedClasses: Set<FirDeclaration>? = null,
        private val skippedParameters: Set<FirValueParameter>? = null,
        private val skippedAccessors: Set<FirPropertyAccessor>? = null,
    ) :
        FirBodyResolveTransformer(session, FirResolvePhase.BODY_RESOLVE, implicitTypeOnly = false, scopeSession, calculator) {
        override val buildCfgForFiles: Boolean get() = controlFlow

        val left = identitySet<FirDeclaration>()

        // How many of the members' bodies it is in: what is declared in one is resolved with it.
        private var depth = 0

        override fun transformRegularClass(regularClass: FirRegularClass, data: ResolutionMode) =
            if (depth == 0 && allowedClasses != null && regularClass !in allowedClasses) regularClass
            else super.transformRegularClass(regularClass, data)

        override fun transformValueParameter(valueParameter: FirValueParameter, data: ResolutionMode) =
            if (skippedParameters != null && valueParameter in skippedParameters) valueParameter
            else super.transformValueParameter(valueParameter, data)

        override fun transformPropertyAccessor(propertyAccessor: FirPropertyAccessor, data: ResolutionMode) =
            if (skippedAccessors != null && propertyAccessor in skippedAccessors) propertyAccessor
            else super.transformPropertyAccessor(propertyAccessor, data)

        private inline fun <T : FirDeclaration> member(member: T, resolve: () -> T): T {
            if (member in skipped) return member
            if (depth == 0 && stop != null && (left.isNotEmpty() || stop())) return member.also { left += it }
            depth++
            try { return resolve() } finally { depth-- }
        }

        override fun transformNamedFunction(namedFunction: FirNamedFunction, data: ResolutionMode) =
            member(namedFunction) { super.transformNamedFunction(namedFunction, data) }

        override fun transformProperty(property: FirProperty, data: ResolutionMode) =
            member(property) { super.transformProperty(property, data) }

        override fun transformField(field: FirField, data: ResolutionMode) =
            member(field) { super.transformField(field, data) }

        override fun transformConstructor(constructor: FirConstructor, data: ResolutionMode) =
            member(constructor) { super.transformConstructor(constructor, data) }

        override fun transformAnonymousInitializer(anonymousInitializer: FirAnonymousInitializer, data: ResolutionMode) =
            member(anonymousInitializer) { super.transformAnonymousInitializer(anonymousInitializer, data) }

        override fun transformEnumEntry(enumEntry: FirEnumEntry, data: ResolutionMode) =
            member(enumEntry) { super.transformEnumEntry(enumEntry, data) }
    }

    override fun startResolvingPhase(phase: FirResolvePhase) {}
    override fun finishResolvingPhase(phase: FirResolvePhase) {}

    override fun lazyResolveToPhase(element: FirElementWithResolveState, toPhase: FirResolvePhase) {
        if (toPhase >= FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE && element is FirCallableDeclaration) type(element)
    }

    override fun lazyResolveToPhaseWithCallableMembers(clazz: FirClass, toPhase: FirResolvePhase) {
        if (toPhase >= FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE) for (member in clazz.declarations) if (member is FirCallableDeclaration) type(member)
    }

    override fun lazyResolveToPhaseWithCallableMembersInSupertypes(clazz: FirClass, useSiteSession: FirSession, toPhase: FirResolvePhase) {
        if (toPhase < FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE) return
        lazyResolveToPhaseWithCallableMembers(clazz, toPhase)
        for (type in lookupSuperTypes(clazz.symbol, lookupInterfaces = true, deep = true, useSiteSession)) {
            type.toClassSymbol(useSiteSession)?.let { lazyResolveToPhaseWithCallableMembers(it.fir, toPhase) }
        }
    }

    override fun lazyResolveBoundsToPhaseWithCallableMembersInSupertypes(typeParameter: FirTypeParameter, useSiteSession: FirSession, toPhase: FirResolvePhase) {
        if (toPhase < FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE) return
        for (bound in typeParameter.symbol.resolvedBounds) {
            bound.coneType.toClassSymbol(useSiteSession)?.let { lazyResolveToPhaseWithCallableMembersInSupertypes(it.fir, useSiteSession, toPhase) }
        }
    }

    override fun lazyResolveToPhaseRecursively(element: FirElementWithResolveState, toPhase: FirResolvePhase) {
        if (element is FirClass) lazyResolveToPhaseWithCallableMembers(element, toPhase) else lazyResolveToPhase(element, toPhase)
    }

    private fun <T : Any> identitySet(): MutableSet<T> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    companion object {
        /** Gives [session] its lazy resolution, over [scopeSession], once the phases before the implicit types' have run. */
        @OptIn(SessionConfiguration::class)
        fun of(session: FirSession, scopeSession: ScopeSession): KotlinLazyResolution =
            KotlinLazyResolution(session, scopeSession).also { session.register(FirLazyDeclarationResolver::class, it) }
    }
}
