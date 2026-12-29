package ditto.ide.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionParameter
import com.sunnychung.lib.multiplatform.kotlite.model.DelegatedValue
import com.sunnychung.lib.multiplatform.kotlite.model.ExtensionProperty
import com.sunnychung.lib.multiplatform.kotlite.model.GlobalProperty
import com.sunnychung.lib.multiplatform.kotlite.model.KotlinValueHolder
import com.sunnychung.lib.multiplatform.kotlite.model.LibraryModule
import com.sunnychung.lib.multiplatform.kotlite.model.ProvidedClassDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.RuntimeValue
import com.sunnychung.lib.multiplatform.kotlite.model.SourcePosition
import com.sunnychung.lib.multiplatform.kotlite.model.StringValue

/**
 * What a kotl block of a document has besides kotl's own library, and no other kotl does: `markdown(text)`, a value
 * that shows as the Markdown it is where a block ends with it.
 */
internal object KotlBlocks : LibraryModule("Blocks") {
    private class Markdown(val text: String) {
        override fun toString() = text
    }

    private val AT = SourcePosition("Blocks", 1, 1)

    private val markdown = ProvidedClassDefinition(
        position = AT, fullQualifiedName = "Markdown", typeParameters = emptyList(), isInstanceCreationAllowed = false,
        primaryConstructorParameters = emptyList(), constructInstance = { _, _, _ -> throw UnsupportedOperationException() },
    )

    override val classes: List<ProvidedClassDefinition> = listOf(markdown)
    override val properties: List<ExtensionProperty> = emptyList()
    override val globalProperties: List<GlobalProperty> = emptyList()
    override val functions: List<CustomFunctionDefinition> = listOf(
        CustomFunctionDefinition(
            position = AT, receiverType = null, functionName = "markdown", returnType = "Markdown",
            parameterTypes = listOf(CustomFunctionParameter("text", "String")),
            executable = { interpreter, _, args, _ -> DelegatedValue(Markdown((args[0] as StringValue).value), markdown, symbolTable = interpreter.symbolTable()) },
        ),
    )

    /** The Markdown [value] is, where it is what `markdown` gives. */
    fun markdownOf(value: RuntimeValue): String? = ((value as? KotlinValueHolder<*>)?.value as? Markdown)?.text
}
