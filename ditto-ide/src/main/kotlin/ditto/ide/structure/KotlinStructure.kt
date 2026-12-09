package ditto.ide.structure

import ditto.ide.code.kotlin.KotlinParsing
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtPrimaryConstructor
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtScript
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTypeAlias

/**
 * Kotlin's structure as IntelliJ's structure view gives it (KotlinStructureViewElement): the file's classes, objects,
 * companion objects, interfaces, enum classes and their entries, functions, properties, constructors and type
 * aliases, each nested in its container; a primary constructor's `val`/`var` parameters as its class's properties;
 * local declarations left out. A callable's detail is its signature as written, `(name: Type): Type`, and an
 * extension's name carries its receiver, `Type.name`. Read from the syntax tree alone (KotlinParsing), so it needs no
 * analysis; a type the code leaves to inference is not shown.
 */
object KotlinStructure : StructureProvider {
    override fun structure(text: CharSequence, name: String): List<StructureNode> =
        KotlinParsing.parse(if (name.endsWith(".kts")) "Structure.kts" else "Structure.kt", text.toString()) { file -> declarations(file) }

    private fun declarations(file: KtFile): List<StructureNode> {
        // A script's (.gradle.kts) declarations sit in its body; IntelliJ shows them as the file's.
        val script: KtScript? = file.script
        val declarations = script?.declarations ?: file.declarations
        return declarations.mapNotNull { node(it) }
    }

    private fun node(declaration: KtDeclaration): StructureNode? = build(declaration)?.let { node ->
        StructureNode(node.name, node.kind, node.start, node.end, node.nameStart, node.nameEnd, node.detail, node.children, visibilityOf(declaration))
    }

    /** As its modifiers say; public where none does, as Kotlin reads it. */
    private fun visibilityOf(declaration: org.jetbrains.kotlin.psi.KtModifierListOwner): StructureVisibility = when {
        declaration.hasModifier(KtTokens.PRIVATE_KEYWORD) -> StructureVisibility.PRIVATE
        declaration.hasModifier(KtTokens.PROTECTED_KEYWORD) -> StructureVisibility.PROTECTED
        declaration.hasModifier(KtTokens.INTERNAL_KEYWORD) -> StructureVisibility.INTERNAL
        else -> StructureVisibility.PUBLIC
    }

    private fun build(declaration: KtDeclaration): StructureNode? {
        if (declaration !is KtNamedDeclaration && declaration !is KtSecondaryConstructor) return null
        val range = declaration.textRange
        val nameElement = (declaration as? KtNamedDeclaration)?.nameIdentifier
            ?: (declaration as? KtSecondaryConstructor)?.getConstructorKeyword()
            ?: (declaration as? KtObjectDeclaration)?.getObjectKeyword()
        val nameStart = nameElement?.textRange?.startOffset ?: range.startOffset
        val nameEnd = nameElement?.textRange?.endOffset ?: nameStart
        return when (declaration) {
            is KtClassOrObject -> {
                val children = ArrayList<StructureNode>()
                declaration.primaryConstructor?.let { constructor -> children += parameters(constructor) }
                declaration.body?.declarations?.forEach { member -> node(member)?.let { children += it } }
                StructureNode(className(declaration), classKind(declaration), range.startOffset, range.endOffset, nameStart, nameEnd, children = children)
            }
            is KtSecondaryConstructor ->
                StructureNode("constructor", StructureKind.CONSTRUCTOR, range.startOffset, range.endOffset, nameStart, nameEnd, parametersOf(declaration.valueParameters))
            is KtNamedFunction -> {
                val name = (declaration.receiverTypeReference?.let { it.text + "." } ?: "") + (declaration.name ?: return null)
                val returns = declaration.typeReference?.let { ": " + it.text } ?: ""
                StructureNode(name, StructureKind.FUNCTION, range.startOffset, range.endOffset, nameStart, nameEnd, parametersOf(declaration.valueParameters) + returns)
            }
            is KtProperty -> {
                val name = (declaration.receiverTypeReference?.let { it.text + "." } ?: "") + (declaration.name ?: return null)
                val kind = if (declaration.hasModifier(KtTokens.CONST_KEYWORD)) StructureKind.CONSTANT
                else if (declaration.isVar) StructureKind.VARIABLE else StructureKind.PROPERTY
                StructureNode(name, kind, range.startOffset, range.endOffset, nameStart, nameEnd, typeOf(declaration))
            }
            is KtTypeAlias -> StructureNode(declaration.name ?: return null, StructureKind.TYPE_ALIAS, range.startOffset, range.endOffset, nameStart, nameEnd,
                declaration.getTypeReference()?.let { " = " + it.text }.orEmpty())
            else -> null
        }
    }

    /** A primary constructor's `val` and `var` parameters, which IntelliJ lists as its class's properties. */
    private fun parameters(constructor: KtPrimaryConstructor): List<StructureNode> = constructor.valueParameters.filter { it.hasValOrVar() }.map { parameter ->
        val range = parameter.textRange
        val name = parameter.nameIdentifier?.textRange
        StructureNode(parameter.name.orEmpty(), if (parameter.isMutable) StructureKind.VARIABLE else StructureKind.PROPERTY, range.startOffset, range.endOffset,
            name?.startOffset ?: range.startOffset, name?.endOffset ?: range.startOffset, typeOf(parameter), visibility = visibilityOf(parameter))
    }

    private fun className(declaration: KtClassOrObject): String = when {
        declaration is KtObjectDeclaration && declaration.isCompanion() -> "companion object" + (declaration.name?.takeIf { it != "Companion" }?.let { " $it" } ?: "")
        else -> declaration.name ?: "object"
    }

    private fun classKind(declaration: KtClassOrObject): StructureKind = when {
        declaration is KtEnumEntry -> StructureKind.ENUM_ENTRY
        declaration is KtObjectDeclaration -> StructureKind.OBJECT
        declaration is KtClass && declaration.isInterface() -> StructureKind.INTERFACE
        declaration is KtClass && declaration.isEnum() -> StructureKind.ENUM
        else -> StructureKind.CLASS
    }

    private fun parametersOf(parameters: List<KtParameter>): String =
        parameters.joinToString(", ", "(", ")") { parameter ->
            (if (parameter.isVarArg) "vararg " else "") + parameter.name.orEmpty() + (parameter.typeReference?.let { ": " + it.text } ?: "")
        }

    private fun typeOf(declaration: KtCallableDeclaration): String = declaration.typeReference?.let { ": " + it.text } ?: ""
}
