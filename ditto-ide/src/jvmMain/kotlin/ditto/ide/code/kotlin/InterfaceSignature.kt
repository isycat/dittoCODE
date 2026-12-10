@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.resolve.lookupSuperTypes
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.impl.FirLocalPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.arrayElementType
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.customAnnotations
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.fir.types.withNullability
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.KtValueArgumentName
import org.jetbrains.kotlin.types.AbstractTypeChecker

/**
 * What a call in interface code can be given, as the compiler resolved it: the parameters of the very function it
 * calls, of the overloads it has, whether the game's code declares it or a library does, and what the call's
 * arguments read of the class it is written in. The interface editor's fields are made from it.
 */
object InterfaceSignature {
    /**
     * One thing the function is given. [type] is its type as code writes it and [qualified] the type's class in
     * full, which [imported] is the import for: its outermost class, empty for a type that needs none (Kotlin's
     * own, a type parameter). One that is [optional] has a default, whose code is [default] where the function is written in the
     * game's sources. One that is [content] is composable content of the caller's. [choices] are the values the
     * type itself names, each as code writes it: an enum's entries, or what the type's companion and the objects it
     * is declared in hold of it (`TextAlign.Center`, `Arrangement.SpaceBetween`).
     *
     * A function that takes any number of values (`listOf(…)`) has one that is an [item] for each value the call
     * gives it by place, named by its place from 1 and of the type the function takes, or where that is the
     * call's to say (a `T`), of the type the value written is.
     */
    class Parameter(
        val name: String, val type: String, val qualified: String, val imported: String, val optional: Boolean, val content: Boolean,
        val default: String?, val choices: List<String>, val item: Boolean = false,
    )

    /**
     * The parameters of what the call written as the [length] characters from [start] of [resolved]'s file calls;
     * null where that is no function, or one given any number of values in a way fields cannot say (by a name, or
     * spread from an array).
     */
    fun parameters(resolved: KotlinAnalysis.Resolved, start: Int, length: Int): List<Parameter>? =
        InterfaceEdits.callAt(resolved.file, start, length)?.let { parameters(resolved, it) }

    /**
     * One call an argument is written as (a `Modifier`'s `padding(8.dp)`, a shape's `RoundedCornerShape(8.dp)`): its
     * [name], the [parameters] of what it calls, as [InterfaceSignature.parameters] has them, and the calls its own
     * arguments are written as in turn ([links]).
     */
    class Linked(val name: String, val parameters: List<Parameter>?, val links: Map<Int, List<Linked>> = emptyMap())

    /**
     * The calls among what the call written as the [length] characters from [start] is given in its parentheses:
     * for each argument written as a call (`Shadow(radius = 8.dp)`) or as calls chained on a name
     * (`Modifier.size(180.dp).padding(8.dp)`, `Arrangement.spacedBy(4.dp)`), by its number among the arguments,
     * what each of those calls calls, the first written first.
     */
    fun links(resolved: KotlinAnalysis.Resolved, start: Int, length: Int): Map<Int, List<Linked>> =
        InterfaceEdits.callAt(resolved.file, start, length)?.let { links(resolved, it) }.orEmpty()

    private fun links(resolved: KotlinAnalysis.Resolved, call: KtCallExpression): Map<Int, List<Linked>> {
        val chains = HashMap<Int, List<Linked>>()
        call.valueArgumentList?.arguments.orEmpty().forEachIndexed { index, argument ->
            val calls = ModifierLinks.calls(argument.getArgumentExpression() ?: return@forEachIndexed) ?: return@forEachIndexed
            chains[index] = calls.map { Linked(it.calleeExpression?.text.orEmpty(), parameters(resolved, it), links(resolved, it)) }
        }
        return chains
    }

    private fun parameters(resolved: KotlinAnalysis.Resolved, call: KtCallExpression): List<Parameter>? {
        val callee = call.calleeExpression as? KtNameReferenceExpression ?: return null
        val function = resolved.references[callee] as? FirFunctionSymbol<*> ?: resolved.calls[call] as? FirFunctionSymbol<*> ?: return null
        val text = KotlinTypeText(resolved)
        val choices = HashMap<ClassId, List<String>>()
        // Any number of values, given by place after what stands before them: an item for each.
        val several = function.valueParameterSymbols.indexOfFirst { it.isVararg }
        val written = call.valueArgumentList?.arguments.orEmpty()
        val items = if (several < 0) emptyList() else {
            if (written.any { it.getSpreadElement() != null || it.getArgumentName()?.asName == function.valueParameterSymbols[several].name }) return null
            written.takeWhile { !it.isNamed() }.drop(several)
        }
        return function.valueParameterSymbols.flatMapIndexed { index, parameter ->
            if (index == several) {
                val taken = parameter.resolvedReturnType.arrayElementType()
                return@flatMapIndexed items.mapIndexed { place, item ->
                    // What the function takes, where that is a type; what the value written is, where it is the call's to say.
                    val type = taken?.takeIf { classOf(resolved, it) != null } ?: item.getArgumentExpression()?.let { resolved.expressionTypes[it] } ?: taken
                    val classId = type?.let { classOf(resolved, it) }
                    Parameter(
                        (place + 1).toString(), type?.let(text::render).orEmpty(),
                        classId?.asSingleFqName()?.asString().orEmpty(),
                        classId?.takeUnless(::builtIn)?.outermostClassId?.asSingleFqName()?.asString().orEmpty(),
                        optional = true, content = false, default = null,
                        if (classId == null || type == null) emptyList() else choices.getOrPut(classId) { choices(resolved, type, classId) },
                        item = true,
                    )
                }
            }
            listOf(parameter(resolved, parameter, text, choices))
        }
    }

    /** What the function is given as [parameter], as a [Parameter] says it; [choices] keeps each type's values, found once. */
    private fun parameter(resolved: KotlinAnalysis.Resolved, parameter: FirValueParameterSymbol, text: KotlinTypeText, choices: HashMap<ClassId, List<String>>): Parameter {
        val type = parameter.resolvedReturnType
        val composable = type.customAnnotations.any { it.toAnnotationClassId(resolved.session) == COMPOSABLE }
        val classId = classOf(resolved, type)
        // As its own code writes it, where the game's sources hold it: an alias by its name.
        val source = (parameter.source as? KtPsiSourceElement)?.psi as? KtParameter
        val written = source?.typeReference?.text ?: text.render(type).let { rendered ->
            if (!composable) rendered else if (rendered.endsWith(")?")) "(@Composable ${rendered.removePrefix("(")}" else "@Composable $rendered"
        }
        return Parameter(
            parameter.name.asString(),
            written,
            classId?.asSingleFqName()?.asString().orEmpty(),
            classId?.takeUnless(::builtIn)?.outermostClassId?.asSingleFqName()?.asString().orEmpty(),
            parameter.hasDefaultValue,
            composable,
            source?.defaultValue?.text,
            if (classId == null || composable) emptyList() else choices.getOrPut(classId) { choices(resolved, type, classId) },
        )
    }

    /**
     * What the arguments of a call written in a class read of that class: [owner] is the class's full name, and
     * [properties] holds, for each thing the call is given in its parentheses, in the order written, the names of the
     * class's properties its code reads.
     */
    class Reads(val owner: String, val properties: List<List<String>>)

    /**
     * What the call written as the [length] characters from [start] of [resolved]'s file reads, in what it is given,
     * of the class it is written in: that class's own properties and those of what it derives, read by name alone or
     * of `this`. A local of the same name is not one, nor is what is read of something else (`other.name`), nor what
     * a lambda given to the call reads, which it does later and not to show it. Null where the call is written in no
     * class.
     */
    fun reads(resolved: KotlinAnalysis.Resolved, start: Int, length: Int): Reads? {
        val call = InterfaceEdits.callAt(resolved.file, start, length) ?: return null
        val written = generateSequence<PsiElement>(call) { it.parent }.filterIsInstance<KtClassOrObject>().firstOrNull() ?: return null
        val owner = written.getClassId() ?: return null
        val symbol = resolved.session.symbolProvider.getClassLikeSymbolByClassId(owner) as? FirRegularClassSymbol ?: return null
        val holders = HashSet<ClassId>()
        holders += owner
        lookupSuperTypes(symbol, lookupInterfaces = true, deep = true, useSiteSession = resolved.session).mapTo(holders) { it.lookupTag.classId }
        fun read(element: PsiElement, into: MutableSet<String>) {
            if (element is KtLambdaExpression || element is KtNamedFunction) return
            if (element is KtNameReferenceExpression && element.parent !is KtValueArgumentName) {
                val qualified = element.parent as? KtQualifiedExpression
                val ofAnother = qualified != null && qualified.selectorExpression === element && qualified.receiverExpression !is KtThisExpression
                val property = resolved.references[element] as? FirPropertySymbol
                if (!ofAnother && property != null && property !is FirLocalPropertySymbol && property.callableId?.classId in holders) into += property.name.asString()
            }
            for (child in element.children) read(child, into)
        }
        return Reads(
            owner.asSingleFqName().asString(),
            call.valueArgumentList?.arguments.orEmpty().map { argument -> LinkedHashSet<String>().also { names -> argument.getArgumentExpression()?.let { read(it, names) } }.toList() },
        )
    }

    /** The class [type] is of, a type alias followed to what it stands for; null for a type parameter. */
    private fun classOf(resolved: KotlinAnalysis.Resolved, type: ConeKotlinType): ClassId? {
        var classId = (type as? ConeClassLikeType)?.lookupTag?.classId ?: return null
        repeat(8) {
            val alias = resolved.session.symbolProvider.getClassLikeSymbolByClassId(classId) as? FirTypeAliasSymbol ?: return classId
            classId = (alias.fir.expandedTypeRef.coneType as? ConeClassLikeType)?.lookupTag?.classId ?: return classId
        }
        return classId
    }

    /**
     * The values of [type] its class [classId] names: an enum's entries; else the properties that are of the type
     * in the class's companion and in each class it is declared in, where that is an object or has a companion.
     * None for Kotlin's own types, whose values are written out.
     */
    private fun choices(resolved: KotlinAnalysis.Resolved, type: ConeKotlinType, classId: ClassId): List<String> {
        if (builtIn(classId)) return emptyList()
        val session = resolved.session
        val symbol = session.symbolProvider.getClassLikeSymbolByClassId(classId) as? FirRegularClassSymbol ?: return emptyList()
        val name = classId.relativeClassName.asString()
        if (symbol.classKind == ClassKind.ENUM_CLASS) return symbol.fir.declarations.filterIsInstance<FirEnumEntry>().map { "$name.${it.name.asString()}" }
        val wanted = type.withNullability(false, session.typeContext)
        val found = ArrayList<String>()
        var at: ClassId? = classId
        while (at != null) {
            val holder = session.symbolProvider.getClassLikeSymbolByClassId(at) as? FirRegularClassSymbol
            val values = when {
                holder == null -> null
                holder.classKind == ClassKind.OBJECT -> holder
                else -> holder.fir.companionObjectSymbol
            }
            if (values != null) {
                val scope = values.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS)
                val written = at.relativeClassName.asString()
                for (property in scope.getCallableNames()) {
                    scope.processPropertiesByName(property) { value ->
                        if (value.visibility != Visibilities.Public || value.fir.receiverParameter != null) return@processPropertiesByName
                        val held = runCatching { value.resolvedReturnType }.getOrNull() ?: return@processPropertiesByName
                        if (AbstractTypeChecker.isSubtypeOf(session.typeContext, held, wanted)) found += "$written.${property.asString()}"
                    }
                }
            }
            at = at.outerClassId
        }
        return found
    }

    /** Kotlin's own types, which need no import and whose values are written out. */
    private fun builtIn(classId: ClassId): Boolean = classId.packageFqName.asString().let { it == "kotlin" || it.startsWith("kotlin.") }

    private val COMPOSABLE = ClassId.topLevel(FqName("androidx.compose.runtime.Composable"))
}
