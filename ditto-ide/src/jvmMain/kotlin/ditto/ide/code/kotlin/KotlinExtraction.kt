@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinExtractFunction.Options
import ditto.ide.code.kotlin.KotlinExtractFunction.Selection
import ditto.ide.code.kotlin.KotlinIntentions.Analysis
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.KtRealSourceElementKind
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.resolve.typeParameterSymbol
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.expressions.FirAnnotation
import org.jetbrains.kotlin.fir.expressions.FirCollectionLiteral
import org.jetbrains.kotlin.fir.expressions.FirGetClassCall
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.declarations.FirControlFlowGraphOwner
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.utils.isCompanion
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirBreakExpression
import org.jetbrains.kotlin.fir.expressions.FirContinueExpression
import org.jetbrains.kotlin.fir.expressions.FirErrorExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirJump
import org.jetbrains.kotlin.fir.expressions.FirLoop
import org.jetbrains.kotlin.fir.expressions.FirImplicitInvokeCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirResolvedQualifier
import org.jetbrains.kotlin.fir.expressions.classId
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirThrowExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.references.FirReference
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.references.FirThisReference
import org.jetbrains.kotlin.fir.resolve.dfa.cfg.*
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.substitution.substitutorByMap
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.resolve.toSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.scopes.impl.typeAliasConstructorInfo
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.types.TypeApproximatorConfiguration
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelector
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelectorOrThis
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType
import org.jetbrains.kotlin.psi.psiUtil.parents
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf
import org.jetbrains.kotlin.types.AbstractTypeChecker
import org.jetbrains.kotlin.util.OperatorNameConventions

/**
 * One extraction of [KotlinExtractFunction]: IntelliJ's `ExtractionData` with its analysis (`ExtractionDataAnalyzer`,
 * `inferParametersInfo`, `ControlFlowBuilder`) and its generator (`ExtractFunctionGenerator`), over the IDE's analysis
 * of the file and of the file with the code copied beside its new place.
 */
internal class KotlinExtraction(
    private val resolved: KotlinAnalysis.Resolved,
    private val selection: Selection,
    private val analyse: (String) -> KotlinAnalysis.Resolved?,
    private val options: Options,
    shared: KotlinExtraction? = null,
) {
    private val file = resolved.file
    private val text = file.text
    private val session = resolved.session
    private val elements = selection.elements
    private val sibling = selection.sibling
    private val insertBefore = selection.insertBefore
    private val start = selection.range.first
    private val end = selection.range.last + 1
    private val code = text.substring(start, end)
    private val commonParent: KtElement = (elements.singleOrNull() ?: PsiTreeUtil.findCommonParent(elements)) as KtElement
    private val analysis = Analysis(resolved)
    private val typeText = KotlinTypeText(resolved)
    /** What the analysis has of each name: one for the file, shared by the extractions of its duplicates. */
    internal val index: Index = shared?.index ?: Index(resolved)

    private fun inside(e: PsiElement?): Boolean =
        e != null && e.containingFile === file && e.textRange.startOffset >= start && e.textRange.endOffset <= end

    // --- The code copied beside its new place (`createTemporaryCodeBlock`) --------------------------------------------

    private val prefix = "fun __dittoExtracted__() {\n"
    private val insertAt = if (insertBefore) sibling.textRange.startOffset else sibling.textRange.endOffset
    private val inserted = (if (insertBefore) "" else "\n") + prefix + code + "\n}\n"
    private val bodyAt = insertAt + inserted.indexOf(prefix) + prefix.length

    /** An offset of the copy's text in the file's own, or null in what the copy adds. */
    private fun fromCopy(o: Int): Int? = when {
        o < insertAt -> o
        o >= bodyAt && o < bodyAt + code.length -> o - bodyAt + start
        o >= insertAt + inserted.length -> o - inserted.length
        else -> null
    }

    // --- Running it ---------------------------------------------------------------------------------------------------

    fun run(): KotlinExtractFunction.Result {
        val modified = modifiedVariables(withInitializer = true)
        val copyText = text.substring(0, insertAt) + inserted + text.substring(insertAt)
        val copy = analyse(copyText) ?: return refused(KotlinExtractFunction.NO_CONTAINER)
        this.copy = copy
        val info = inferParameters(copy, modified.keys)
        info.error?.let { return refused(it) }

        val nonLocal = localDeclarationsUsedOutside()
        val (toCopy, toReport) = nonLocal.partition { it is KtProperty && it.isLocal }
        if (toReport.isNotEmpty()) {
            return refused(KotlinExtractFunction.USED_OUTSIDE, toReport.map { render(it) }.distinct().sorted())
        }
        val messages = ArrayList<String>()
        val accessedAfter = variablesAccessedAfterwards()
        val modifiedForFlow = modified.filterKeys { it in accessedAfter }
        val output = outputDescriptor()
        val outParameters = info.parameters.filter { it.mirrorVarName != null && (it.origin as? KtNamedDeclaration)?.name in modifiedForFlow }
        var (flow, flowMessage) = controlFlow(output, modifiedForFlow, outParameters, toCopy.map { it as KtProperty })
        flowMessage?.let { messages += it }
        val returnType = flow.returnType()
        extractable(returnType, info)
        if (info.nonDenotable.isNotEmpty()) {
            return refused(KotlinExtractFunction.NOT_DENOTABLE, info.nonDenotable.map { renderType(it) }.sorted())
        }
        commonParent.getStrictParentOfType<KtDeclaration>()?.let { enclosing -> outOfScope(enclosing, flow)?.let { messages += it } }
        flow.jump?.after?.let { after ->
            after.accept(object : KtTreeVisitorVoid() {
                override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                    info.byReference[expression]?.firstOrNull()?.let { it.refCount-- }
                }
            })
        }
        val parameters = info.parameters.filterTo(LinkedHashSet()) { it.refCount > 0 }
        val receivers = parameters.filter { it.receiverCandidate }
        val receiver = receivers.singleOrNull()
        receiver?.let { parameters.remove(it) }
        if (messages.isNotEmpty()) flow = flow.copy(outputs = flow.outputs.filterNot { it is Output.Jump || it is Output.Value })
        val names = functionNames(returnType)
        val duplicates = if (options.processDuplicates) duplicates(parameters.filterNot { it.contextParameter }, flow) else emptyList()
        val extraction = Generated(
            names, parameters.toList(), receiver, info.typeParameters.sortedBy { it.declaration.name ?: "" }, info.replacements, flow, returnType, duplicates,
        )
        val (made, read) = generate(extraction, names.first())
        return KotlinExtractFunction.Result(made, messages.map { it.trimEnd() }, read)
    }

    // --- The same code elsewhere (`findDuplicates`) --------------------------------------------------------------------

    /** Code the same as the code extracted, which the function is called in place of too, with its control flow and the arguments it passes. */
    class Duplicate(val elements: List<KtExpression>, val start: Int, val end: Int, val flow: Flow, val arguments: List<String>)

    /**
     * `findDuplicates`: the code's matches in what holds the function's sibling (`getOccurrenceContainer`), each apart
     * from the code itself, that give back what the code does (`getControlFlowIfMatched`).
     */
    private fun duplicates(parameters: List<Parameter>, flow: Flow): List<Duplicate> {
        val origins = parameters.map { it.origin ?: return emptyList() }
        val scope = sibling.parent as? KtElement ?: return emptyList()
        val out = ArrayList<Duplicate>()
        for (match in KotlinSemanticMatch(resolved, index).matches(elements, origins, scope)) {
            val first = match.elements.first().textRange.startOffset
            val last = match.elements.last().textRange.endOffset
            // `TextRange.intersects`: ranges that touch intersect.
            if (maxOf(first, start) <= minOf(last, end)) continue
            val expressions = match.elements.filterIsInstance<KtExpression>()
            if (expressions.size != match.elements.size) continue
            val arguments = origins.map { match.arguments.getValue(it) }
            val other = KotlinExtraction(resolved, KotlinExtractFunction.Selection(first until last, expressions, sibling, insertBefore), analyse, options, this)
            val matched = other.matchedFlow(parameters, arguments, flow) ?: continue
            out += Duplicate(expressions, first, last, matched, arguments.map { it.text })
        }
        return out
    }

    /** This code's control flow, where it gives back as many values as [pattern] does, or none; null where it cannot be extracted. */
    private fun matchedFlow(parameters: List<Parameter>, arguments: List<KtElement>, pattern: Flow): Flow? {
        val (toCopy, toReport) = localDeclarationsUsedOutside().partition { it is KtProperty && it.isLocal }
        if (toReport.isNotEmpty()) return null
        val accessedAfter = variablesAccessedAfterwards()
        val modified = modifiedVariables(withInitializer = true).filterKeys { it in accessedAfter }
        val outParameters = parameters.zip(arguments)
            .filter { (p, a) -> p.mirrorVarName != null && a is KtSimpleNameExpression && a.getReferencedName() in modified }.map { it.first }
        val (flow, message) = controlFlow(outputDescriptor(), modified, outParameters, toCopy.map { it as KtProperty })
        if (message != null) return null
        return flow.takeIf { it.outputs.isEmpty() || it.outputs.size == pattern.outputs.size }
    }

    private fun refused(message: String, details: List<String> = emptyList()) =
        KotlinExtractFunction.Result(null, listOf(if (details.isEmpty()) message else message + "\n\n" + details.joinToString("\n")))

    // --- What the code reads (`inferParametersInfo`, `getBrokenReferencesInfo`) --------------------------------------

    /** IntelliJ's `MutableParameter`. */
    inner class Parameter(
        val argumentText: String,
        val origin: PsiElement?,
        val receiverCandidate: Boolean,
        val originalType: ConeKotlinType,
        /** A context parameter (`context(a: A)`), which the call passes by the context it is in, not as an argument. */
        val contextParameter: Boolean = false,
    ) {
        var refCount = 0
        var currentName: String? = null
        val name: String get() = currentName!!
        var mirrorVarName: String? = null
        val nameForRef: String get() = mirrorVarName ?: name
        val subtypeOf = ArrayList<ConeKotlinType>()

        val type: ConeKotlinType by lazy { candidates().firstOrNull() ?: originalType }

        private fun applicable(t: ConeKotlinType) = subtypeOf.all { AbstractTypeChecker.isSubtypeOf(session.typeContext, t, it) }

        private fun candidates(): List<ConeKotlinType> {
            val set = LinkedHashSet<ConeKotlinType>()
            val original = originalType
            if (original is ConeFlexibleType) {
                if (applicable(original.upperBound)) set += original.upperBound
                if (applicable(original.lowerBound)) set += original.lowerBound
            } else set += original
            val nullables = original is ConeFlexibleType && original.lowerBound.isMarkedNullable != original.upperBound.isMarkedNullable && set.size > 1
            for (s in supertypes(original).filter(::applicable)) {
                if (nullables) set += s.withNullability(false, session.typeContext)
                set += s
            }
            return set.filter { !isAnonymous(it) && resolvable(it, sibling, null) }
        }
    }

    class TypeParameter(val declaration: KtTypeParameter, val constraints: List<KtTypeConstraint>)

    /** A reference's replacement in the function's body: by a parameter, prefixed with one, or by a qualified name. */
    sealed class Replacement {
        class Rename(val parameter: KotlinExtraction.Parameter) : Replacement()
        class AddPrefix(val parameter: KotlinExtraction.Parameter) : Replacement()
        class Qualify(val text: String) : Replacement()
    }

    inner class ParametersInfo {
        var error: String? = null
        val byReference = LinkedHashMap<KtSimpleNameExpression, MutableList<Parameter>>()
        val parameters = LinkedHashSet<Parameter>()
        val typeParameters = LinkedHashSet<TypeParameter>()
        val typeParameterDeclarations = HashSet<KtTypeParameter>()
        val nonDenotable = ArrayList<ConeKotlinType>()
        val replacements = LinkedHashMap<KtSimpleNameExpression, MutableList<Replacement>>()

        fun addTypeParameter(p: KtTypeParameter) {
            if (typeParameterDeclarations.add(p)) typeParameters += TypeParameter(p, constraintsOf(p))
        }
    }

    private class Broken(val copy: KtSimpleNameExpression, val original: KtSimpleNameExpression, val symbol: FirBasedSymbol<*>, val declaration: PsiElement?, val smartCast: ConeKotlinType?)

    private fun inferParameters(copy: KotlinAnalysis.Resolved, modifiedVariables: Set<String>): ParametersInfo {
        val info = ParametersInfo()
        val byParameter = LinkedHashMap<Pair<Any?, Any?>, Parameter>()
        val copyIndex = Index(copy)
        for (broken in brokenReferences(copy, copyIndex)) {
            val ref = broken.original
            val selector = (ref.parent as? KtCallExpression) ?: ref
            if ((selector.parent as? KtQualifiedExpression)?.receiverExpression is KtSuperExpression) {
                info.error = KotlinExtractFunction.SUPER_CALL
                return info
            }
            register(info, broken, byParameter)
        }
        val validator = KotlinIntroduceVariable.Validator(resolved, commonParent)
        val taken = HashSet<String>()
        for ((key, parameter) in byParameter) {
            if (!extractable(parameter.type, info)) continue
            if (parameter.currentName == null) {
                parameter.currentName = KotlinIntroduceVariable.typeNames(resolved, parameter.type).map { KotlinIntroduceVariable.byName(it) { n -> validator.valid(n) } }.firstOrNull()
            }
            parameter.currentName = parameter.currentName?.let { unique(it, taken) } ?: "receiver"
            val originName = (key.first as? PsiElement)?.let { (it as? KtNamedDeclaration)?.name } ?: (parameter.origin as? KtNamedDeclaration)?.name
            parameter.mirrorVarName = if (originName != null && originName in modifiedVariables) KotlinIntroduceVariable.byName(parameter.name) { validator.valid(it) } else null
            info.parameters += parameter
        }
        for ((declaration, type) in missingContexts(copy, info.parameters)) {
            val name = (declaration as? KtParameter)?.name ?: "_"
            val parameter = Parameter(name, declaration, false, type, contextParameter = true)
            parameter.refCount++
            parameter.currentName = if (name == "_") name else unique(name, taken)
            info.parameters += parameter
        }
        for (p in info.typeParameters.toList()) {
            val bounds = listOfNotNull(p.declaration.extendsBound) + p.constraints.mapNotNull { it.boundTypeReference }
            for (bound in bounds) resolved.types[bound]?.let { extractable(it, info) }
        }
        return info
    }

    /**
     * The context parameters the code's calls take from what is round it, which they have not where the function goes
     * (`unknownContextParameters`: `NO_CONTEXT_ARGUMENT` in the copy), each by the declaration of the one called and its
     * type there; a type once, and none a context parameter the code reads already passes.
     */
    private fun missingContexts(copy: KotlinAnalysis.Resolved, explicit: Collection<Parameter>): Collection<Pair<PsiElement?, ConeKotlinType>> {
        val out = LinkedHashMap<String, Pair<PsiElement?, ConeKotlinType>>()
        for (original in namesIn()) {
            val copied = copyNameAt(copy, original.textRange.startOffset - start + bodyAt, original.textLength) ?: continue
            val call = (copied.parent as? KtCallExpression)?.takeIf { it.calleeExpression === copied } ?: copied
            val at = setOf(copied.textRange.startOffset, call.textRange.startOffset)
            if (copy.diagnostics.none { d -> d.name == "NO_CONTEXT_ARGUMENT" && d.ranges.any { it.startOffset in at } }) continue
            val access = index.access[original] ?: continue
            val callee = (access.calleeReference as? FirResolvedNamedReference)?.resolvedSymbol as? FirCallableSymbol<*> ?: continue
            for ((parameter, argument) in callee.contextParameterSymbols.zip(access.contextArguments)) {
                val reads = when (val reference = (argument as? FirQualifiedAccessExpression)?.calleeReference) {
                    is FirResolvedNamedReference -> reference.resolvedSymbol
                    is FirThisReference -> reference.boundSymbol as FirBasedSymbol<*>?
                    else -> null
                }
                if (reads != null && inside(psiOf(reads))) continue
                val declared = parameter.resolvedReturnType
                val type = if (declared is ConeTypeParameterType) argument.resolvedType else declared
                if (explicit.any { it.contextParameter && AbstractTypeChecker.isSubtypeOf(session.typeContext, it.type, type) }) continue
                out.putIfAbsent(typeText.renderQualified(type), psiOf(parameter) to type)
            }
        }
        return out.values
    }

    /** `UniqueNameGenerator.generateUniqueName`. */
    private fun unique(name: String, taken: MutableSet<String>): String {
        var candidate = name
        var i = 2
        while (candidate in taken) candidate = name + i++
        taken += candidate
        return candidate
    }

    private fun brokenReferences(copy: KotlinAnalysis.Resolved, copyIndex: Index): List<Broken> {
        val out = ArrayList<Broken>()
        val smartCastRoots = ArrayList<String>()
        fun smartCastOf(target: KtExpression): ConeKotlinType? {
            val cast = if (target in resolved.smartCasts) resolved.smartCastTypes[target] else null
            val key = target.text.filterNot { it.isWhitespace() }
            return when {
                cast == null -> { smartCastRoots += key; null }
                key in smartCastRoots -> null
                else -> cast
            }
        }
        for (original in namesIn()) {
            // The receiver of a smart-cast qualified expression goes with it (`encodeReferences`).
            val outer = original.parent as? KtQualifiedExpression
            if (outer != null && outer.receiverExpression === original && outer in resolved.smartCasts) continue
            val symbol = symbolOf(resolved, index, original) ?: continue
            val declaration = psiOf(symbol)
            val copied = copyNameAt(copy, original.textRange.startOffset - start + bodyAt, original.textLength) ?: continue
            val parent = copied.parent
            val smartCast: ConeKotlinType?
            val qualified = copied.getQualifiedExpressionForSelector()
            if (qualified != null) {
                val target = original.parent as KtExpression
                smartCast = smartCastOf(target)
                val access = index.access[original]
                val dispatch = access?.dispatchReceiver?.let(::receiverOf)
                val companion = ((dispatch as? Receiver.Implicit)?.bound as? FirRegularClassSymbol)?.fir?.isCompanion == true
                val both = access?.dispatchReceiver != null && access.extensionReceiver != null
                val skip = smartCast == null && !companion && qualified.receiverExpression !is KtSuperExpression
                if (skip && !both) continue
            } else {
                val callable = copied.parents.filterIsInstance<KtCallableReferenceExpression>().firstOrNull()
                if (callable != null && PsiTreeUtil.isAncestor(callable.callableReference, copied, false)) continue
                if (declaration is KtProperty && parent is KtCallExpression && parent.calleeExpression == copied && parent.getQualifiedExpressionForSelector() != null) continue
                smartCast = smartCastOf(original)
            }
            if (parent is KtUserType && (parent.parent as? KtUserType)?.qualifier == parent) continue
            val copySymbol = symbolOf(copy, copyIndex, copied)
            // A name the copy reads with an error (`hasResolveErrors`) is broken though it names the same thing.
            val unresolved = copy.diagnostics.any { d -> (d.name == "UNRESOLVED_REFERENCE" || d.name == "UNRESOLVED_REFERENCE_WRONG_RECEIVER") && d.ranges.any { it.startOffset == copied.textRange.startOffset } }
            val bad = unresolved || copySymbol == null || key(copySymbol, copy.file, ::fromCopy) != key(symbol, file) { it }
            if ((bad || smartCast != null) && !inside(declaration)) out += Broken(copied, original, symbol, declaration, smartCast)
        }
        return out
    }

    /** The names in the code that refer to something, in order (labels left out). */
    private fun namesIn(): List<KtSimpleNameExpression> {
        val out = ArrayList<KtSimpleNameExpression>()
        for (e in elements) e.accept(object : KtTreeVisitorVoid() {
            override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                if (expression !is KtLabelReferenceExpression) out += expression
                super.visitSimpleNameExpression(expression)
            }
        })
        return out
    }

    private fun copyNameAt(copy: KotlinAnalysis.Resolved, offset: Int, length: Int): KtSimpleNameExpression? =
        copy.file.findElementAt(offset)?.parentsWithSelf?.takeWhile { it.textRange.startOffset == offset }
            ?.firstOrNull { it is KtSimpleNameExpression && it.textLength == length && it !is KtLabelReferenceExpression } as? KtSimpleNameExpression

    /**
     * The parameter (or the receiver) a broken reference makes, by [access], the read or call it is the name of; a
     * variable called (`foo()`, an implicit `invoke`) is read, and its `invoke`'s receiver left out is the [receiverOnly] one.
     */
    private fun register(
        info: ParametersInfo, broken: Broken, byParameter: MutableMap<Pair<Any?, Any?>, Parameter>,
        access: FirQualifiedAccessExpression? = index.access[broken.original], receiverOnly: Boolean = false,
    ) {
        if (access is FirImplicitInvokeCall && !receiverOnly) {
            (access.explicitReceiver as? FirQualifiedAccessExpression)?.let { register(info, broken, byParameter, it) }
            register(info, broken, byParameter, access, receiverOnly = true)
            return
        }
        val ref = broken.original
        val declaration = broken.declaration
        val called = (access?.calleeReference as? FirResolvedNamedReference)?.resolvedSymbol
        val dispatch = access?.dispatchReceiver?.let(::receiverOf)
        val extension = access?.extensionReceiver?.let(::receiverOf)
        val toExtract = (extension as? Receiver.SmartCast) ?: (extension as? Receiver.Implicit) ?: dispatch
        val receiverSymbol = (((toExtract as? Receiver.SmartCast)?.original ?: toExtract) as? Receiver.Implicit)?.bound
        if (receiverSymbol != null && inside(psiOf(receiverSymbol))) return
        if (receiverOnly && receiverSymbol == null) return
        val thisSymbol = (receiverSymbol as? FirReceiverParameterSymbol)?.containingDeclarationSymbol ?: receiverSymbol
        val thisPsi = thisSymbol?.let(::psiOf)
        val hasThisReceiver = thisSymbol != null && (access?.extensionReceiver != null || thisPsi?.containingFile === file)
        val thisExpr = ref.parent as? KtThisExpression

        val classifier = referencedClassifier(thisSymbol, broken, called)
        if (classifier != null) {
            qualify(classifier, info, declaration, ref)
            return
        }
        val extractThis = (hasThisReceiver && broken.smartCast == null) || thisExpr != null
        val ordinary = declaration is KtDestructuringDeclarationEntry || declaration is KtProperty || declaration is KtParameter || declaration is KtFunctionLiteral
        val functionRef = options.captureLocalFunctions && ref.getReferencedName() == (declaration as? KtNamedFunction)?.name && (declaration as? KtNamedFunction)?.isLocal == true
        // A written `this` of an extension's receiver is the same receiver as the one left out: its function.
        val written = (broken.symbol as? FirReceiverParameterSymbol)?.containingDeclarationSymbol?.takeIf { thisExpr != null }?.let(::psiOf)
        val element = (if (extractThis) thisPsi ?: written else null) ?: declaration
        if (!extractThis && !ordinary && !functionRef || receiverOnly && !extractThis) return
        val expression = argumentExpression(ref, toExtract, broken.smartCast)
        val elementKey: Any? = element ?: key(broken.symbol, file) { it }
        // A name written in backticks is the same name (`ParameterWithReference`: the reference's target).
        val refKey: Any? = if (extractThis) null else (expression ?: ref).text.filterNot { it.isWhitespace() || it == '`' }
        val parameter = byParameter.getOrPut(elementKey to refKey) {
            val argument = argumentText(hasThisReceiver, extractThis, functionRef, element, thisExpr ?: ref, declaration)
            // An assigned name has no type of its own as an expression: the variable's.
            val type = (if (functionRef) functionType(broken.symbol) else null)
                ?: (if (expression != null) typeOf(expression) ?: (broken.symbol as? FirVariableSymbol<*>)?.takeIf { expression === ref }?.resolvedReturnType else toExtract?.type)
                ?: nullableAny()
            Parameter(argument, element, extractThis, type, contextParameter = !extractThis && declaration is KtParameter && declaration.isContextParameter)
        }
        if (ordinary && !extractThis) expression?.let(::expectedType)?.let { parameter.subtypeOf += it }
        parameter.refCount++
        if (!extractThis) parameter.currentName = (declaration as? KtNamedDeclaration)?.nameIdentifier?.text
        info.byReference.getOrPut(ref) { ArrayList() } += parameter
        val replacement = if (hasThisReceiver && extractThis) Replacement.AddPrefix(parameter) else Replacement.Rename(parameter)
        info.replacements.getOrPut(ref) { ArrayList() } += replacement
    }

    private fun typeOf(e: KtExpression): ConeKotlinType? =
        (if (e in resolved.smartCasts) resolved.smartCastTypes[e] else null) ?: analysis.typeOf(e) ?: (e as? KtThisExpression)?.let { index.thisTypes[it.instanceReference] }

    /** A local function's type, as a parameter that takes it (`R.(A) -> C`). */
    private fun functionType(symbol: FirBasedSymbol<*>): ConeKotlinType? {
        val function = symbol as? FirNamedFunctionSymbol ?: return null
        val receiver = function.resolvedReceiverType
        val parameters = listOfNotNull(receiver) + function.valueParameterSymbols.map { it.resolvedReturnType }
        val id = ClassId(FqName("kotlin"), Name.identifier("Function${parameters.size}"))
        val attributes = if (receiver != null) ConeAttributes.WithExtensionFunctionType else ConeAttributes.Empty
        return id.constructClassLikeType((parameters + function.resolvedReturnType).toTypedArray(), false, attributes)
    }

    private fun nullableAny() = StandardClassIds.Any.constructClassLikeType(emptyArray(), true)

    private fun argumentExpression(ref: KtSimpleNameExpression, receiver: Receiver?, smartCast: ConeKotlinType?): KtExpression? = when {
        receiver is Receiver.Explicit -> receiver.psi?.let { if (smartCast != null) it.parent as? KtExpression else it }
        receiver is Receiver.SmartCast && receiver.original is Receiver.Explicit -> (receiver.original as Receiver.Explicit).psi
        receiver != null && smartCast == null -> null
        else -> (ref.parent as? KtThisExpression) ?: ref
    }

    private fun argumentText(hasThisReceiver: Boolean, extractThis: Boolean, functionRef: Boolean, element: PsiElement?, argument: KtExpression, declaration: PsiElement?): String {
        var text = if (hasThisReceiver && extractThis) {
            val label = when (element) {
                is KtFunctionLiteral -> lambdaLabel(element)
                is KtNamedDeclaration -> element.name
                else -> null
            }
            "this" + (label?.let { "@$it" } ?: "")
        } else {
            val e = argument.getQualifiedExpressionForSelectorOrThis()
            if (e is KtOperationReferenceExpression) {
                OperatorNameConventions.let { e.operationSignTokenType?.let { t -> org.jetbrains.kotlin.types.expressions.OperatorConventions.getNameForOperationSymbol(t)?.asString() } } ?: e.getReferencedName()
            } else e.text
        }
        if (functionRef) text = ((declaration as KtCallableDeclaration).receiverTypeReference?.text ?: "") + "::" + text
        return text
    }

    /** A lambda's label: its own, or the name of the call it is the argument of (`findLabelAndCall`). */
    private fun lambdaLabel(literal: KtFunctionLiteral): String? {
        val lambda = literal.parent as? KtLambdaExpression ?: return null
        (lambda.parent as? KtLabeledExpression)?.getLabelName()?.let { return it }
        val argument = lambda.parent as? KtValueArgument ?: (lambda.parent as? KtLambdaArgument) ?: return null
        val call = argument.parents.filterIsInstance<KtCallExpression>().firstOrNull() ?: return null
        return (call.calleeExpression as? KtSimpleNameExpression)?.getReferencedName()
    }

    /** `getReferencedClassifierSymbol`: the object, enum, type parameter or class a reference stands for, which a qualified name replaces. */
    private fun referencedClassifier(thisSymbol: FirBasedSymbol<*>?, broken: Broken, called: FirBasedSymbol<*>?): FirBasedSymbol<*>? {
        if (called is FirNamedFunctionSymbol && broken.declaration is KtConstructor<*>) return null
        val referenced = thisSymbol ?: broken.symbol
        return when (referenced) {
            is FirClassSymbol<*> -> when {
                referenced.classKind == ClassKind.OBJECT || referenced.classKind == ClassKind.ENUM_CLASS -> referenced
                // A class's name read as a value is its companion object.
                (broken.original.parent as? KtQualifiedExpression)?.receiverExpression === broken.original &&
                    (referenced as? FirRegularClassSymbol)?.resolvedCompanionObjectSymbol != null -> (referenced as FirRegularClassSymbol).resolvedCompanionObjectSymbol
                broken.original.parents.any { it is KtTypeReference } || called is FirConstructorSymbol -> referenced
                else -> null
            }
            is FirTypeParameterSymbol -> referenced
            is FirConstructorSymbol -> referenced.resolvedReturnType.toRegularClassSymbol(session)
            is FirTypeAliasSymbol -> null
            else -> null
        }
    }

    private fun qualify(classifier: FirBasedSymbol<*>, info: ParametersInfo, declaration: PsiElement?, ref: KtSimpleNameExpression) {
        if (classifier is FirTypeParameterSymbol) {
            val p = psiOf(classifier) as? KtTypeParameter ?: return
            val owner = p.parents.firstOrNull { it is KtTypeParameterListOwner }
            if (owner == null || !PsiTreeUtil.isAncestor(owner, sibling, true)) info.addTypeParameter(p)
            return
        }
        if (classifier !is FirClassSymbol<*>) return
        val classId = classifier.classId
        if (classId.isLocal) {
            info.nonDenotable += classifier.constructType(emptyArray(), false)
            return
        }
        val name = if (broken(ref) is FirConstructorSymbol) null else when (declaration) {
            is KtConstructor<*>, is KtClassOrObject -> null
            is KtPropertyAccessor -> declaration.property.name
            is KtNamedDeclaration -> declaration.name
            else -> (broken(ref) as? FirCallableSymbol<*>)?.name?.asString()
        }
        val qualifier = qualifiedName(classId)
        info.replacements.getOrPut(ref) { ArrayList() } += Replacement.Qualify(if (name != null) "$qualifier.$name" else qualifier)
    }

    private fun broken(ref: KtSimpleNameExpression): FirBasedSymbol<*>? = symbolOf(resolved, index, ref)

    /** A class as the extracted code writes it, shortened as IntelliJ's reference shortener shortens it. */
    private fun qualifiedName(classId: ClassId): String = typeText.render(classId.constructClassLikeType(emptyArray(), false))

    // --- Types the function may name (`processTypeIfExtractable`, `isResolvableInScope`) ------------------------------

    /** Whether [type] and its arguments can be written beside the sibling; the type parameters it names are added. */
    private fun extractable(type: ConeKotlinType, info: ParametersInfo): Boolean {
        var ok = true
        for (t in referencedTypes(type)) if (!resolvable(t, sibling, info)) { info.nonDenotable += t; ok = false }
        return ok
    }

    private fun referencedTypes(type: ConeKotlinType): List<ConeKotlinType> {
        val out = ArrayList<ConeKotlinType>()
        val seen = HashSet<ConeKotlinType>()
        fun visit(t: ConeKotlinType) {
            if (!seen.add(t)) return
            if (t is ConeClassLikeType) for (a in t.typeArguments) (a as? ConeKotlinTypeProjection)?.type?.let(::visit) ?: (a as? ConeKotlinType)?.let(::visit)
            out += t
        }
        visit(type)
        return out
    }

    /** `getUnResolvableInScope` is null: [type] names only what [scope] sees. */
    private fun resolvable(type: ConeKotlinType, scope: PsiElement, info: ParametersInfo?): Boolean {
        when (type) {
            is ConeTypeParameterType -> {
                val p = psiOf(type.lookupTag.typeParameterSymbol) as? KtTypeParameter
                if (p != null) {
                    val owner = p.parents.firstOrNull { it is KtTypeParameterListOwner }
                    if (owner == null || !PsiTreeUtil.isAncestor(owner, scope, true)) info?.addTypeParameter(p)
                }
                return true
            }
            is ConeErrorType -> return false
            is ConeIntersectionType -> return false
            is ConeDefinitelyNotNullType -> return resolvable(type.original, scope, info)
            is ConeClassLikeType -> {
                val symbol = type.lookupTag.toSymbol(session)
                if (symbol is FirAnonymousObjectSymbol) return symbol.resolvedSuperTypes.all { resolvable(it, scope, info) }
                val classId = type.lookupTag.classId
                if (classId.isLocal || symbol == null) return false
                if (!visible(symbol, scope)) return false
                return type.typeArguments.all { a -> ((a as? ConeKotlinTypeProjection)?.type ?: (a as? ConeKotlinType))?.let { resolvable(it, scope, info) } ?: true }
            }
            else -> return true
        }
    }

    /**
     * Whether a class (each class round it) is visible at [scope]: a private one only inside what declares it, which
     * [scope] may be (IntelliJ's use-site visibility checker counts the declaration it is at among those it is in).
     */
    private fun visible(symbol: FirClassLikeSymbol<*>, scope: PsiElement): Boolean {
        var s: FirClassLikeSymbol<*>? = symbol
        while (s != null) {
            if (s.resolvedStatus.visibility == Visibilities.Private) {
                val psi = psiOf(s) ?: return false
                val holder = psi.parent?.let { if (it is KtClassBody) it.parent else it } ?: return false
                if (holder is KtFile) { if (holder !== file) return false } else if (!PsiTreeUtil.isAncestor(holder, scope, false)) return false
            }
            val outer = s.classId.outerClassId ?: break
            s = session.symbolProvider.getClassLikeSymbolByClassId(outer)
        }
        return true
    }

    private fun isAnonymous(t: ConeKotlinType) = t is ConeClassLikeType && t.lookupTag.toSymbol(session) is FirAnonymousObjectSymbol

    /** `allSupertypes`, nearest first. */
    private fun supertypes(type: ConeKotlinType): List<ConeKotlinType> {
        val out = LinkedHashSet<ConeKotlinType>()
        val nullable = type.isMarkedNullable
        fun visit(t: ConeKotlinType) {
            val lower = KotlinIntroduceVariable.lowerBound(t)
            val direct: List<ConeKotlinType> = when (lower) {
                is ConeClassLikeType -> {
                    val symbol = lower.lookupTag.toSymbol(session) as? FirClassSymbol<*> ?: return
                    val parameters = symbol.typeParameterSymbols
                    val substitutor = if (parameters.isEmpty()) null else substitutorByMap(
                        parameters.zip(lower.typeArguments).mapNotNull { (p, a) -> ((a as? ConeKotlinTypeProjection)?.type ?: (a as? ConeKotlinType))?.let { p to it } }.toMap(), session,
                    )
                    symbol.resolvedSuperTypes.map { substitutor?.substituteOrSelf(it) ?: it }
                }
                is ConeTypeParameterType -> lower.lookupTag.typeParameterSymbol.resolvedBounds.map { it.coneType }
                else -> emptyList()
            }
            for (d in direct) {
                val n = d.withNullability(nullable, session.typeContext)
                if (out.add(n)) visit(n)
            }
        }
        visit(type)
        return out.toList()
    }

    /** `approximateWithResolvableType`: [type], or its nearest supertype the scope can write. */
    private fun approximateResolvable(original: ConeKotlinType?, scope: PsiElement): ConeKotlinType? {
        if (original == null) return null
        // An expression's type as the analysis API gives it: its captured types approximated (`KClass<out Any>`), and a
        // Java platform type (`String!`) as its nullable bound, as IntelliJ writes what a Java method of unknown
        // nullability returns (`String?`); its type arguments stay as they are written (`Map.Entry<Boolean, Boolean>`).
        val approximated = session.typeApproximator.approximateToSuperType(original, TypeApproximatorConfiguration.PublicDeclaration.SaveAnonymousTypes) ?: original
        val type = (approximated as? ConeFlexibleType)?.upperBound ?: approximated
        if (!isAnonymous(type) && resolvable(type, scope, null)) return type
        return supertypes(type).firstOrNull { resolvable(it, scope, null) }
    }

    /**
     * The type an expression is expected to have where it stands (`expectedType`): an argument's parameter's, a value
     * returned's function's, a written type's of the property or function whose value it is, an assigned variable's.
     */
    private fun expectedType(e: KtExpression): ConeKotlinType? {
        var outer: PsiElement = e
        while (outer.parent is KtParenthesizedExpression) outer = outer.parent
        fun declared(d: KtCallableDeclaration) = d.typeReference?.let { (resolved.declarations[d]?.firstOrNull() as? FirCallableSymbol<*>)?.resolvedReturnType }
        val type = when (val parent = outer.parent) {
            is KtValueArgument -> {
                val call = parent.parents.filterIsInstance<KtCallElement>().firstOrNull() ?: return null
                analysis.parameters(call)?.get(parent)?.returnTypeRef?.coneType
            }
            is KtReturnExpression -> if (parent.getTargetLabel() != null) null else parent.parents.firstOrNull { it is KtNamedFunction } ?.let { declared(it as KtNamedFunction) }
            is KtProperty -> if (parent.initializer === outer) declared(parent) else null
            is KtNamedFunction -> if (parent.bodyExpression === outer) declared(parent) else null
            is KtBinaryExpression -> if (parent.operationToken == KtTokens.EQ && parent.right === outer) parent.left?.let(::typeOf) else null
            else -> null
        }
        return type?.takeIf { it !is ConeTypeParameterType }
    }

    private fun constraintsOf(p: KtTypeParameter): List<KtTypeConstraint> {
        val owner = p.parents.firstOrNull { it is KtTypeParameterListOwner } as? KtTypeParameterListOwner ?: return emptyList()
        return owner.typeConstraints.filter { it.subjectTypeParameterName?.getReferencedName() == p.name }
    }

    // --- Declarations and variables (`getModifiedVars`, `getVarDescriptorsAccessedAfterwards`) -------------------------

    /** The local variables the code declares (with an initializer, where [withInitializer]) or writes, by name. */
    private fun modifiedVariables(withInitializer: Boolean): LinkedHashMap<String, KtProperty> {
        val out = LinkedHashMap<String, KtProperty>()
        for (e in elements) e.accept(object : KtTreeVisitorVoid() {
            override fun visitDeclaration(dcl: KtDeclaration) {
                if (dcl is KtProperty && dcl.isLocal && (!withInitializer || dcl.hasInitializer())) dcl.name?.let { out.putIfAbsent(it, dcl) }
                super.visitDeclaration(dcl)
            }

            override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                if (isWrite(expression)) {
                    val target = symbolOf(resolved, index, expression)?.let(::psiOf)
                    if (target is KtProperty && target.isLocal) target.name?.let { out.putIfAbsent(it, target) }
                }
                super.visitSimpleNameExpression(expression)
            }
        })
        return out
    }

    private fun isWrite(e: KtSimpleNameExpression): Boolean {
        var outer: KtExpression = e.getQualifiedExpressionForSelectorOrThis()
        while (outer.parent is KtParenthesizedExpression) outer = outer.parent as KtExpression
        val parent = outer.parent
        if (parent is KtBinaryExpression && parent.left == outer && parent.operationToken in KtTokens.ALL_ASSIGNMENTS) return true
        if (parent is KtUnaryExpression && parent.operationToken in setOf(KtTokens.PLUSPLUS, KtTokens.MINUSMINUS)) return true
        return false
    }

    /** Whether code outside the selection names [declaration]: a class, by a call of one of its constructors too (as `ReferencesSearch` finds it). */
    private fun referencesOutside(declaration: PsiElement): Boolean =
        resolved.references.any { (name, symbol) ->
            !inside(name) && name.containingFile === file && psiOf(symbol).let { it === declaration || declaration is KtClass && it is KtConstructor<*> && it.getContainingClassOrObject() === declaration }
        }

    private fun variablesAccessedAfterwards(): Set<String> =
        modifiedVariables(withInitializer = false).filterValues { referencesOutside(it) }.keys

    /** `getLocalDeclarationsWithNonLocalUsages`. */
    private fun localDeclarationsUsedOutside(): List<KtNamedDeclaration> {
        val out = ArrayList<KtNamedDeclaration>()
        for (e in elements) e.accept(object : KtTreeVisitorVoid() {
            override fun visitNamedDeclaration(declaration: KtNamedDeclaration) {
                super.visitNamedDeclaration(declaration)
                if (referencesOutside(declaration)) out += declaration
            }
        })
        return out
    }

    // --- What the code gives back (`computeExitPointSnapshot`, `createOutputDescriptor`) ------------------------------

    class OutputDescriptor(
        val defaultResult: KtExpression?,
        val defaultType: ConeKotlinType,
        val implicitReturn: KtExpression?,
        val lastIsNothing: Boolean,
        val valuedReturns: List<KtExpression>,
        val returnValueType: ConeKotlinType,
        val jumps: List<KtExpression>,
        val singleTarget: Boolean,
        val sameExitForDefaultAndJump: Boolean,
    )

    private fun unit() = StandardClassIds.Unit.constructClassLikeType(emptyArray(), false)
    private fun nothing() = StandardClassIds.Nothing.constructClassLikeType(emptyArray(), false)
    private fun boolean() = StandardClassIds.Boolean.constructClassLikeType(emptyArray(), false)

    private fun outputDescriptor(): OutputDescriptor {
        val statements = firStatements()
        val functions = HashSet<FirFunction>()
        val loops = HashSet<FirLoop>()
        val returns = ArrayList<FirReturnExpression>()
        val breaks = ArrayList<FirJump<*>>()
        val returnTargets = HashSet<FirFunction>()
        val loopTargets = HashSet<FirLoop>()
        val visitor = object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                when (element) {
                    is FirFunction -> functions += element
                    is FirLoop -> loops += element
                    is FirReturnExpression -> if (element.target.labeledElement !in functions) { returns += element; returnTargets += element.target.labeledElement }
                    is FirBreakExpression -> if (element.target.labeledElement !in loops) { breaks += element; loopTargets += element.target.labeledElement }
                    is FirContinueExpression -> if (element.target.labeledElement !in loops) { breaks += element; loopTargets += element.target.labeledElement }
                    else -> {}
                }
                element.acceptChildren(this)
            }
        }
        statements.filterNotNull().forEach { it.accept(visitor) }
        val valued = returns.filter { !it.result.resolvedType.isUnit }
        val last = elements.last()
        val firLast = statements.last()
        val default = if (firLast == null || firLast in valued) null else defaultType(last, firLast)?.takeUnless { it.isNothing }?.let { last to it }
        val jumpPsi = (returns + breaks).mapNotNull { (it.source as? KtPsiSourceElement)?.psi as? KtExpression }
        val graph = Graph(statements.filterNotNull())
        val all: List<FirElement> = returns + breaks
        val hasJumps = returnTargets.isNotEmpty() || loopTargets.isNotEmpty()
        val escaping = graph.multipleExits(listOfNotNull(firLast) + all)
        val multipleTargets = graph.multipleExits(all)
        val usedType = default?.second?.takeIf { !options.inferUnitTypeForUnusedValues || analysis.isUsed(default.first) }
        val returnType = if (valued.isEmpty() || valued.any { it.result.resolvedType.isUnit }) null else session.typeContext.commonSuperTypeOrNull(valued.map { it.result.resolvedType })
        val valuedPsi = valued.mapNotNull { (it.source as? KtPsiSourceElement)?.psi as? KtExpression }
        return OutputDescriptor(
            defaultResult = default?.first,
            defaultType = approximateResolvable(usedType, sibling) ?: unit(),
            implicitReturn = valuedPsi.filter { it !is KtReturnExpression }.singleOrNull(),
            lastIsNothing = analysis.typeOf(last)?.isNothing == true,
            valuedReturns = valuedPsi.filterIsInstance<KtReturnExpression>(),
            returnValueType = approximateResolvable(returnType, sibling) ?: unit(),
            jumps = jumpPsi.filter { it is KtBreakExpression || it is KtContinueExpression || it is KtReturnExpression && it.returnedExpression == null },
            singleTarget = !multipleTargets,
            sameExitForDefaultAndJump = if (hasJumps) !escaping && default != null else default == null,
        )
    }

    /** The FIR of each selected statement, the outermost with its PSI (`computeStatements`), a trivial block unwrapped. */
    private fun firStatements(): List<FirElement?> {
        val targets = elements.map { KtPsiUtil.safeDeparenthesize(it) }
        val wanted = java.util.IdentityHashMap<PsiElement, Int>()
        targets.forEachIndexed { i, t -> wanted[t] = i }
        val found = arrayOfNulls<FirElement>(targets.size)
        resolved.fir.accept(object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                val source = element.source as? KtPsiSourceElement
                if (source != null) {
                    val i = wanted[source.psi]
                    if (i != null && found[i] == null && (element is FirStatement || element is FirReference) &&
                        source.kind != KtFakeSourceElementKind.WhenCondition && source.kind != KtFakeSourceElementKind.SingleExpressionBlock &&
                        !(element is FirProperty && element.source?.kind == KtFakeSourceElementKind.WhenGeneratedSubject)
                    ) found[i] = element
                }
                element.acceptChildren(this)
            }
        })
        return found.map { f ->
            if (f is FirBlock && f.statements.size == 1) {
                val s = f.statements[0]
                if (s is FirExpression && s.resolvedType == f.resolvedType) s else f
            } else f
        }
    }

    private fun defaultType(statement: KtExpression, fir: FirElement): ConeKotlinType? {
        ordinaryType(statement, fir)?.let { return it }
        // An operation reference selected alone: its receiver's type.
        if (fir is FirVariableAssignment && (fir.lValue.source as? KtPsiSourceElement)?.psi == statement) return ordinaryType(statement, fir.lValue)
        return null
    }

    private fun ordinaryType(statement: KtExpression, fir: FirElement): ConeKotlinType? {
        if (fir !is FirExpression || fir is FirJump<*> || fir is FirThrowExpression || fir is FirErrorExpression) return null
        if ((fir is FirBlock || fir is FirResolvedQualifier) && fir.resolvedType.isUnit) return null
        if (fir.source?.kind is KtFakeSourceElementKind.ImplicitUnit) return null
        val psi = (fir.source as? KtPsiSourceElement)?.psi ?: return null
        if (!PsiTreeUtil.isAncestor(psi, KtPsiUtil.safeDeparenthesize(statement), false)) return null
        return fir.resolvedType
    }

    /** The control-flow graph the statements are in, for where their exits go (`ControlFlowGraphIndex`). */
    private inner class Graph(private val statements: List<FirElement>) {
        private val mapping: Map<FirElement, List<CFGNode<*>>> by lazy {
            val out = HashMap<FirElement, MutableList<CFGNode<*>>>()
            fun add(graph: ControlFlowGraph) {
                for (node in graph.nodes) {
                    out.getOrPut(node.fir) { ArrayList(1) } += node
                    if (node is CFGNodeWithSubgraphs<*>) node.subGraphs.forEach(::add)
                }
            }
            find()?.let(::add)
            out
        }

        private fun find(): ControlFlowGraph? {
            val candidates = HashSet<FirElement>()
            fun add(e: FirElement) { candidates += e; if (e is FirBlock) e.statements.forEach(::add) }
            statements.forEach(::add)
            for (declaration in elements.first().parentsWithSelf.filterIsInstance<KtDeclaration>()) {
                val symbols = resolved.declarations[declaration] ?: (declaration.parent as? KtLambdaExpression)?.let { resolved.declarations[it] } ?: continue
                for (symbol in symbols) {
                    val owner = symbol.fir as? FirControlFlowGraphOwner ?: continue
                    val graph = owner.controlFlowGraphReference?.controlFlowGraph ?: continue
                    if (contains(graph, candidates)) return graph
                }
            }
            return null
        }

        private fun contains(graph: ControlFlowGraph, candidates: Set<FirElement>): Boolean =
            graph.nodes.any { it.fir in candidates || it is CFGNodeWithSubgraphs<*> && it.subGraphs.any { g -> contains(g, candidates) } }

        private fun last(fir: FirElement): CFGNode<*>? {
            mapping[fir]?.let { return it.last() }
            if (fir is FirBlock) return fir.statements.asReversed().firstNotNullOfOrNull(::last)
            return null
        }

        fun multipleExits(targets: List<FirElement>): Boolean {
            val distinct = targets.distinct()
            if (distinct.size < 2) return false
            val exits = distinct.mapNotNull(::last).flatMap { node ->
                node.followingNodes.filter { it !is StubNode }.map(::unwrap).distinct().sortedBy { it.id }
            }.distinct()
            return exits.size > 1
        }

        private fun unwrap(node: CFGNode<*>): CFGNode<*> {
            var current = node
            while (isExit(current)) {
                val following = current.followingNodes
                if (following.size == 1) current = following.first() else break
            }
            return current
        }

        private fun isExit(node: CFGNode<*>): Boolean = node is ExitNodeMarker || node is ExitValueParameterNode || node is WhenSubjectExpressionExitNode ||
            node is AnonymousObjectExpressionExitNode || node is SmartCastExpressionExitNode || node is PostponedLambdaExitNode ||
            node is DelegateExpressionExitNode || node is WhenBranchResultExitNode || node is ElvisExitNode || node is ExitSafeCallNode ||
            node is LocalClassExitNode || node is ElvisLhsExitNode
    }

    // --- The control flow (`ControlFlowBuilder`, `OutputValueBoxer`) --------------------------------------------------

    sealed class Output(val expressions: List<KtExpression>, val type: ConeKotlinType) {
        class Value(val callSiteReturn: Boolean, val hasImplicitReturn: Boolean, expressions: List<KtExpression>, type: ConeKotlinType) : Output(expressions, type)
        class Jump(expressions: List<KtExpression>, val after: KtExpression?, val conditional: Boolean, type: ConeKotlinType) : Output(expressions, type)
        class ParameterUpdate(val parameter: KotlinExtraction.Parameter, expressions: List<KtExpression>) : Output(expressions, parameter.type)
        class Initializer(val declaration: KtProperty, type: ConeKotlinType) : Output(listOf(declaration), type)
    }

    inner class Flow(val outputs: List<Output>, val asList: Boolean, val toCopy: List<KtProperty>, private val lastIsNothing: Boolean) {
        val default: Output.Value? get() = outputs.firstOrNull { it is Output.Value } as Output.Value?
        val jump: Output.Jump? get() = outputs.firstOrNull { it is Output.Jump } as Output.Jump?
        val boxingRequired: Boolean get() = if (asList) outputs.isNotEmpty() else outputs.size > 1

        fun copy(outputs: List<Output> = this.outputs, asList: Boolean = this.asList) = Flow(outputs, asList, toCopy, lastIsNothing)

        fun returnType(): ConeKotlinType {
            if (asList) {
                val element = session.typeContext.commonSuperTypeOrNull(outputs.map { it.type }) ?: nullableAny()
                return StandardClassIds.List.constructClassLikeType(arrayOf(element), false)
            }
            return when (outputs.size) {
                0 -> if (lastIsNothing) nothing() else unit()
                1 -> approximateResolvable(outputs[0].type, commonParent) ?: StandardClassIds.Any.constructClassLikeType(emptyArray(), false)
                2 -> ClassId(FqName("kotlin"), Name.identifier("Pair")).constructClassLikeType(outputs.map { it.type }.toTypedArray(), false)
                3 -> ClassId(FqName("kotlin"), Name.identifier("Triple")).constructClassLikeType(outputs.map { it.type }.toTypedArray(), false)
                else -> unit()
            }
        }

        /** The boxing of the values returned: `Pair(a, b)`, `listOf(a, b, c, d)`; null where nothing is returned. */
        fun box(arguments: List<String>): String? = when {
            arguments.isEmpty() -> null
            asList -> arguments.joinToString(", ", "listOf(", ")")
            arguments.size == 1 -> arguments[0]
            arguments.size == 2 -> arguments.joinToString(", ", "Pair(", ")")
            else -> arguments.joinToString(", ", "Triple(", ")")
        }

        fun unboxing(boxed: String): Map<Output, String> = when {
            asList -> outputs.withIndex().associate { (i, o) -> o to "$boxed[$i]" }
            outputs.size == 1 -> mapOf(outputs[0] to boxed)
            else -> outputs.withIndex().associate { (i, o) -> o to "$boxed.${listOf("first", "second", "third")[i]}" }
        }
    }

    private fun meaningful(t: ConeKotlinType) = !t.isUnit && !t.isNothing

    /** The control flow of the code, which writes [written], the parameters whose variables it changes for what follows. */
    private fun controlFlow(o: OutputDescriptor, modified: Map<String, KtProperty>, written: List<Parameter>, toCopy: List<KtProperty>): Pair<Flow, String?> {
        val empty = Flow(emptyList(), false, toCopy, o.lastIsNothing)
        val defaultReturnType = if (meaningful(o.returnValueType)) o.returnValueType else o.defaultType
        if (defaultReturnType is ConeErrorType) return empty to KotlinExtractFunction.ERROR_TYPES
        val flow = if (meaningful(defaultReturnType)) empty.copy(outputs = listOf(Output.Value(false, false, listOfNotNull(o.defaultResult), defaultReturnType))) else empty
        val outParameters = written.sortedBy { it.nameForRef }
        val outDeclarations = toCopy.filter { it.name in modified }
        val modifiedCount = outParameters.size + outDeclarations.size
        val outputs = ArrayList<Output>()
        val multipleExits = flow to KotlinExtractFunction.MULTIPLE_EXIT_POINTS
        val outputAndExits = flow to KotlinExtractFunction.OUTPUT_AND_EXIT_POINT
        if (meaningful(o.defaultType)) {
            if (o.valuedReturns.isNotEmpty() || o.jumps.isNotEmpty()) return multipleExits
            outputs += Output.Value(false, false, listOfNotNull(o.defaultResult), o.defaultType)
        } else if (o.valuedReturns.isNotEmpty()) {
            if (o.jumps.isNotEmpty()) return multipleExits
            if (o.defaultResult != null) {
                if (modifiedCount != 0) return outputAndExits
                if (o.valuedReturns.size != 1) return multipleExits
                val element = o.valuedReturns.first()
                return flow.copy(outputs = listOf(Output.Jump(listOf(element), element, true, boolean()))) to null
            }
            if (!o.singleTarget) return multipleExits
            outputs += Output.Value(true, o.implicitReturn != null, o.valuedReturns, o.returnValueType)
        }
        outDeclarations.mapTo(outputs) { Output.Initializer(it, declaredType(it) ?: nullableAny()) }
        outParameters.mapTo(outputs) { Output.ParameterUpdate(it, emptyList()) }
        if (outputs.isNotEmpty()) {
            if (o.jumps.isNotEmpty() || o.valuedReturns.isNotEmpty() && outDeclarations.isNotEmpty()) return outputAndExits
            if (outputs.size > 3) {
                if (!options.enableListBoxing) {
                    val values = (outParameters.map { render(it.origin) } + outDeclarations.map { render(it) }).sorted()
                    return flow to (KotlinExtractFunction.MULTIPLE_OUTPUT + "\n\n" + values.joinToString("\n"))
                }
                return flow.copy(outputs = outputs, asList = true) to null
            }
            return flow.copy(outputs = outputs) to null
        }
        if (o.jumps.isNotEmpty()) {
            if (!o.singleTarget) return multipleExits
            val conditional = !o.sameExitForDefaultAndJump && o.defaultResult != null
            val after = if (o.sameExitForDefaultAndJump) null else o.jumps.first()
            return flow.copy(outputs = listOf(Output.Jump(o.jumps, after, conditional, if (conditional) boolean() else unit()))) to null
        }
        return flow to null
    }

    private fun declaredType(p: KtProperty): ConeKotlinType? =
        resolved.declarations[p]?.firstNotNullOfOrNull { it as? FirPropertySymbol }?.resolvedReturnType

    /** `checkDeclarationsMovingOutOfScope`. */
    private fun outOfScope(enclosing: KtDeclaration, flow: Flow): String? {
        val after = flow.jump?.after ?: return null
        val out = LinkedHashSet<KtNamedDeclaration>()
        after.accept(object : KtTreeVisitorVoid() {
            override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
                val target = symbolOf(resolved, index, expression)?.let(::psiOf)
                if (target is KtNamedDeclaration && inside(target) && target.getStrictParentOfType<KtDeclaration>() == enclosing) out += target
            }
        })
        if (out.isEmpty()) return null
        return KotlinExtractFunction.OUT_OF_SCOPE + "\n\n" + out.map { render(it) }.sorted().joinToString("\n")
    }

    // --- Names (`suggestFunctionNames`) -------------------------------------------------------------------------------

    private fun functionNames(returnType: ConeKotlinType): List<String> {
        val out = LinkedHashSet<String>()
        val valid = ::validFunctionName
        if (!returnType.isUnit) {
            val byType = KotlinIntroduceVariable.typeNames(resolved, returnType).map { KotlinIntroduceVariable.byName(it, valid) }
            out += byType.ifEmpty { listOf(KotlinIntroduceVariable.byName("p", valid)) }
        }
        elements.singleOrNull()?.let { e ->
            val property = e.getStrictParentOfType<KtProperty>()
            if (property?.initializer == e) property.name?.let { out += KotlinIntroduceVariable.byName(getterName(it), valid) }
        }
        return out.toList().ifEmpty { listOf(KotlinIntroduceVariable.byName(options.defaultName, valid)) }
    }

    private fun getterName(name: String): String =
        if (name.startsWith("is") && name.length > 2 && !name[2].isLowerCase()) name else "get" + name.replaceFirstChar { it.uppercaseChar() }

    /** The variables seen where the function goes, a function beside it seen with its own parameters (its scope context). */
    private val functionValidatorVariables by lazy {
        KotlinIntroduceVariable.Validator(resolved, sibling).visible + (sibling as? KtNamedFunction)?.valueParameters?.mapNotNull { it.name }.orEmpty()
    }

    /** `KotlinDeclarationNameValidator` for a function: no variable of the name in scope, no function or class of it beside. */
    private fun validFunctionName(name: String): Boolean {
        if (name in functionValidatorVariables) return false
        var s: PsiElement? = sibling
        while (s != null) {
            var clash = false
            s.accept(object : KtTreeVisitorVoid() {
                override fun visitNamedDeclaration(declaration: KtNamedDeclaration) {
                    if (declaration.name == name && !(declaration is KtCallableDeclaration && declaration.receiverTypeReference != null) &&
                        (declaration is KtNamedFunction || declaration is KtClassOrObject || declaration is KtTypeAlias)) clash = true
                    if (!clash) super.visitNamedDeclaration(declaration)
                }
            })
            if (clash) return false
            s = s.nextSibling
        }
        return true
    }

    // --- Rendering for messages -----------------------------------------------------------------------------------------

    private fun renderType(t: ConeKotlinType): String = when (t) {
        is ConeIntersectionType -> t.intersectedTypes.joinToString(" & ", "{", "}") { renderType(it) }
        is ConeClassLikeType -> t.lookupTag.classId.relativeClassName.asString() + (if (t.typeArguments.isEmpty()) "" else t.typeArguments.joinToString(", ", "<", ">") { a -> (a as? ConeKotlinType)?.let(::renderType) ?: a.toString() }) + if (t.isMarkedNullable) "?" else ""
        is ConeTypeParameterType -> t.lookupTag.name.asString() + if (t.isMarkedNullable) "?" else ""
        else -> t.toString()
    }

    /** A declaration as IntelliJ's messages write it (`KaDeclarationRendererForSource.WITH_SHORT_NAMES`). */
    fun render(declaration: PsiElement?): String = KotlinExtractionText.render(resolved, declaration)

    // --- The function written (`ExtractFunctionGenerator`) ------------------------------------------------------------

    inner class Generated(
        val names: List<String>,
        val parameters: List<Parameter>,
        val receiver: Parameter?,
        val typeParameters: List<TypeParameter>,
        val replacements: Map<KtSimpleNameExpression, List<Replacement>>,
        val flow: Flow,
        val returnType: ConeKotlinType,
        val duplicates: List<Duplicate>,
    )

    private fun generate(g: Generated, name: String): Pair<KotlinExtracted, KotlinAnalysis.Resolved?> =
        KotlinExtractionText(this, resolved, selection, typeText, g, name, options).write()

    // Accessors for the text writer.
    /** The analysis of the text with the code copied beside its new place. */
    internal var copy: KotlinAnalysis.Resolved? = null
        private set

    /** The analysis of a text of the file. */
    internal fun analyseText(text: String): KotlinAnalysis.Resolved? = analyse(text)
    internal val defaultVisibility: String? get() = visibility()
    internal val extractionCommonParent: KtElement get() = commonParent
    internal fun symbolAt(name: KtSimpleNameExpression) = symbolOf(resolved, index, name)
    internal fun typeAt(e: KtExpression) = typeOf(e)
    internal fun parameterNameOf(argument: KtValueArgument): String? =
        argument.parents.filterIsInstance<KtCallElement>().firstOrNull()?.let { analysis.parameters(it)?.get(argument)?.name?.asString() }
    internal fun renderTypeText(t: ConeKotlinType) = typeText.render(t)
    /**
     * IntelliJ's `getExperimentalMarkers`: of what the function the code is in opts into (`@OptIn(M::class)`) and the
     * markers it propagates (`@M`), those the code reads, which the function made takes too: its annotations, each a line.
     */
    internal fun experimentalAnnotations(): List<String> {
        val container = commonParent.getStrictParentOfType<KtNamedFunction>() ?: return emptyList()
        val owner = resolved.declarations[container]?.firstOrNull() ?: return emptyList()
        val session = resolved.session
        fun isMarker(classId: ClassId) = session.symbolProvider.getClassLikeSymbolByClassId(classId)?.resolvedAnnotationClassIds?.any { it in REQUIRES_OPT_IN } == true
        val propagating = ArrayList<FirAnnotation>()
        val optIns = ArrayList<ClassId>()
        for (annotation in owner.resolvedAnnotationsWithClassIds) {
            val classId = annotation.toAnnotationClassId(session) ?: continue
            if (classId in OPT_IN) {
                fun read(value: FirExpression, recursive: Boolean) {
                    when (value) {
                        is FirGetClassCall -> (value.argument as? FirResolvedQualifier)?.classId?.takeUnless { it.isLocal }?.let { optIns += it }
                        is FirVarargArgumentsExpression -> if (recursive) value.arguments.forEach { read(it, false) }
                        is FirCollectionLiteral -> if (recursive) value.argumentList.arguments.forEach { read(it, false) }
                        else -> {}
                    }
                }
                annotation.argumentMapping.mapping.values.forEach { read(it, true) }
            } else if (isMarker(classId)) propagating += annotation
        }
        if (propagating.isEmpty() && optIns.isEmpty()) return emptyList()
        // The markers of what the code reads, and of the classes of what it reads.
        val required = HashSet<ClassId>()
        fun marks(symbol: FirBasedSymbol<*>?) = symbol?.resolvedAnnotationClassIds?.filterTo(required, ::isMarker)
        for (e in elements) e.accept(object : KtTreeVisitorVoid() {
            override fun visitReferenceExpression(expression: KtReferenceExpression) {
                super.visitReferenceExpression(expression)
                val target = resolved.references[expression] ?: resolved.calls[expression] ?: return
                marks(target)
                marks((target as? FirCallableSymbol<*>)?.resolvedReturnType?.toRegularClassSymbol(session))
            }
        })
        val out = ArrayList<String>()
        for (annotation in propagating) {
            val classId = annotation.toAnnotationClassId(session) ?: continue
            if (classId !in required) continue
            val arguments = annotation.argumentMapping.mapping.entries.map { (name, value) -> "${name.asString()} = ${annotationValue(value)}" }
            out += "@" + qualifiedName(classId) + if (arguments.isEmpty()) "" else arguments.joinToString(", ", "(", ")")
        }
        val needed = optIns.filter { it in required }
        if (needed.isNotEmpty()) out += "@OptIn(" + needed.joinToString(", ") { qualifiedName(it) + "::class" } + ")"
        return out
    }

    /** An annotation's argument as IntelliJ's renderer writes it. */
    private fun annotationValue(value: FirExpression): String = when (value) {
        is FirGetClassCall -> ((value.argument as? FirResolvedQualifier)?.classId?.let(::qualifiedName) ?: value.argument.source.text()) + "::class"
        is FirVarargArgumentsExpression -> value.arguments.joinToString(", ", "[", "]") { annotationValue(it) }
        is FirCollectionLiteral -> value.argumentList.arguments.joinToString(", ", "[", "]") { annotationValue(it) }
        else -> value.source.text()
    }

    private fun KtSourceElement?.text(): String = (this as? KtPsiSourceElement)?.psi?.text ?: toString()

    /** `getDefaultVisibility`: private, but where the function is local, in an interface, or in a public inline function. */
    private fun visibility(): String? {
        val parent = sibling.parent
        val local = parent !is KtClassBody && (parent !is KtFile || parent.isScript())
        if (local) return null
        if (commonParent.parentsWithSelf.any { it is KtNamedFunction && it.hasModifier(KtTokens.INLINE_KEYWORD) && isPublic(it) }) return null
        val declaration = sibling.getStrictParentOfType<KtDeclaration>()
        if (declaration is KtClass) {
            if (declaration.isInterface()) return null
            if (declaration.isEnum() && commonParent.parentsWithSelf.firstOrNull { it is KtEnumEntry }?.getStrictParentOfType<KtClass>() == declaration) return null
        }
        return "private"
    }

    private fun isPublic(d: KtDeclaration): Boolean =
        !d.hasModifier(KtTokens.PRIVATE_KEYWORD) && !d.hasModifier(KtTokens.INTERNAL_KEYWORD) && !d.hasModifier(KtTokens.PROTECTED_KEYWORD) &&
            d.parents.filterIsInstance<KtDeclaration>().all { isPublic(it) || it is KtFunction || it is KtProperty }

    internal val copyAnalysisText: String get() = text.substring(0, insertAt) + inserted + text.substring(insertAt)

    // --- Shared ---------------------------------------------------------------------------------------------------------

    /** A receiver of a call or a read, as the Analysis API sees it: left out, smart-cast, or written. */
    sealed class Receiver(val type: ConeKotlinType?) {
        class Implicit(val bound: FirBasedSymbol<*>?, type: ConeKotlinType?) : Receiver(type)
        class SmartCast(val original: Receiver, type: ConeKotlinType?) : Receiver(type)
        class Explicit(val psi: KtExpression?, type: ConeKotlinType?) : Receiver(type)
    }

    private fun receiverOf(e: FirExpression): Receiver = when {
        e is FirSmartCastExpression -> Receiver.SmartCast(receiverOf(e.originalExpression), e.resolvedType)
        e is FirThisReceiverExpression && e.isImplicit -> Receiver.Implicit(e.calleeReference.boundSymbol as FirBasedSymbol<*>?, e.resolvedType)
        else -> Receiver.Explicit((e.source as? KtPsiSourceElement)?.psi as? KtExpression, e.resolvedType)
    }

    /** What the analysis has of each name: the read or call it is the name of, and a written `this`'s receiver. */
    class Index(resolved: KotlinAnalysis.Resolved) {
        val access = HashMap<PsiElement, FirQualifiedAccessExpression>()
        val thisBound = HashMap<PsiElement, FirBasedSymbol<*>>()
        val thisTypes = HashMap<PsiElement, ConeKotlinType>()

        init {
            resolved.fir.accept(object : FirVisitorVoid() {
                override fun visitElement(element: FirElement) {
                    if (element is org.jetbrains.kotlin.fir.expressions.FirResolvedReifiedParameterReference) {
                        ((element.source as? KtPsiSourceElement)?.psi as? KtSimpleNameExpression)?.let { thisBound.putIfAbsent(it, element.symbol) }
                    }
                    if (element is FirQualifiedAccessExpression) {
                        val callee = element.calleeReference
                        val source = (callee.source ?: element.source) as? KtPsiSourceElement
                        if (source != null) {
                            var psi = source.psi
                            if (psi is KtThisExpression) psi = psi.instanceReference
                            val real = source.kind == KtRealSourceElementKind ||
                                source.kind == KtFakeSourceElementKind.ReferenceInAtomicQualifiedAccess && element.source?.kind == KtRealSourceElementKind
                            if (real) access[psi] = element else access.putIfAbsent(psi, element)
                            if (callee is FirThisReference && real && element is FirThisReceiverExpression && !element.isImplicit) {
                                (callee.boundSymbol as FirBasedSymbol<*>?)?.let { thisBound[psi] = it }
                                thisTypes[psi] = element.resolvedType
                            }
                        }
                    }
                    element.acceptChildren(this)
                }
            })
        }
    }

    companion object {
        private val REQUIRES_OPT_IN = setOf(ClassId.fromString("kotlin/RequiresOptIn"), ClassId.fromString("kotlin/Experimental"))
        private val OPT_IN = setOf(ClassId.fromString("kotlin/OptIn"), ClassId.fromString("kotlin/UseExperimental"))
        val SUSPEND_ERRORS = setOf("ILLEGAL_SUSPEND_FUNCTION_CALL", "ILLEGAL_SUSPEND_PROPERTY_ACCESS", "NON_LOCAL_SUSPENSION_POINT")

        fun psiOf(symbol: FirBasedSymbol<*>): PsiElement? {
            val psi = (symbol.fir.source as? KtPsiSourceElement)?.psi ?: return null
            return if (psi is KtLambdaExpression) psi.functionLiteral else psi
        }

        /** What a name refers to: what it reads or calls, the class or receiver a `this` is, the type it names. */
        fun symbolOf(resolved: KotlinAnalysis.Resolved, index: Index, name: KtSimpleNameExpression): FirBasedSymbol<*>? {
            resolved.references[name]?.let { return it }
            index.thisBound[name]?.let { return it }
            val type = name.parent as? KtUserType ?: return null
            if (type.referenceExpression != name) return null
            val cone = coneOf(resolved, type) ?: return null
            return when (val t = KotlinIntroduceVariable.lowerBound(cone)) {
                is ConeErrorType -> null
                is ConeClassLikeType -> t.lookupTag.toSymbol(resolved.session)
                is ConeTypeParameterType -> t.lookupTag.typeParameterSymbol
                is ConeDefinitelyNotNullType -> (t.original as? ConeTypeParameterType)?.lookupTag?.typeParameterSymbol
                else -> null
            }
        }

        /** The type a written type names: its reference's, or its place among the type arguments of the type round it. */
        private fun coneOf(resolved: KotlinAnalysis.Resolved, type: KtUserType): ConeKotlinType? {
            val reference = type.parents.takeWhile { it !is KtTypeProjection && it !is KtTypeArgumentList }.firstOrNull { it is KtTypeReference } as? KtTypeReference ?: return null
            resolved.types[reference]?.let { return it }
            val projection = reference.parent as? KtTypeProjection ?: return null
            val list = projection.parent as? KtTypeArgumentList ?: return null
            val outer = list.parent as? KtUserType ?: return null
            val outerCone = KotlinIntroduceVariable.lowerBound(coneOf(resolved, outer) ?: return null) as? ConeClassLikeType ?: return null
            val argument = outerCone.typeArguments.getOrNull(list.arguments.indexOf(projection)) ?: return null
            return (argument as? ConeKotlinTypeProjection)?.type ?: argument as? ConeKotlinType
        }

        /** A symbol's identity across two analyses of the file: where it is declared, by [map]'s offsets, or the library's own symbol. */
        fun key(symbol: FirBasedSymbol<*>, own: org.jetbrains.kotlin.psi.KtFile, map: (Int) -> Int?): Any {
            // A type alias's constructor is made for each use; the class's is the same in both.
            val unaliased = (symbol as? FirConstructorSymbol)?.typeAliasConstructorInfo?.originalConstructor?.symbol ?: symbol
            val s = (unaliased as? FirCallableSymbol<*>)?.unwrapFakeOverrides() ?: unaliased
            val psi = (s.fir.source as? KtPsiSourceElement)?.psi ?: return s
            val f = psi.containingFile
            return if (f === own) "${s.javaClass.simpleName}@${map(psi.textRange.startOffset)}" else "${s.javaClass.simpleName}@${f.name}:${psi.textRange.startOffset}"
        }
    }
}
