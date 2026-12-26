package ditto.ide.code.kotlin

import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.KtLintParseException
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.ruleset.standard.StandardRuleSetProvider
import org.jetbrains.kotlin.cli.extensionsStorage
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.ClassWriter
import org.jetbrains.org.objectweb.asm.MethodVisitor
import org.jetbrains.org.objectweb.asm.Opcodes
import org.jetbrains.org.objectweb.asm.commons.ClassRemapper
import org.jetbrains.org.objectweb.asm.commons.Remapper
import java.nio.file.Path

/** ktlint as [KotlinFormat] uses it, whose own classes are [KtlintClasses]' alone. */
internal interface KtlintEngine {
    /** [text] of the Kotlin file at [path] formatted; fails with [KotlinFormat.DoesNotParse] where it does not parse. */
    fun format(text: String, path: Path?): String

    /** `.editorconfig` at [path] read again. */
    fun reloadEditorConfig(path: Path)

    companion object {
        fun make(): KtlintEngine = if (KtlintLinks.made) Ktlint() else KtlintClasses(KtlintEngine::class.java.classLoader)
            .loadClass("ditto.ide.code.kotlin.Ktlint").getConstructor().newInstance() as KtlintEngine
    }
}

/** The engine over ktlint, made by [KtlintClasses] only: named by [KtlintEngine.make], never from other code. */
internal class Ktlint : KtlintEngine {
    private val engine = KtLintRuleEngine(ruleProviders = StandardRuleSetProvider().getRuleProviders())

    @Suppress("DEPRECATION") // Its replacement asks for each error; none is wanted here.
    override fun format(text: String, path: Path?): String = try {
        engine.format(Code.fromSnippetWithPath(text, path)) { _, _ -> }
    } catch (failure: KtLintParseException) {
        throw KotlinFormat.DoesNotParse(failure.line, failure.col, failure)
    }

    override fun reloadEditorConfig(path: Path) = engine.reloadEditorConfigFile(path)
}

/** Gives [configuration] where the compiler's plugins would be registered: called by ktlint's code, as [KtlintClasses] links it. */
@OptIn(org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi::class)
internal fun holdsExtensions(configuration: CompilerConfiguration) {
    configuration.extensionsStorage = CompilerPluginRegistrar.ExtensionStorage()
}

/**
 * ktlint's classes, linked to the Kotlin compiler the code is analysed with: ktlint's last release (1.8.0) is compiled
 * against Kotlin 2.2, whose syntax tree gave each declaration's node a type of its own class, and Kotlin 2.5's gives them
 * all [org.jetbrains.kotlin.KtNodeType]. Those classes' names in ktlint's are read as that one's, which has what ktlint
 * asks of them, and the compiler's configuration ktlint makes [holdsExtensions], which Kotlin 2.5's environment asks
 * for; nothing else of ktlint is changed. Without it a second compiler, 60 MB, would be shipped for ktlint alone.
 * A ktlint compiled against Kotlin 2.5 needs none of this.
 */
object KtlintLinks {
    /** Whether the program holds ktlint's classes as [linked] makes them: one compiled ahead of time, which loads none as it runs. */
    var made = false

    /** ktlint's class [bytes], linked. */
    fun linked(bytes: ByteArray): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        ClassReader(bytes).accept(object : ClassRemapper(Opcodes.API_VERSION, writer, NodeTypes) {
            override fun createMethodRemapper(methodVisitor: MethodVisitor): MethodVisitor = object : MethodVisitor(Opcodes.API_VERSION, super.createMethodRemapper(methodVisitor)) {
                override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
                    if (owner == NodeTypes.STUB && name == "createPsiFromAst") return super.visitMethodInsn(opcode, NodeTypes.NODE, "createPsi", CREATE_PSI, isInterface)
                    super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
                    if (owner == CONFIGURATION && name == "<init>") {
                        super.visitInsn(Opcodes.DUP)
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "ditto/ide/code/kotlin/KtlintKt", "holdsExtensions", "(L$CONFIGURATION;)V", false)
                    }
                }
            }
        }, 0)
        return writer.toByteArray()
    }

    /** The node types' classes that are [NODE] now. */
    private object NodeTypes : Remapper() {
        const val NODE = "org/jetbrains/kotlin/KtNodeType"
        private const val STUBS = "org/jetbrains/kotlin/psi/stubs/elements"
        const val STUB = "$STUBS/KtStubElementType"
        private val gone = setOf(STUB, "$STUBS/KtDotQualifiedExpressionElementType", "$STUBS/KtEnumEntrySuperClassReferenceExpressionElementType")

        override fun map(internalName: String): String = if (internalName in gone) NODE else internalName
    }

    private const val CONFIGURATION = "org/jetbrains/kotlin/config/CompilerConfiguration"
    private const val CREATE_PSI = "(Lorg/jetbrains/kotlin/com/intellij/lang/ASTNode;)Lorg/jetbrains/kotlin/psi/KtElement;"
}

/** ktlint's classes in a running program, each linked ([KtlintLinks]) as it is loaded. */
private class KtlintClasses(parent: ClassLoader) : ClassLoader(parent) {
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (!name.startsWith("com.pinterest.ktlint.") && name != Ktlint::class.java.name) return super.loadClass(name, resolve)
        return synchronized(getClassLoadingLock(name)) { findLoadedClass(name) ?: linked(name) }
    }

    private fun linked(name: String): Class<*> {
        val bytes = parent.getResourceAsStream(name.replace('.', '/') + ".class")?.use { it.readBytes() } ?: throw ClassNotFoundException(name)
        val made = KtlintLinks.linked(bytes)
        return defineClass(name, made, 0, made.size, parent.loadClass(name).protectionDomain)
    }
}
