package ditto.ide.code.kotlin

import ditto.ide.KotlinCompletion
import ditto.ide.StructureNode
import ditto.ide.code.Place
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtScript
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTypeAlias

/**
 * A Kotlin file's declarations as a tree, for File Structure, as IntelliJ's popup shows them: classes, objects and
 * enum entries holding their members (a primary constructor's properties first), functions with their parameters'
 * types and their type (`area(Double): Double`), properties with their type, type aliases; none inside a function.
 * Parsed alone ([KotlinParsing]), as written, without resolution: a type not written is not shown.
 */
object KotlinStructure {
    fun of(name: String, text: String): List<StructureNode> {
        val normal = text.replace("\r\n", "\n")
        return KotlinParsing.parse(name, normal) { file ->
            val starts = ArrayList<Int>().apply { add(0); for ((i, c) in normal.withIndex()) if (c == '\n') add(i + 1) }
            fun place(offset: Int): Place {
                val line = starts.binarySearch(offset).let { if (it >= 0) it else -it - 2 }
                return Place(line, offset - starts[line])
            }
            fun node(declaration: KtNamedDeclaration, kind: KotlinCompletions.Kind, name: String, detail: String?, children: List<StructureNode> = emptyList()): StructureNode {
                val (mark, tint) = KotlinCompletion.mark(kind)
                val range = declaration.textRange
                return StructureNode(name, detail, mark, tint, place(declaration.nameIdentifier?.textOffset ?: declaration.textOffset), place(range.startOffset), place(range.endOffset), children)
            }
            fun typeOf(declaration: KtCallableDeclaration): String? = declaration.typeReference?.text?.let { ": " + it.compact() }
            fun nodes(declarations: List<KtDeclaration>): List<StructureNode> = declarations.flatMap { declaration ->
                when (declaration) {
                    is KtEnumEntry -> listOfNotNull(declaration.name?.let { node(declaration, KotlinCompletions.Kind.ENUM_ENTRY, it, null, nodes(declaration.declarations)) })
                    is KtClassOrObject -> {
                        val kind = when {
                            declaration is KtObjectDeclaration -> KotlinCompletions.Kind.OBJECT
                            declaration is KtClass && declaration.isInterface() -> KotlinCompletions.Kind.INTERFACE
                            declaration is KtClass && declaration.isEnum() -> KotlinCompletions.Kind.ENUM
                            else -> KotlinCompletions.Kind.CLASS
                        }
                        val shown = declaration.name ?: if (declaration is KtObjectDeclaration && declaration.isCompanion()) "Companion" else return@flatMap emptyList()
                        val properties = declaration.primaryConstructorParameters.filter { it.hasValOrVar() }.mapNotNull { parameter ->
                            parameter.name?.let { node(parameter, KotlinCompletions.Kind.PROPERTY, it, typeOf(parameter)) }
                        }
                        listOf(node(declaration, kind, shown, null, properties + nodes(declaration.declarations)))
                    }
                    is KtNamedFunction -> listOfNotNull(declaration.name?.let { named ->
                        val receiver = declaration.receiverTypeReference?.text?.let { it.compact() + "." }.orEmpty()
                        val parameters = declaration.valueParameters.joinToString(", ", "(", ")") { it.typeReference?.text?.compact() ?: it.name.orEmpty() }
                        node(declaration, KotlinCompletions.Kind.FUNCTION, receiver + named, parameters + typeOf(declaration).orEmpty())
                    })
                    is KtSecondaryConstructor -> listOf(node(declaration, KotlinCompletions.Kind.FUNCTION, "constructor", declaration.valueParameters.joinToString(", ", "(", ")") { it.typeReference?.text?.compact().orEmpty() }))
                    is KtProperty -> listOfNotNull(declaration.name?.let { named ->
                        val receiver = declaration.receiverTypeReference?.text?.let { it.compact() + "." }.orEmpty()
                        node(declaration, KotlinCompletions.Kind.PROPERTY, receiver + named, typeOf(declaration))
                    })
                    is KtTypeAlias -> listOfNotNull(declaration.name?.let { node(declaration, KotlinCompletions.Kind.TYPE_ALIAS, it, declaration.getTypeReference()?.text?.let { t -> " = " + t.compact() }) })
                    is KtScript -> nodes(declaration.declarations)
                    else -> emptyList()
                }
            }
            nodes(file.declarations)
        }
    }

    /** [this] type, as written, on one line with single spaces. */
    private fun String.compact(): String = replace(Regex("""\s+"""), " ")
}
