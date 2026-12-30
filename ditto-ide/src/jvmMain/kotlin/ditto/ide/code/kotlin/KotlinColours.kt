@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.code.DefaultKeys
import ditto.ide.code.HighlightKey
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiRecursiveElementWalkingVisitor
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.fir.resolve.typeParameterSymbol
import org.jetbrains.kotlin.fir.declarations.utils.isData
import org.jetbrains.kotlin.fir.declarations.utils.isOperator
import org.jetbrains.kotlin.fir.declarations.utils.isStatic
import org.jetbrains.kotlin.fir.declarations.utils.isSuspend
import org.jetbrains.kotlin.fir.declarations.utils.modality
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirLocalPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousObjectSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirBackingFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassifierSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirSyntheticPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.abbreviatedType
import org.jetbrains.kotlin.fir.originalForSubstitutionOverride
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.coneTypeOrNull
import org.jetbrains.kotlin.fir.types.customAnnotations
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.types.type
import org.jetbrains.kotlin.kdoc.psi.impl.KDocLink
import org.jetbrains.kotlin.kdoc.psi.impl.KDocName
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtCatchClause
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtConstructorCalleeExpression
import org.jetbrains.kotlin.psi.KtDestructuringDeclaration
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtExpressionWithLabel
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtFunctionType
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtInstanceExpressionWithLabel
import org.jetbrains.kotlin.psi.KtIntersectionType
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtNullableType
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtOperationReferenceExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtSuperTypeCallEntry
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtTypeConstraint
import org.jetbrains.kotlin.psi.KtTypeParameterListOwner
import org.jetbrains.kotlin.psi.KtTypeElement
import org.jetbrains.kotlin.psi.KtTypeParameter
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentList
import org.jetbrains.kotlin.psi.KtValueArgumentName
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

/**
 * Kotlin coloured as IntelliJ IDEA 2025.3's Kotlin plugin (K2 mode) colours it once its analysis has run, reproduced from
 * its code (intellij-community, Apache 2.0) over what [KotlinAnalysis] resolved: the before-resolve visitors (soft
 * keywords, declarations, annotations, named arguments, labels), and the semantic analyzers for variable references,
 * calls and types, and smart casts. Each rule names the IntelliJ class it was read from.
 */
object KotlinColours {
    // The keys IntelliJ's analysis paints (`KotlinHighlightingColors`), with the Java keys they fall back to, read from
    // IntelliJ IDEA 2025.3's classes.
    private val JAVA_CLASS_NAME = HighlightKey.of("CLASS_NAME_ATTRIBUTES", DefaultKeys.CLASS_NAME)
    private val JAVA_TYPE_PARAMETER = HighlightKey.of("TYPE_PARAMETER_NAME_ATTRIBUTES", DefaultKeys.PARAMETER)
    private val JAVA_ENUM = HighlightKey.of("ENUM_NAME_ATTRIBUTES", JAVA_CLASS_NAME)
    private val JAVA_ANNOTATION = HighlightKey.of("ANNOTATION_NAME_ATTRIBUTES", DefaultKeys.METADATA)
    private val JAVA_ANNOTATION_ATTRIBUTE = HighlightKey.of("ANNOTATION_ATTRIBUTE_NAME_ATTRIBUTES", DefaultKeys.METADATA)
    val KEYWORD = kotlinKeyword
    val BUILTIN_ANNOTATION = HighlightKey.of("KOTLIN_BUILTIN_ANNOTATION", KEYWORD)
    val FUNCTION_LITERAL_BRACES_AND_ARROW = HighlightKey.of("KOTLIN_FUNCTION_LITERAL_BRACES_AND_ARROW")
    val SAFE_ACCESS = HighlightKey.of("KOTLIN_SAFE_ACCESS", DefaultKeys.DOT)
    val EXCLEXCL = HighlightKey.of("KOTLIN_EXCLEXCL")
    val KDOC_LINK = HighlightKey.of("KDOC_LINK", DefaultKeys.DOC_COMMENT_TAG_VALUE)
    val CLASS = HighlightKey.of("KOTLIN_CLASS", DefaultKeys.CLASS_NAME)
    val TYPE_PARAMETER = HighlightKey.of("KOTLIN_TYPE_PARAMETER", JAVA_TYPE_PARAMETER)
    val ABSTRACT_CLASS = HighlightKey.of("KOTLIN_ABSTRACT_CLASS", DefaultKeys.CLASS_NAME)
    val TRAIT = HighlightKey.of("KOTLIN_TRAIT", DefaultKeys.INTERFACE_NAME)
    val ANNOTATION = HighlightKey.of("KOTLIN_ANNOTATION", JAVA_ANNOTATION)
    val OBJECT = HighlightKey.of("KOTLIN_OBJECT", CLASS)
    val ENUM = HighlightKey.of("KOTLIN_ENUM", JAVA_ENUM)
    val ENUM_ENTRY = HighlightKey.of("KOTLIN_ENUM_ENTRY", DefaultKeys.STATIC_FIELD)
    val TYPE_ALIAS = HighlightKey.of("KOTLIN_TYPE_ALIAS", CLASS)
    val DATA_CLASS = HighlightKey.of("KOTLIN_DATA_CLASS", CLASS)
    val DATA_OBJECT = HighlightKey.of("KOTLIN_DATA_OBJECT", CLASS)
    val MUTABLE_VARIABLE = HighlightKey.of("KOTLIN_MUTABLE_VARIABLE")
    val LOCAL_VARIABLE = HighlightKey.of("KOTLIN_LOCAL_VARIABLE", DefaultKeys.LOCAL_VARIABLE)
    val PARAMETER = HighlightKey.of("KOTLIN_PARAMETER", DefaultKeys.PARAMETER)
    val INSTANCE_PROPERTY = HighlightKey.of("KOTLIN_INSTANCE_PROPERTY", DefaultKeys.INSTANCE_FIELD)
    val PACKAGE_PROPERTY = HighlightKey.of("KOTLIN_PACKAGE_PROPERTY", DefaultKeys.STATIC_FIELD)
    val BACKING_FIELD_VARIABLE = HighlightKey.of("KOTLIN_BACKING_FIELD_VARIABLE")
    val EXTENSION_PROPERTY = HighlightKey.of("KOTLIN_EXTENSION_PROPERTY", DefaultKeys.STATIC_FIELD)
    val SYNTHETIC_EXTENSION_PROPERTY = HighlightKey.of("KOTLIN_SYNTHETIC_EXTENSION_PROPERTY", EXTENSION_PROPERTY)
    val INSTANCE_PROPERTY_CUSTOM = HighlightKey.of("KOTLIN_INSTANCE_PROPERTY_CUSTOM_PROPERTY_DECLARATION", INSTANCE_PROPERTY)
    val PACKAGE_PROPERTY_CUSTOM = HighlightKey.of("KOTLIN_PACKAGE_PROPERTY_CUSTOM_PROPERTY_DECLARATION", PACKAGE_PROPERTY)
    val IMPLICIT_PARAMETER = HighlightKey.of("KOTLIN_CLOSURE_DEFAULT_PARAMETER", PARAMETER)
    val FUNCTION_DECLARATION = HighlightKey.of("KOTLIN_FUNCTION_DECLARATION", DefaultKeys.FUNCTION_DECLARATION)
    val FUNCTION_CALL = HighlightKey.of("KOTLIN_FUNCTION_CALL", DefaultKeys.FUNCTION_CALL)
    val PACKAGE_FUNCTION_CALL = HighlightKey.of("KOTLIN_PACKAGE_FUNCTION_CALL", DefaultKeys.STATIC_METHOD)
    val EXTENSION_FUNCTION_CALL = HighlightKey.of("KOTLIN_EXTENSION_FUNCTION_CALL", DefaultKeys.STATIC_METHOD)
    val CONSTRUCTOR_CALL = HighlightKey.of("KOTLIN_CONSTRUCTOR", DefaultKeys.FUNCTION_CALL)
    val SUSPEND_FUNCTION_CALL = HighlightKey.of("KOTLIN_SUSPEND_FUNCTION_CALL", FUNCTION_CALL)
    val VARIABLE_AS_FUNCTION = HighlightKey.of("KOTLIN_VARIABLE_AS_FUNCTION")
    val VARIABLE_AS_FUNCTION_LIKE = HighlightKey.of("KOTLIN_VARIABLE_AS_FUNCTION_LIKE")
    val SMART_CAST_VALUE = HighlightKey.of("KOTLIN_SMART_CAST_VALUE")
    val LABEL = HighlightKey.of("KOTLIN_LABEL", DefaultKeys.LABEL)
    val NAMED_ARGUMENT = HighlightKey.of("KOTLIN_NAMED_ARGUMENT")
    val COMPOSABLE_CALL = HighlightKey.of("IntelliJComposableCallTextAttributes", DefaultKeys.FUNCTION_CALL)
    val ANNOTATION_ATTRIBUTE_NAME = HighlightKey.of("KOTLIN_ANNOTATION_ATTRIBUTE_NAME_ATTRIBUTES", JAVA_ANNOTATION_ATTRIBUTE)

    // What IntelliJ paints a compiler diagnostic with (`HighlightInfoType`'s keys, `CodeInsightColors`).
    val ERRORS = HighlightKey.of("ERRORS_ATTRIBUTES")
    val WARNING = HighlightKey.of("WARNING_ATTRIBUTES")
    val WRONG_REFERENCE = HighlightKey.of("WRONG_REFERENCES_ATTRIBUTES")
    val DEPRECATED = HighlightKey.of("DEPRECATED_ATTRIBUTES")
    val NOT_USED = HighlightKey.of("NOT_USED_ELEMENT_ATTRIBUTES")
    val UNUSED_IMPORT = unusedImport
    val INFORMATION = HighlightKey.of("INFORMATION_ATTRIBUTES")

    /** A range of the file painted with [key], over the lexer's colours. */
    class Mark(val start: Int, val end: Int, val key: HighlightKey)

    /**
     * The layer a mark is painted in (`HighlighterLayer`, from its severity): errors over warnings over the symbol
     * colours; within a layer, a mark made earlier over one made later (every before-resolve mark is made before the
     * semantic ones).
     */
    private fun layer(key: HighlightKey): Int = when (key) {
        ERRORS, WRONG_REFERENCE -> 2
        WARNING, DEPRECATED, NOT_USED, UNUSED_IMPORT -> 1
        else -> 0
    }

    /**
     * The marks IntelliJ's analysis puts on [resolved]'s file, in the order it makes them: for each element, each
     * highlighting visitor in turn. [lambdaBraces]: whether a lambda's braces and arrow are marked, as the IDE does and
     * its test framework does not (`BeforeResolveHighlightingVisitor.visitLambdaExpression`).
     */
    /**
     * The declaration the name at [offset] of [resolved]'s file refers to: a variable, function, class or type
     * parameter, as its colour was found; null where the name resolves to none, or to one declared in no source.
     */
    fun declarationAt(resolved: KotlinAnalysis.Resolved, offset: Int): PsiElement? {
        val psi = (symbolAt(resolved, offset)?.source as? org.jetbrains.kotlin.KtPsiSourceElement)?.psi?.let(resolved::psiOf) ?: return null
        return (psi as? KtNamedDeclaration)?.nameIdentifier ?: psi
    }

    /**
     * What the name at [offset] refers to, as going to its declaration finds it: a call's callee, a reference, or a
     * type's classifier, a substituted member as declared; null where the offset is on no name or it refers to nothing.
     */
    /** The name at [offset], as [symbolAt] finds it. */
    fun nameAt(resolved: KotlinAnalysis.Resolved, offset: Int): KtSimpleNameExpression? {
        val leaf = resolved.file.findElementAt(offset) ?: return null
        return generateSequence(leaf) { it.parent }.take(3).filterIsInstance<KtSimpleNameExpression>().firstOrNull()
    }

    fun symbolAt(resolved: KotlinAnalysis.Resolved, offset: Int): FirBasedSymbol<*>? = nameAt(resolved, offset)?.let(symbols(resolved))

    /** What gives the symbol each name of [resolved]'s file stands for, as [symbolAt] does. */
    fun symbols(resolved: KotlinAnalysis.Resolved): (KtSimpleNameExpression) -> FirBasedSymbol<*>? {
        val rules = Rules(resolved, ArrayList(), lambdaBraces = false)
        return { name -> symbolOf(resolved, rules, name) }
    }

    private fun symbolOf(resolved: KotlinAnalysis.Resolved, rules: Rules, name: KtSimpleNameExpression): FirBasedSymbol<*>? {
        val call = name.parent as? KtCallExpression
        val symbol = resolved.references[name]
            ?: call?.takeIf { it.calleeExpression === name && it !in resolved.implicitInvokes }?.let { resolved.calls[it] }
            ?: rules.classifierOf(name)
            ?: return null
        return rules.unwrapped(symbol)
    }

    /** The class, object, alias or type parameter [name] stands for, as its colour was found. */
    fun classifierAt(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): FirBasedSymbol<*>? = Rules(resolved, ArrayList(), lambdaBraces = false).classifierOf(name)

    /** Count of `marks()` calls answered by the O(edited body) incremental mark reuse path, for tests. */
    internal var incrementalMarkHits: Int = 0
        private set

    /**
     * [problems]: which of the compiler's problems are painted too (none where the file's libraries are still unknown);
     * [unused]: the imports painted as unused.
     */
    fun marks(resolved: KotlinAnalysis.Resolved, lambdaBraces: Boolean = true, unused: List<KtImportDirective> = emptyList(), problems: (KotlinAnalysis.Diagnostic) -> Boolean = { true }): List<Mark> {
        val base = baseMarks(resolved, lambdaBraces)
        val beforeOut = base.before
        val semanticOut = base.semantic
        val extra = ArrayList<Mark>(resolved.diagnostics.size + unused.size)
        for (diagnostic in resolved.diagnostics) if (problems(diagnostic)) {
            val key = diagnosticKey(diagnostic)
            for (range in diagnostic.ranges) if (!range.isEmpty) extra += Mark(range.startOffset, range.endOffset, key)
        }
        for (directive in unused) extra += Mark(directive.textRange.startOffset, directive.textRange.endOffset, UNUSED_IMPORT)
        // Painted bottom to top: by layer (0, 1, 2), and within a layer the first made on top (reverse creation order).
        val layer0 = ArrayList<Mark>(beforeOut.size + semanticOut.size)
        val layer1 = ArrayList<Mark>()
        val layer2 = ArrayList<Mark>()
        fun addReverse(list: List<Mark>) {
            for (i in list.size - 1 downTo 0) {
                val mark = list[i]
                when (layer(mark.key)) {
                    0 -> layer0 += mark
                    1 -> layer1 += mark
                    else -> layer2 += mark
                }
            }
        }
        addReverse(extra)
        addReverse(semanticOut)
        addReverse(beforeOut)
        if (layer1.isEmpty() && layer2.isEmpty()) return layer0
        layer0.ensureCapacity(layer0.size + layer1.size + layer2.size)
        layer0.addAll(layer1)
        layer0.addAll(layer2)
        return layer0
    }

    private fun baseMarks(resolved: KotlinAnalysis.Resolved, lambdaBraces: Boolean): KotlinAnalysis.Resolved.BaseMarks {
        resolved.cachedBaseMarks?.takeIf { it.lambdaBraces == lambdaBraces }?.let { return it }
        val inc = resolved.incrementalMarks?.takeIf { it.previous.lambdaBraces == lambdaBraces }
        if (inc != null) {
            val innerBefore = ArrayList<Mark>()
            val innerSemantic = ArrayList<Mark>()
            walkBaseMarks(resolved, inc.newBody, lambdaBraces, innerBefore, innerSemantic)
            val splicedBefore = spliceMarks(inc.previous.before, innerBefore, inc.oldStart, inc.oldEnd, inc.delta)
            val splicedSemantic = if (splicedBefore != null) spliceMarks(inc.previous.semantic, innerSemantic, inc.oldStart, inc.oldEnd, inc.delta) else null
            if (splicedBefore != null && splicedSemantic != null) {
                incrementalMarkHits++
                val built = KotlinAnalysis.Resolved.BaseMarks(lambdaBraces, splicedBefore, splicedSemantic)
                resolved.cachedBaseMarks = built
                resolved.incrementalMarks = null
                return built
            }
        }
        // Visit the PSI tree once (children before parents) into separate before-resolve and semantic lists,
        // preserving exact before-resolve-then-semantic creation order without walking the tree twice.
        val beforeOut = ArrayList<Mark>()
        val semanticOut = ArrayList<Mark>()
        walkBaseMarks(resolved, resolved.file, lambdaBraces, beforeOut, semanticOut)
        val built = KotlinAnalysis.Resolved.BaseMarks(lambdaBraces, beforeOut, semanticOut)
        resolved.cachedBaseMarks = built
        resolved.incrementalMarks = null
        return built
    }

    private fun walkBaseMarks(
        resolved: KotlinAnalysis.Resolved,
        root: PsiElement,
        lambdaBraces: Boolean,
        beforeOut: MutableList<Mark>,
        semanticOut: MutableList<Mark>,
    ) {
        val beforeRules = Rules(resolved, beforeOut, lambdaBraces)
        val semanticRules = Rules(resolved, semanticOut, lambdaBraces)
        root.accept(object : PsiRecursiveElementWalkingVisitor() {
            override fun elementFinished(element: PsiElement) {
                beforeRules.beforeResolvePass(element)
                semanticRules.semanticPass(element)
            }
        })
    }

    /** Reuses marks strictly outside `[oldStart, oldEnd)` and inserts [inner] for the edited body; returns null if any mark straddles the boundary. */
    private fun spliceMarks(prev: List<Mark>, inner: List<Mark>, oldStart: Int, oldEnd: Int, delta: Int): List<Mark>? {
        val out = ArrayList<Mark>(prev.size + inner.size)
        for (mark in prev) {
            if (mark.end <= oldStart) {
                out += mark
            } else if (mark.start < oldStart || (mark.start < oldEnd && mark.end > oldEnd)) {
                return null
            }
        }
        out.addAll(inner)
        for (mark in prev) {
            if (mark.start >= oldEnd) {
                out += if (delta == 0) mark else Mark(mark.start + delta, mark.end + delta, mark.key)
            }
        }
        return out
    }

    /** `KotlinDiagnosticHighlightVisitor.getHighlightInfoType`. */
    fun diagnosticKey(diagnostic: KotlinAnalysis.Diagnostic): HighlightKey = when (diagnostic.name) {
        "UNRESOLVED_REFERENCE", "UNRESOLVED_LABEL", "UNRESOLVED_REFERENCE_WRONG_RECEIVER", "UNRESOLVED_IMPORT", "MISSING_STDLIB_CLASS" -> WRONG_REFERENCE
        "DEPRECATION" -> DEPRECATED
        "USELESS_CAST", "USELESS_ELVIS", "USELESS_IS_CHECK" -> NOT_USED
        else -> when (diagnostic.severity) {
            org.jetbrains.kotlin.diagnostics.Severity.ERROR -> ERRORS
            org.jetbrains.kotlin.diagnostics.Severity.WARNING -> WARNING
            else -> INFORMATION
        }
    }

    /** [marks] over [text], split by line, as [ditto.ide.code.Highlighter.mark] takes them: columns of each line. */
    fun byLine(text: String, marks: List<Mark>): List<IntArray?> {
        var lineCount = 1
        for (i in text.indices) if (text[i] == '\n') lineCount++
        val starts = IntArray(lineCount)
        var s = 1
        for (i in text.indices) if (text[i] == '\n') starts[s++] = i + 1
        val lines = Array(lineCount) { ditto.ide.code.LineTokens() }
        fun lineOf(offset: Int): Int {
            var low = 0
            var high = lineCount - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val v = starts[mid]
                if (v < offset) low = mid + 1
                else if (v > offset) high = mid - 1
                else return mid
            }
            return (low - 1).coerceAtLeast(0)
        }
        for (mark in marks) {
            var line = lineOf(mark.start)
            while (line < lineCount && starts[line] < mark.end) {
                val lineEnd = if (line + 1 < lineCount) starts[line + 1] - 1 else text.length
                val from = maxOf(mark.start, starts[line]) - starts[line]
                val to = minOf(mark.end, lineEnd) - starts[line]
                lines[line].add(from, to, mark.key)
                line++
            }
        }
        return List(lineCount) { lines[it].toArray().takeIf { array -> array.isNotEmpty() } }
    }

    private class Rules(val resolved: KotlinAnalysis.Resolved, val out: MutableList<Mark>, val lambdaBraces: Boolean) {
        fun mark(element: PsiElement?, key: HighlightKey?) {
            if (element == null || key == null) return
            val range = element.textRange
            if (!range.isEmpty) out += Mark(range.startOffset, range.endOffset, key)
        }

        fun markName(declaration: KtNamedDeclaration, key: HighlightKey) = mark(declaration.nameIdentifier, key)

        /** `KotlinBeforeResolveHighlightingVisitor`'s extensions, in their order. */
        fun beforeResolvePass(element: PsiElement) {
            beforeResolve(element)
            declarations(element)
            if (element is KtAnnotationEntry) annotation(element)
        }

        /** The semantic highlighting visitors. */
        fun semanticPass(element: PsiElement) {
            if (element is KtSimpleNameExpression) {
                variableReference(element)
                typeReference(element)
            }
            if (element is KtCallExpression) call(element)
            if (element is KtBinaryExpression) binary(element)
            if (element in resolved.smartCasts) mark(element, SMART_CAST_VALUE)
            if (element is KDocName) kdocName(element)
            if (element is KtTypeConstraint) typeConstraint(element)
            if (element is KtIntersectionType) intersection(element)
        }

        /**
         * `KotlinTypeSemanticAnalyzer.visitIntersectionType`: a definitely non-null type `T & Any`, its parts coloured as
         * a type parameter and a class.
         */
        fun intersection(type: KtIntersectionType) {
            for (part in type.children.filterIsInstance<KtTypeReference>()) {
                val name = (part.typeElement as? KtUserType)?.referenceExpression ?: continue
                val owner = type.getParentOfType<KtTypeParameterListOwner>(true)
                val isParameter = generateSequence(owner) { it.getParentOfType<KtTypeParameterListOwner>(true) }.any { o -> o.typeParameters.any { it.name == name.getReferencedName() } }
                // Kotlin allows only `Any` beside the type parameter.
                val symbol = if (isParameter || name.getReferencedName() != "Any") null else resolved.session.symbolProvider.getClassLikeSymbolByClassId(ANY)
                mark(part, if (isParameter) TYPE_PARAMETER else (symbol as? FirClassifierSymbol<*>)?.let(::classifierKey))
            }
        }

        /** A type constraint's subject (`where T : …`) names a type parameter of the declaration it constrains. */
        fun typeConstraint(constraint: KtTypeConstraint) {
            val name = constraint.subjectTypeParameterName ?: return
            val owner = constraint.getParentOfType<KtTypeParameterListOwner>(true) ?: return
            if (owner.typeParameters.any { it.name == name.getReferencedName() }) mark(name, TYPE_PARAMETER)
        }

        /** `KotlinUnresolvedKDocHighlightVisitor`: a KDoc link that names nothing is a warning. */
        val kdocLinks by lazy { KDocLinks(resolved) }

        fun kdocName(name: KDocName) {
            if (kdocLinks.resolves(name)) return
            val range = name.getNameTextRange()
            val start = name.textRange.startOffset
            if (!range.isEmpty) out += Mark(start + range.startOffset, start + range.endOffset, WARNING)
        }

        /** `BeforeResolveHighlightingVisitor`. */
        fun beforeResolve(element: PsiElement) {
            val type = element.node.elementType
            when {
                element is KDocLink -> mark(element, KDOC_LINK)
                type in KtTokens.SOFT_KEYWORDS -> mark(element, if (type in KtTokens.MODIFIER_KEYWORDS) BUILTIN_ANNOTATION else KEYWORD)
                type == KtTokens.ALL_KEYWORD -> mark(element, KEYWORD)
                type == KtTokens.SAFE_ACCESS -> mark(element, SAFE_ACCESS)
                type == KtTokens.EXCLEXCL -> mark(element, EXCLEXCL)
            }
            when (element) {
                is KtLambdaExpression -> if (lambdaBraces) {
                    val literal = element.functionLiteral
                    mark(literal.lBrace, FUNCTION_LITERAL_BRACES_AND_ARROW)
                    mark(literal.rBrace, FUNCTION_LITERAL_BRACES_AND_ARROW)
                    mark(literal.arrow, FUNCTION_LITERAL_BRACES_AND_ARROW)
                }
                is KtValueArgument -> {
                    val name = element.getArgumentName()
                    val eq = element.equalsToken
                    if (name != null && eq != null) {
                        val parent = element.parent
                        val key = if (parent is KtValueArgumentList && parent.parent is KtAnnotationEntry) ANNOTATION_ATTRIBUTE_NAME else NAMED_ARGUMENT
                        out += Mark(name.textRange.startOffset, eq.textRange.endOffset, key)
                    }
                }
                is KtExpressionWithLabel -> mark(element.getTargetLabel(), LABEL)
                is KtSuperTypeCallEntry -> (element.calleeExpression.typeReference?.typeElement as? KtUserType)?.referenceExpression?.let { mark(it, CONSTRUCTOR_CALL) }
                is KtTypeParameter -> mark(element.nameIdentifier, TYPE_PARAMETER)
                is KtNamedFunction -> markName(element, FUNCTION_DECLARATION)
                else -> {}
            }
        }

        /** `DeclarationHighlightingVisitor`, with `KotlinHighlighterAttributeUtils`' keys. */
        fun declarations(element: PsiElement) {
            when (element) {
                is KtTypeAlias -> markName(element, TYPE_ALIAS)
                is KtObjectDeclaration -> markName(element, if (element.isData()) DATA_OBJECT else OBJECT)
                is KtClass -> markName(element, classKey(element))
                is KtProperty -> {
                    markName(element, propertyKey(element))
                    if (element.valOrVarKeyword.node.elementType == KtTokens.VAR_KEYWORD) markName(element, MUTABLE_VARIABLE)
                }
                is KtDestructuringDeclaration -> for (entry in element.entries) {
                    mark(entry, LOCAL_VARIABLE)
                    if (element.isVar) mark(entry, MUTABLE_VARIABLE)
                }
                is KtParameter -> {
                    markName(element, parameterKey(element))
                    if (element.valOrVarKeyword?.node?.elementType == KtTokens.VAR_KEYWORD) markName(element, MUTABLE_VARIABLE)
                }
                else -> {}
            }
        }

        fun classKey(klass: KtClass): HighlightKey = when {
            klass.isInterface() -> TRAIT
            klass.isAnnotation() -> ANNOTATION
            klass.isEnum() -> ENUM
            klass is KtEnumEntry -> ENUM_ENTRY
            klass.hasModifier(KtTokens.ABSTRACT_KEYWORD) -> ABSTRACT_CLASS
            klass.isData() -> DATA_CLASS
            else -> CLASS
        }

        fun propertyKey(property: KtProperty): HighlightKey {
            val custom = property.getter?.bodyExpression != null || property.setter?.bodyExpression != null
            return when {
                property.receiverTypeReference != null -> EXTENSION_PROPERTY
                property.isLocal -> LOCAL_VARIABLE
                property.isTopLevel -> if (custom) PACKAGE_PROPERTY_CUSTOM else PACKAGE_PROPERTY
                else -> if (custom) INSTANCE_PROPERTY_CUSTOM else INSTANCE_PROPERTY
            }
        }

        fun parameterKey(parameter: KtParameter): HighlightKey = when {
            parameter.valOrVarKeyword != null -> INSTANCE_PROPERTY
            parameter.parent?.takeIf { it is KtForExpression || it.parent is KtCatchClause } != null -> LOCAL_VARIABLE
            else -> PARAMETER
        }

        /** `AnnotationEntryHighlightingVisitor`: from `@` to the end of the annotation's type. */
        fun annotation(entry: KtAnnotationEntry) {
            val at = entry.atSymbol ?: return
            val type = entry.typeReference ?: return
            out += Mark(at.textRange.startOffset, type.textRange.endOffset, ANNOTATION)
        }

        /** `KotlinVariableReferenceSemanticAnalyzer`. */
        fun variableReference(expression: KtSimpleNameExpression) {
            if (expression is KtOperationReferenceExpression && expression.operationSignTokenType == KtTokens.EQ) return
            if (expression.parent is KtValueArgumentName) return
            if (expression.parent is KtInstanceExpressionWithLabel) return
            when (val symbol = (resolved.references[expression] ?: importedProperty(expression))?.let(::unwrapped)) {
                is FirBackingFieldSymbol -> {
                    if (!symbol.propertySymbol.isVal) mark(expression, MUTABLE_VARIABLE)
                    mark(expression, BACKING_FIELD_VARIABLE)
                }
                is FirSyntheticPropertySymbol -> {
                    mark(expression, SYNTHETIC_EXTENSION_PROPERTY)
                    if (!symbol.isVal) mark(expression, MUTABLE_VARIABLE)
                }
                // A property read through a `@Composable` getter takes the Compose plugin's colour alone.
                // A local variable: since 2.3.20 `isLocal` is true of a local class's members too.
                is FirPropertySymbol -> if (symbol !is FirLocalPropertySymbol && symbol.fir.getter?.annotations?.let(::composable) == true) {
                    mark(expression, COMPOSABLE_CALL)
                } else if (symbol is FirLocalPropertySymbol) {
                    if (!symbol.isVal) mark(expression, MUTABLE_VARIABLE)
                    mark(expression, LOCAL_VARIABLE)
                } else {
                    if (!symbol.isVal) mark(expression, MUTABLE_VARIABLE)
                    val custom = symbol.fir.getter?.body != null || symbol.fir.setter?.body != null
                    mark(expression, when {
                        symbol.fir.receiverParameter != null -> EXTENSION_PROPERTY
                        symbol.callableId?.classId == null -> if (custom) PACKAGE_PROPERTY_CUSTOM else PACKAGE_PROPERTY
                        else -> if (custom) INSTANCE_PROPERTY_CUSTOM else INSTANCE_PROPERTY
                    })
                }
                is FirValueParameterSymbol -> mark(expression, if (symbol.source?.kind == KtFakeSourceElementKind.ItLambdaParameter) IMPLICIT_PARAMETER else PARAMETER)
                is FirEnumEntrySymbol -> mark(expression, ENUM_ENTRY)
                is FirFieldSymbol -> {
                    mark(expression, if (symbol.isStatic) PACKAGE_PROPERTY else INSTANCE_PROPERTY)
                    if (!symbol.isVal) mark(expression, MUTABLE_VARIABLE)
                }
                else -> {}
            }
        }

        /**
         * The symbol the Analysis API gives for [symbol] (`KaSymbolByFirBuilder`): a use-site substitution override
         * (`list.size` of a `List<String>`) is its original.
         */
        fun unwrapped(symbol: FirBasedSymbol<*>): FirBasedSymbol<*> {
            var s = symbol
            while (true) {
                val fir = (s as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.fir ?: return s
                s = when {
                    fir.origin is org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin.SubstitutionOverride.CallSite ->
                        fir.originalForSubstitutionOverride?.symbol ?: return s
                    else -> return s
                }
            }
        }

        /** `KotlinTypeSemanticAnalyzer`, for a name that refers to a class, an object, an alias or a type parameter. */
        fun typeReference(expression: KtSimpleNameExpression) {
            if ((expression.parent as? KtCallExpression)?.calleeExpression == expression) return
            if (expression.parent is KtInstanceExpressionWithLabel) return
            val userType = expression.parent as? KtUserType
            val typeReference = userType?.parent as? KtTypeReference
            if (typeReference?.parent is KtIntersectionType) return
            if ((typeReference?.parent as? KtConstructorCalleeExpression)?.constructorReferenceExpression == expression) return
            val symbol = classifierOf(expression) ?: return
            // An annotation's name is the annotation visitor's.
            if (symbol is FirRegularClassSymbol && symbol.classKind == ClassKind.ANNOTATION_CLASS &&
                expression.getParentOfType<KtAnnotationEntry>(false, KtValueArgumentList::class.java)?.atSymbol != null) return
            mark(expression, classifierKey(symbol))
        }

        fun classifierKey(symbol: FirClassifierSymbol<*>): HighlightKey = when (symbol) {
            is FirAnonymousObjectSymbol -> CLASS
            is FirRegularClassSymbol -> when (symbol.classKind) {
                ClassKind.CLASS -> if (symbol.isData) DATA_CLASS else if (symbol.modality == Modality.ABSTRACT) ABSTRACT_CLASS else CLASS
                ClassKind.ENUM_CLASS -> ENUM
                ClassKind.ANNOTATION_CLASS -> ANNOTATION
                ClassKind.OBJECT -> if (symbol.isData) DATA_OBJECT else OBJECT
                ClassKind.INTERFACE -> TRAIT
                ClassKind.ENUM_ENTRY -> CLASS
            }
            is FirTypeAliasSymbol -> TYPE_ALIAS
            is FirTypeParameterSymbol -> TYPE_PARAMETER
            else -> CLASS
        }

        /** The classifier a name refers to: a type's name, a qualifier's, or an imported class's. */
        fun classifierOf(expression: KtSimpleNameExpression): FirClassifierSymbol<*>? {
            (resolved.references[expression] as? FirClassifierSymbol<*>)?.let { return it }
            val userType = expression.parent as? KtUserType
            if (userType != null && userType.referenceExpression == expression) return typeNameSymbol(userType)
            if (expression.getParentOfType<KtImportDirective>(true) != null) return importedClass(expression)
            return null
        }

        /** The classifier a user type's name stands for, from the resolved type of the type reference it is in. */
        fun typeNameSymbol(userType: KtUserType): FirClassifierSymbol<*>? {
            // The outermost user type of this qualified chain, and how many qualifiers this name is from its end.
            var outer = userType
            var depth = 0
            while (true) {
                val parent = outer.parent as? KtUserType ?: break
                outer = parent
                depth++
            }
            val reference = referenceOf(outer) ?: return null
            val type = typeOf(reference)
            // A type alias's name names the alias, which the resolved type keeps as its abbreviation.
            val written = (if (depth == 0) (type?.abbreviatedType as? ConeClassLikeType) else null) ?: type
            val found = when (written) {
                is ConeTypeParameterType -> if (depth == 0) written.lookupTag.typeParameterSymbol else null
                is ConeClassLikeType -> {
                    var classId: ClassId? = written.lookupTag.classId
                    repeat(depth) { classId = classId?.outerClassId }
                    if (depth == 0) written.lookupTag.toSymbol(resolved.session) else classId?.let { resolved.session.symbolProvider.getClassLikeSymbolByClassId(it) }
                }
                else -> null
            }
            // Where the type did not resolve (an alias whose expansion is missing from the classpath), the name still
            // names what the file imports or its package declares by it, as IntelliJ resolves a name.
            return found ?: if (outer === userType && userType.qualifier == null) userType.referencedName?.let(::classByName) else null
        }

        /** The class the file sees by its short [name]: imported by that name, else in the file's package. */
        fun classByName(name: String): FirClassifierSymbol<*>? {
            val provider = resolved.session.symbolProvider
            for (directive in resolved.file.importDirectives) {
                val fq = directive.importedFqName ?: continue
                if (directive.isAllUnder || (directive.aliasName ?: fq.shortName().asString()) != name) continue
                val parts = fq.pathSegments()
                for (split in parts.size - 1 downTo 0) {
                    val packageName = org.jetbrains.kotlin.name.FqName.fromSegments(parts.subList(0, split).map { it.asString() })
                    val relative = org.jetbrains.kotlin.name.FqName.fromSegments(parts.subList(split, parts.size).map { it.asString() })
                    provider.getClassLikeSymbolByClassId(ClassId(packageName, relative, false))?.let { return it }
                }
            }
            return provider.getClassLikeSymbolByClassId(ClassId(resolved.file.packageFqName, org.jetbrains.kotlin.name.Name.identifier(name)))
        }

        /** The type reference [element] is the whole of, through `?`. */
        fun referenceOf(element: KtTypeElement): KtTypeReference? {
            var e: PsiElement = element
            while (e.parent is KtNullableType) e = e.parent
            return e.parent as? KtTypeReference
        }

        /**
         * The resolved type of [reference]: its own, where the compiler kept one, else found in the type around it: a
         * type argument in its owner's arguments, a function type's receiver, parameter or result in the function type's.
         */
        fun typeOf(reference: KtTypeReference): ConeKotlinType? {
            resolved.types[reference]?.let { return it.lowerBoundIfFlexible() }
            val parent = reference.parent
            if (parent is org.jetbrains.kotlin.psi.KtTypeProjection) {
                val arguments = parent.parent as? org.jetbrains.kotlin.psi.KtTypeArgumentList ?: return null
                val owner = arguments.parent as? KtUserType ?: return null
                // Only the last part's arguments come first in the resolved type's.
                if (owner.parent is KtUserType) return null
                val ownerType = typeOf(referenceOf(owner) ?: return null) as? ConeClassLikeType ?: return null
                return ownerType.typeArguments.getOrNull(arguments.arguments.indexOf(parent))?.type?.lowerBoundIfFlexible()
            }
            val function = generateSequence(parent) { it.parent }.take(3).firstOrNull { it is KtFunctionType } as? KtFunctionType ?: return null
            val functionType = typeOf(referenceOf(function) ?: return null) as? ConeClassLikeType ?: return null
            val receiver = if (function.receiverTypeReference != null) 1 else 0
            val index = when {
                reference === function.receiverTypeReference -> 0
                reference === function.returnTypeReference -> functionType.typeArguments.size - 1
                else -> function.parameters.indexOfFirst { it.typeReference === reference }.takeIf { it >= 0 }?.plus(receiver) ?: return null
            }
            return functionType.typeArguments.getOrNull(index)?.type?.lowerBoundIfFlexible()
        }

        fun ConeKotlinType.lowerBoundIfFlexible(): ConeKotlinType = (this as? org.jetbrains.kotlin.fir.types.ConeFlexibleType)?.lowerBound ?: this

        /** A class named in an import: the name's own class if the import's path up to it names one. */
        fun importedClass(expression: KtSimpleNameExpression): FirClassifierSymbol<*>? {
            val path = generateSequence<PsiElement>(expression) { (it.parent as? KtDotQualifiedExpression)?.takeIf { q -> q.selectorExpression === it || q.receiverExpression === it } }
                .last()
            val fqName = (path.parent as? KtImportDirective)?.importedFqName ?: return null
            val segments = fqName.pathSegments()
            val upTo = expressionIndex(path, expression) ?: return null
            // The longest package prefix whose remainder resolves as a class, as the import resolves.
            for (packageLength in upTo downTo 1) {
                val packageFq = org.jetbrains.kotlin.name.FqName.fromSegments(segments.take(packageLength).map { it.asString() })
                val relative = org.jetbrains.kotlin.name.FqName.fromSegments(segments.subList(packageLength, upTo + 1).map { it.asString() })
                resolved.session.symbolProvider.getClassLikeSymbolByClassId(ClassId(packageFq, relative, false))?.let { return it }
            }
            return null
        }

        /** A top-level property an import names by [expression], its path's last name, as an import's reference resolves. */
        fun importedProperty(expression: KtSimpleNameExpression): FirBasedSymbol<*>? {
            val directive = expression.getParentOfType<KtImportDirective>(true) ?: return null
            val fqName = directive.importedFqName ?: return null
            if (directive.isAllUnder || fqName.shortName().asString() != expression.getReferencedName()) return null
            val path = expression.parent as? KtDotQualifiedExpression ?: return null
            if (path.selectorExpression !== expression || path.parent !is KtImportDirective) return null
            return resolved.session.symbolProvider.getTopLevelCallableSymbols(fqName.parent(), fqName.shortName()).firstOrNull { it is FirPropertySymbol }
        }

        /** Which segment of a dotted path [name] is, counting from 0. */
        fun expressionIndex(path: PsiElement, name: KtSimpleNameExpression): Int? {
            val names = ArrayList<PsiElement>()
            fun walk(e: PsiElement) {
                if (e is KtDotQualifiedExpression) {
                    walk(e.receiverExpression)
                    e.selectorExpression?.let(::walk)
                } else names += e
            }
            walk(path)
            return names.indexOf(name).takeIf { it >= 0 }
        }

        /** `KotlinFunctionCallSemanticAnalyzer.visitCallExpression`. */
        fun call(expression: KtCallExpression) {
            val callee = expression.calleeExpression ?: return
            if (callee is KtLambdaExpression || callee is KtCallExpression) return
            val symbol = resolved.calls[expression]
            // `suspend { }`: the compiler reads it as a suspend lambda, IntelliJ as a call of `kotlin.suspend`.
            if (symbol == null && callee.text == "suspend" && expression.valueArgumentList == null && expression.lambdaArguments.size == 1) return mark(callee, KEYWORD)
            // `KotlinDslSemanticAnalyzer` (which IntelliJ runs in place of the call analyzer): a DSL's colour; else a call
            // highlighter extension's (Compose's), else the call's own.
            mark(callee, dslKey(expression) ?: composableKey(expression) ?: callKey(symbol ?: return, expression in resolved.implicitInvokes))
        }

        /**
         * The Compose plugin's call highlighter (`ComposableFunctionCallHighlighterExtension`, IntelliJ 2025.3): a call of
         * a `@Composable` function, an `invoke` on a `@Composable` receiver, or a read of a property with a `@Composable`
         * getter.
         */
        fun composableKey(expression: PsiElement): HighlightKey? {
            val symbol = resolved.calls[expression]?.let(::unwrapped) as? FirNamedFunctionSymbol ?: return null
            if (composable(symbol.fir.annotations)) return COMPOSABLE_CALL
            if (symbol.isOperator && symbol.name.asString() == "invoke") {
                val receiver = resolved.callExpressions[expression]?.dispatchReceiver?.resolvedType ?: return null
                if (receiver.customAnnotations.any { it.toAnnotationClassId(resolved.session) == COMPOSABLE }) return COMPOSABLE_CALL
            }
            return null
        }

        fun composable(annotations: List<org.jetbrains.kotlin.fir.expressions.FirAnnotation>) =
            annotations.any { it.toAnnotationClassId(resolved.session) == COMPOSABLE }

        /** `KotlinFunctionCallSemanticAnalyzer.visitBinaryExpression`: an infix call that is not an operator's. */
        fun binary(expression: KtBinaryExpression) {
            val operation = expression.operationReference
            dslKey(expression)?.let { return mark(operation, it) }
            if (operation.operationSignTokenType == KtTokens.EQ) return
            val symbol = resolved.calls[expression] ?: return
            if (symbol is FirNamedFunctionSymbol && symbol.isOperator) return
            mark(operation, callKey(symbol, false))
        }

        /**
         * `KotlinDslSemanticAnalyzer.expressionHighlightType`: the DSL style of a call whose function takes a lambda with a
         * DSL receiver, whose implicit receiver is of a DSL class, or which is itself marked with a DSL's annotation.
         */
        fun dslKey(expression: PsiElement): HighlightKey? {
            val call = resolved.callExpressions[expression] ?: return null
            val function = (resolved.calls[expression] as? org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol<*>) ?: return null
            val marker = function.fir.valueParameters.firstNotNullOfOrNull { parameter ->
                val type = parameter.returnTypeRef.coneType as? ConeClassLikeType ?: return@firstNotNullOfOrNull null
                if (!type.attributes.contains(org.jetbrains.kotlin.fir.types.CompilerConeAttributes.ExtensionFunctionType)) return@firstNotNullOfOrNull null
                type.typeArguments.firstOrNull()?.type?.let(::dslAnnotationOf)
            } ?: (call.dispatchReceiver as? org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression)?.takeIf { it.isImplicit }
                // By its type, not its name: an anonymous object's class, or a local one, has none to look it up by.
                ?.let { (it.resolvedType as? ConeClassLikeType)?.lookupTag?.toSymbol(resolved.session) }
                ?.let { firstDslAnnotation(it) }
            ?: firstDslAnnotation(function)
            ?: return null
            return dslStyle(marker)
        }

        /** The DSL annotation on [type], on its class, or on its supertypes' classes. */
        fun dslAnnotationOf(type: ConeKotlinType): ClassId? {
            type.customAnnotations.forEach { annotation -> annotation.toAnnotationClassId(resolved.session)?.takeIf(::isDslMarker)?.let { return it } }
            val symbol = (type as? ConeClassLikeType)?.lookupTag?.toSymbol(resolved.session) ?: return null
            return firstDslAnnotation(symbol)
        }

        /** The first annotation of [symbol], or of a supertype's class when it is a class, that is a DSL's marker. */
        fun firstDslAnnotation(symbol: FirBasedSymbol<*>): ClassId? {
            val annotations = ArrayList<ClassId>()
            fun annotationsOf(s: FirBasedSymbol<*>) = (s.fir as? org.jetbrains.kotlin.fir.declarations.FirDeclaration)?.annotations.orEmpty().mapNotNull { it.toAnnotationClassId(resolved.session) }
            annotations += annotationsOf(symbol)
            if (symbol is org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol<*>) {
                val seen = HashSet<ClassId>()
                fun supertypes(s: org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol<*>) {
                    for (superType in s.fir.superTypeRefs) {
                        val tag = (superType.coneTypeOrNull as? ConeClassLikeType)?.lookupTag ?: continue
                        if (!seen.add(tag.classId)) continue
                        val superSymbol = tag.toSymbol(resolved.session) ?: continue
                        annotations += annotationsOf(superSymbol)
                        if (superSymbol is org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol<*>) supertypes(superSymbol)
                    }
                }
                supertypes(symbol)
            }
            return annotations.firstOrNull(::isDslMarker)
        }

        /** Whether [annotation] is an annotation class marked `@DslMarker`. */
        fun isDslMarker(annotation: ClassId): Boolean {
            val symbol = resolved.session.symbolProvider.getClassLikeSymbolByClassId(annotation) as? FirRegularClassSymbol ?: return false
            return symbol.classKind == ClassKind.ANNOTATION_CLASS && symbol.fir.annotations.any { it.toAnnotationClassId(resolved.session) == DSL_MARKER }
        }

        /** `getDefaultHighlightInfoTypeForCall`. */
        fun callKey(symbol: FirBasedSymbol<*>, implicitInvoke: Boolean): HighlightKey? = when (symbol) {
            is FirConstructorSymbol -> CONSTRUCTOR_CALL
            is FirAnonymousFunctionSymbol -> null
            is FirNamedFunctionSymbol -> when {
                symbol.isSuspend -> SUSPEND_FUNCTION_CALL
                implicitInvoke -> if (isBuiltinInvoke(symbol)) VARIABLE_AS_FUNCTION else VARIABLE_AS_FUNCTION_LIKE
                symbol.callableId == SUSPEND -> KEYWORD
                symbol.fir.receiverParameter != null -> EXTENSION_FUNCTION_CALL
                symbol.callableId.classId == null && !symbol.callableId.isLocal -> PACKAGE_FUNCTION_CALL
                else -> FUNCTION_CALL
            }
            else -> FUNCTION_CALL
        }

        /** Whether [symbol] is a function type's own `invoke` (`isBuiltinFunctionInvoke`). */
        fun isBuiltinInvoke(symbol: FirNamedFunctionSymbol): Boolean {
            val classId = symbol.callableId.classId ?: return false
            return symbol.name.asString() == "invoke" && FUNCTION_CLASS.matches(classId.asFqNameString())
        }
    }

    private val COMPOSABLE = ClassId.topLevel(org.jetbrains.kotlin.name.FqName("androidx.compose.runtime.Composable"))
    private val ANY = ClassId.topLevel(org.jetbrains.kotlin.name.FqName("kotlin.Any"))
    private val DSL_MARKER = ClassId.topLevel(org.jetbrains.kotlin.name.FqName("kotlin.DslMarker"))

    // `DslStyleUtils`: four styles, each a DSL marker's by its name's hash.
    private val DSL_STYLES = listOf(
        HighlightKey.of("KOTLIN_DSL_STYLE1", HighlightKey.of("CUSTOM_KEYWORD1_ATTRIBUTES", DefaultKeys.KEYWORD)),
        HighlightKey.of("KOTLIN_DSL_STYLE2", HighlightKey.of("CUSTOM_KEYWORD2_ATTRIBUTES")),
        HighlightKey.of("KOTLIN_DSL_STYLE3", HighlightKey.of("CUSTOM_KEYWORD3_ATTRIBUTES")),
        HighlightKey.of("KOTLIN_DSL_STYLE4", HighlightKey.of("CUSTOM_KEYWORD4_ATTRIBUTES")),
    )

    private fun dslStyle(marker: ClassId): HighlightKey = DSL_STYLES[kotlin.math.abs(marker.asSingleFqName().asString().hashCode() % DSL_STYLES.size)]

    private val SUSPEND = org.jetbrains.kotlin.name.CallableId(org.jetbrains.kotlin.name.FqName("kotlin"), org.jetbrains.kotlin.name.Name.identifier("suspend"))
    private val FUNCTION_CLASS = Regex("""kotlin\.(coroutines\.)?(Suspend)?Function\d+|kotlin\.reflect\.K(Suspend)?Function\d+""")
}
