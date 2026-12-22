package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.openapi.util.Key
import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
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
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.psiUtil.containingClassOrObject

/**
 * Where a module's code may use some of its declarations, by its text alone, so that only the bodies there are resolved
 * to find their uses, as IntelliJ's search reads only the files its word index names.
 *
 * A body may use a declaration where it holds the declaration's name as a word, or for an operator a sign its convention
 * is written with. A class's member is used on a value of that class besides, so the body also says where it has one
 * from: it names the class, or a declaration whose type leads to it ([reach]), or it stands inside such a class.
 */
internal class KotlinMentions private constructor(private val groups: List<Group>) {
    /** Declarations of one owner: their [names], their conventions' [signs], and the names of the [owner] they are members of, if any: a companion's are its class's too. */
    private class Group(val names: Set<String>, val signs: Set<String>, val owner: Set<String>?)

    /** Where code may use the declarations. */
    interface Found {
        /** Whether [file] may use one of them. */
        fun inFile(file: KtFile): Boolean = inMember(file, TextRange(0, file.textLength)) || betweenMembers(file)

        /** Whether the member of [file] at [range] may use one of them. */
        fun inMember(file: KtFile, range: TextRange): Boolean

        /** Whether [file] names one of them outside its members: in an import, a class's header, a type alias. */
        fun betweenMembers(file: KtFile): Boolean
    }

    /** Whether a file holding [text] may use one of the declarations: false where it holds none of their names or signs. */
    fun mayBeIn(text: String): Boolean = groups.any { group -> group.names.any { it in text } || group.signs.any { it in text } }

    /**
     * Where the [files] of a module and those using it may use the declarations. With [others] (a Java class of the
     * module's) code not in [files] may give values of any of its types, so only names are looked at.
     */
    fun within(files: List<KtFile>, others: Boolean): Found {
        val aliases = files.flatMap { file -> file.importDirectives.mapNotNull { import -> import.aliasName?.let { alias -> import.importedFqName?.let { it.shortNameOrSpecial().asString() to alias } } } }
        fun aliased(names: Set<String>) = names + aliases.mapNotNull { (name, alias) -> alias.takeIf { name in names } }
        // Types a parameter of which is given a function.
        val functions = files.flatMapTo(HashSet()) { file -> file.types().filter { it is KtTypeAlias || it is KtClass && it.hasModifier(KtTokens.FUN_KEYWORD) }.mapNotNull { it.name } }
        val declared = files.flatMap { declared(it, functions) }
        val searched = groups.map { group ->
            // A class is its own type: an alias of it is another name of it.
            var names = aliased(group.names)
            do {
                val before = names.size
                names = names + declared.mapNotNull { one -> one.name.takeIf { one.alias && one.leadsTo(names) } }
            } while (names.size != before)
            Group(names, group.signs, group.owner) to group.owner?.takeIf { !others }?.let { reach(aliased(it), declared, ::aliased) }
        }
        return object : Found {
            override fun inMember(file: KtFile, range: TextRange): Boolean {
                val words = wordsOf(file)
                return searched.any { (group, reach) ->
                    (words.any(group.names, range) || group.signs.any { words.sign(it, range) }) &&
                        (reach == null || words.any(reach, range) || inside(file, range, reach) || imports(file, group))
                }
            }

            override fun betweenMembers(file: KtFile): Boolean = between(file).let { ranges -> searched.any { (group, _) -> ranges.any { wordsOf(file).any(group.names, it) } } }
        }
    }

    /** What of [file] is in none of its functions, properties, constructors with a body and initializers. */
    private fun between(file: KtFile): List<TextRange> {
        val out = ArrayList<TextRange>()
        var at = 0
        fun of(declarations: List<KtDeclaration>) {
            for (declaration in declarations) when (declaration) {
                is KtClassOrObject -> of(declaration.declarations)
                is KtTypeAlias -> {}
                else -> { out += TextRange(at, declaration.textRange.startOffset); at = declaration.textRange.endOffset }
            }
        }
        of(file.declarations)
        return out + TextRange(at, file.textLength)
    }

    /** Whether [range] of [file] is in a class whose own code has a value of a type in [reach]. */
    private fun inside(file: KtFile, range: TextRange, reach: Set<String>): Boolean =
        generateSequence<PsiElement>(file.findElementAt(range.startOffset)) { it.parent }.filterIsInstance<KtClassOrObject>().any { type ->
            type.name in reach || listOfNotNull(type.getSuperTypeList(), type.primaryConstructor).any { wordsOf(file).any(reach, it.textRange) }
        }

    /** Whether [file] imports a member of [group] by itself, as an object's can be. */
    private fun imports(file: KtFile, group: Group): Boolean = file.importDirectives.any { import ->
        import.importedFqName?.let { if (import.isAllUnder) group.owner != null && it.shortNameOrSpecial().asString() in group.owner else it.shortNameOrSpecial().asString() in group.names } == true
    }

    /** A declaration other files can name: its [name], and the code that says what its [type] is. */
    private class Declared(val name: String, val signs: Set<String>, val alias: Boolean, private val words: Words, private val type: List<TextRange>, private val of: String?) {
        /** Whether that code names one of [names], or it is an entry [of] an enum that is one. */
        fun leadsTo(names: Set<String>): Boolean = of != null && of in names || type.any { words.any(names, it) }
    }

    companion object {
        /**
         * Mentions of [declarations]; of those in [operators], by the conventions that call them too. With [anyOwner], the
         * members of other classes that override them, or that they override, as well.
         */
        fun of(declarations: List<KtNamedDeclaration>, operators: Set<KtNamedDeclaration>, anyOwner: Boolean = false): KotlinMentions =
            KotlinMentions(declarations.groupBy { declaration -> declaration.containingClassOrObject?.takeIf { !anyOwner }?.let(::ownerNames) }.map { (owner, members) ->
                val signs = members.filter { it in operators }.flatMapTo(HashSet()) { signsOf(it.name!!) }
                val (words, others) = signs.partition { it[0].isLetter() }
                Group(members.mapTo(HashSet()) { it.name!! } + words, others.toSet(), owner)
            })

        private fun ownerNames(owner: KtClassOrObject): Set<String> =
            setOfNotNull(owner.name, if (owner is KtObjectDeclaration && owner.isCompanion() || owner is KtEnumEntry) owner.containingClassOrObject?.name else null)

        /** Whether a function named [name] can be called by a convention, not its name. */
        fun isConvention(name: String): Boolean = name in SIGNS || COMPONENT.matches(name)

        private fun signsOf(name: String): List<String> = if (COMPONENT.matches(name)) listOf("(") else SIGNS[name].orEmpty()

        /**
         * The names whose values may be of the types [from], or lead to one: those, and each declaration whose type, or
         * the code its type is worked out from, names one of them already.
         */
        private fun reach(from: Set<String>, declared: List<Declared>, aliased: (Set<String>) -> Set<String>): Set<String> {
            var names = from
            var left = declared
            while (true) {
                val (found, others) = left.partition { one -> one.name in names || one.leadsTo(names) }
                val grown = aliased(names + found.map { it.name } + found.flatMap { it.signs })
                if (grown.size == names.size) return names
                names = grown
                left = others
            }
        }

        private fun declared(file: KtFile, functions: Set<String>): List<Declared> {
            val words = wordsOf(file)
            val out = ArrayList<Declared>()
            fun add(name: String?, vararg type: PsiElement?, signs: Set<String> = emptySet(), alias: Boolean = false, of: String? = null) {
                if (name != null) out += Declared(name, signs, alias, words, type.mapNotNull { it?.textRange }, of)
            }
            fun of(declarations: List<KtDeclaration>) {
                for (declaration in declarations) when (declaration) {
                    is KtTypeAlias -> add(declaration.name, declaration.getTypeReference(), alias = true)
                    is KtNamedFunction -> {
                        val made = declaration.typeReference ?: declaration.bodyExpression.takeIf { !declaration.hasBlockBody() }
                        // A function given a function calls it with what that takes. One given a value of a class makes none.
                        val given = declaration.valueParameters.map { it.typeReference }.filter {
                            val type = it?.typeElement as? KtUserType
                            type == null || type.typeArgumentList != null || type.referencedName in functions
                        }
                        val operator = declaration.hasModifier(KtTokens.OPERATOR_KEYWORD) || declaration.hasModifier(KtTokens.OVERRIDE_KEYWORD)
                        add(
                            declaration.name, made, declaration.typeParameterList, *given.toTypedArray(),
                            signs = if (operator) signsOf(declaration.name.orEmpty()).toSet() else emptySet(),
                        )
                    }
                    is KtProperty -> if (declaration.typeReference != null) add(declaration.name, declaration.typeReference)
                        else add(declaration.name, declaration.initializer, declaration.delegate, declaration.getter)
                    is KtClassOrObject -> {
                        val parameters = declaration.primaryConstructor?.valueParameters.orEmpty().filter { it.hasValOrVar() }
                        for (parameter in parameters) add(parameter.name, parameter.typeReference)
                        // Its instances have what its supertypes' members are of; a data class's come apart without a name,
                        // and an interface's may be a function given what its method takes.
                        val members = if (declaration is KtClass && declaration.isInterface()) declaration.declarations.filterIsInstance<KtCallableDeclaration>() else emptyList()
                        val parts = declaration.primaryConstructor.takeIf { (declaration as? KtClass)?.isData() == true }
                        // A class's name is its companion as a value.
                        val companions = declaration.declarations.filterIsInstance<KtObjectDeclaration>().filter { it.isCompanion() }.map { it.getSuperTypeList() }
                        add(
                            declaration.name, declaration.getSuperTypeList(), declaration.typeParameterList, parts, *companions.toTypedArray(),
                            *members.flatMap { it.valueParameters }.toTypedArray(), of = if (declaration is KtEnumEntry) declaration.containingClassOrObject?.name else null,
                        )
                        of(declaration.declarations)
                    }
                    else -> {}
                }
            }
            of(file.declarations)
            return out
        }

        /** The classes and type aliases of a file, those in classes too. */
        private fun KtFile.types(): List<KtNamedDeclaration> {
            val out = ArrayList<KtNamedDeclaration>()
            fun of(declarations: List<KtDeclaration>) {
                for (declaration in declarations) {
                    if (declaration is KtClassOrObject || declaration is KtTypeAlias) out += declaration as KtNamedDeclaration
                    if (declaration is KtClassOrObject) of(declaration.declarations)
                }
            }
            of(declarations)
            return out
        }

        private val WORDS = Key.create<Words>("ditto.ide.words")

        /** [file]'s words, read once: a tree's text never changes. */
        private fun wordsOf(file: KtFile): Words = file.getUserData(WORDS) ?: Words(file.text).also { file.putUserData(WORDS, it) }

        private val COMPONENT = Regex("""component\d+""")

        // What the code that calls an operator by its convention is written with, one character of it at least.
        private val SIGNS = mapOf(
            "plus" to listOf("+"), "minus" to listOf("-"), "times" to listOf("*"), "div" to listOf("/"), "rem" to listOf("%"),
            "plusAssign" to listOf("+="), "minusAssign" to listOf("-="), "timesAssign" to listOf("*="), "divAssign" to listOf("/="), "remAssign" to listOf("%="),
            "unaryPlus" to listOf("+"), "unaryMinus" to listOf("-"), "not" to listOf("!"), "inc" to listOf("++"), "dec" to listOf("--"),
            "rangeTo" to listOf(".."), "rangeUntil" to listOf("..<"), "contains" to listOf("in"), "compareTo" to listOf("<", ">"), "equals" to listOf("==", "!="),
            "get" to listOf("["), "set" to listOf("["), "invoke" to listOf("(", "{"),
            "iterator" to listOf("for"), "hasNext" to listOf("for"), "next" to listOf("for"),
            "getValue" to listOf("by"), "setValue" to listOf("by"), "provideDelegate" to listOf("by"),
        )
    }

    /** Where each word of [text] is, and each sign asked for. */
    private class Words(private val text: String) {
        private val at = HashMap<String, IntArray>()
        private val signs = HashMap<String, IntArray>()

        init {
            val found = HashMap<String, ArrayList<Int>>()
            var i = 0
            while (i < text.length) {
                // A name written in backticks may hold any other character.
                if (text[i] == '`') { val end = text.indexOf('`', i + 1); if (end > 0) { found.getOrPut(text.substring(i + 1, end)) { ArrayList(1) } += i } }
                if (!Character.isJavaIdentifierStart(text[i])) { i++; continue }
                val start = i
                while (i < text.length && Character.isJavaIdentifierPart(text[i])) i++
                found.getOrPut(text.substring(start, i)) { ArrayList(1) } += start
            }
            for ((word, offsets) in found) at[word] = offsets.toIntArray()
        }

        fun any(names: Set<String>, range: TextRange): Boolean =
            if (names.size < at.size) names.any { name -> at[name]?.let { within(it, range) } == true } else at.any { (word, offsets) -> word in names && within(offsets, range) }

        fun sign(sign: String, range: TextRange): Boolean = within(
            signs.getOrPut(sign) { generateSequence(text.indexOf(sign).takeIf { it >= 0 }) { from -> text.indexOf(sign, from + 1).takeIf { it >= 0 } }.toList().toIntArray() }, range,
        )

        private fun within(offsets: IntArray, range: TextRange): Boolean =
            java.util.Arrays.binarySearch(offsets, range.startOffset).let { if (it >= 0) it else -it - 1 }.let { it < offsets.size && offsets[it] < range.endOffset }
    }
}
