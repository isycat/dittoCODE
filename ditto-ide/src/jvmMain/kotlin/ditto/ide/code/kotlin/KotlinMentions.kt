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
 *
 * A file's own declaration is named only where it can be seen: in its package, where it is imported by itself or with its
 * package, or where the package is written out ([Names.seen]); a private one, in its file. An `internal` one, or a member of
 * one, is used only by code that sees its module's (`internals`, asked of each file).
 */
internal class KotlinMentions private constructor(private val groups: List<Group>) {
    /**
     * Declarations of one owner, [internal] ones or not: their [names], with the signs of their conventions, and those of the
     * [owner] they are members of, if any: a companion's are its class's too.
     */
    private class Group(val names: Names, val owner: Names?, val internal: Boolean)

    /** A declaration by its [name] that not all code can name: a file's own, in the package [pack], or a private one, in its file [within] alone. */
    private data class Own(val pack: String, val name: String, val within: KtFile? = null)

    /**
     * Names code may write: those of members, which a value or a class before them gives, and those of files' own
     * declarations, each by what stands for it in code: itself, or its convention's signs.
     */
    private class Names {
        private val anywhere = HashSet<String>()
        private val own = HashMap<String, HashSet<Own>>()

        /** The signs among them, which are no words. */
        val signs = HashSet<String>()

        /** Adds what is written as [word], [of] a file's own declaration where not null; whether it was not there yet. */
        fun add(word: String, of: Own?): Boolean {
            if (!Character.isJavaIdentifierStart(word[0])) signs += word
            return if (of == null) anywhere.add(word) else own.getOrPut(word) { HashSet(2) }.add(of)
        }

        fun add(names: Names) = names.all { word, of -> add(word, of) }

        fun all(each: (word: String, of: Own?) -> Unit) {
            for (word in anywhere) each(word, null)
            for ((word, all) in own) for (of in all) each(word, of)
        }

        fun holds(name: String): Boolean = name in anywhere || own[name]?.any { it.name == name } == true

        /** Whether [word] in [file] may be one of them: a file's own declaration's only where the file can see that. */
        fun seen(word: String, file: FileNames): Boolean = word in anywhere || own[word]?.any(file::sees) == true ||
            file.aliases[word]?.let { of -> own[of.name]?.contains(of) } == true

        /** Whether [file] may write one of them in [range]. */
        fun writtenIn(file: FileNames, range: TextRange): Boolean = wordsIn(file, range) || signs.any { seen(it, file) && file.words.sign(it, range) }

        fun wordsIn(file: FileNames, range: TextRange): Boolean = file.words.any(range) { seen(it, file) }

        /** Whether a file holding [text] may write one of them, whatever it imports where [all] is visible. */
        fun mayBeIn(text: String, all: Boolean): Boolean = anywhere.any { it in text } || own.any { (word, of) -> word in text && (all || of.any { it.pack.split('.').all { part -> part in text } }) }
    }

    /** What the names in [file] can stand for: its package and its imports. */
    private class FileNames(val file: KtFile) {
        private val fullText = file.getUserData(KotlinAnalysis.SOURCE_TEXT) ?: file.getUserData(KotlinAnalysis.FULL_SOURCE_TEXT) ?: file.text
        val words = Words.of(fullText)
        val seesAnyway = "INVISIBLE_" in fullText
        private val pack = file.packageFqName.asString()
        // What is not Kotlin's own file (a script, a dialect's file) may be given imports it does not write.
        private val all = !file.name.endsWith(".kt")
        private val whole = file.importDirectives.filter { it.isAllUnder }.mapNotNullTo(HashSet()) { it.importedFqName?.asString() }
        private val code = TextRange(maxOf(file.importList?.textRange?.endOffset ?: 0, file.packageDirective?.textRange?.endOffset ?: 0), file.textLength)
        private val seen = HashMap<String, Boolean>()

        /** What it imports by itself, with the name it gives it there, if another. */
        private val imports: List<Pair<Own, String?>> = file.importDirectives.filter { !it.isAllUnder }.mapNotNull { import ->
            import.importedFqName?.takeIf { !it.isRoot }?.let { Own(it.parent().asString(), it.shortName().asString()) to import.aliasName }
        }
        private val imported = imports.mapTo(HashSet()) { it.first }

        /** What the names it gives its imports stand for. */
        val aliases: Map<String, Own> = imports.mapNotNull { (of, alias) -> alias?.let { it to of } }.toMap()

        /** Whether its code can name [of]: that is in its own package or an imported one, imported, or written out in the code with its package. */
        fun sees(of: Own): Boolean = if (of.within != null) of.within === file else all || of.pack == pack || of.pack in whole || of in imported ||
            of.pack.isNotEmpty() && seen.getOrPut(of.pack) { of.pack.split('.').all { part -> words.has(part, code) } }

        /** What it declares that other files can name. */
        val declared: List<Declared> by lazy { declared(this) }

        /** Its types a parameter of which is given a function. */
        val functions: List<String> by lazy { file.types().filter { it is KtTypeAlias || it is KtClass && it.hasModifier(KtTokens.FUN_KEYWORD) }.mapNotNull { it.name } }
    }

    /** Where code may use the declarations. */
    interface Found {
        /** Whether [file] may use one of them, an internal one only where it sees [internals]. */
        fun inFile(file: KtFile, internals: Boolean): Boolean = inMember(file, TextRange(0, file.textLength), internals) || betweenMembers(file, internals)

        /** Whether the member of [file] at [range] may use one of them. */
        fun inMember(file: KtFile, range: TextRange, internals: Boolean): Boolean

        /** Whether [file] names one of them outside its members: in an import, a class's header, a type alias. */
        fun betweenMembers(file: KtFile, internals: Boolean): Boolean
    }

    /** Whether the file [name] holding [text] may use one of the declarations: false where it holds none of their names or signs, or cannot see them (the internal ones without [internals]); with [unimported], as those a library's code gives everywhere, it need not import them. */
    fun mayBeIn(name: String, text: String, internals: Boolean, unimported: Boolean = false): Boolean =
        groups.any { (internals || !it.internal || seesAnyway(text)) && it.names.mayBeIn(text, all = unimported || !name.endsWith(".kt")) }

    /** Whether a file holding [text] uses what it does not see all the same, the compiler's error for it left out. */
    private fun seesAnyway(text: String): Boolean = "INVISIBLE_" in text

    /**
     * Where the [files] of a module and those using it may use the declarations. With [others] (a Java class of the
     * module's) code not in [files] may give values of any of its types, so only names are looked at.
     */
    fun within(files: List<KtFile>, others: Boolean): Found {
        val all = Project(files.map(::namesOf))
        val searched = groups.map { group ->
            Searched(all.named(group.names), group, group.owner?.takeIf { !others }?.let(all::reach))
        }
        return object : Found {
            override fun inMember(file: KtFile, range: TextRange, internals: Boolean): Boolean {
                val here = namesOf(file)
                return searched.any { one ->
                    (internals || !one.group.internal || here.seesAnyway) && one.names.writtenIn(here, range) &&
                        (one.reach == null || one.reach.writtenIn(here, range) || inside(here, range, one.reach) || imports(file, one.group))
                }
            }

            override fun betweenMembers(file: KtFile, internals: Boolean): Boolean = namesOf(file).let { here -> between(file).let { ranges -> searched.any { one -> (internals || !one.group.internal || here.seesAnyway) && ranges.any { one.names.wordsIn(here, it) } } } }
        }
    }

    /** A [group] as looked for: its [names], and those that lead to a value of its owner ([reach]); null where any code may have one. */
    private class Searched(val names: Names, val group: Group, val reach: Names?)

    /** The declarations of [files], by the words that say what their types are. */
    private class Project(files: List<FileNames>) {
        private class In(val file: FileNames, val one: Declared)

        private val naming = HashMap<String, ArrayList<In>>()

        // A member imported under another name is named by that one there; a file's own declaration, in the files that import it so.
        private val aliases = HashMap<String, HashSet<String>>()
        private val aliasing = HashMap<Own, ArrayList<Pair<FileNames, String>>>()

        init {
            val functions = files.flatMapTo(HashSet()) { it.functions }
            for (file in files) {
                for (one in file.declared) {
                    val at = In(file, one)
                    for (word in one.words) naming.getOrPut(word) { ArrayList() } += at
                    // A function given a function calls it with what that takes. One given a value of a class makes none.
                    for ((type, words) in one.given) if (type in functions) for (word in words) naming.getOrPut(word) { ArrayList() } += at
                }
                for ((alias, of) in file.aliases) {
                    aliases.getOrPut(of.name) { HashSet() } += alias
                    aliasing.getOrPut(of) { ArrayList() } += file to alias
                }
            }
        }

        /** [names] with the other names of the same: a class's type aliases, which are types of it, and those imports give. */
        fun named(names: Names): Names = grown(names) { it.alias }

        /**
         * The names whose values may be of the types [from], or lead to one: those, and each declaration whose type, or
         * the code its type is worked out from, names one of them already.
         */
        fun reach(from: Names): Names = grown(from) { true }

        private fun grown(from: Names, wanted: (Declared) -> Boolean): Names {
            val names = Names()
            val left = ArrayDeque<Pair<String, Own?>>()
            fun add(word: String, of: Own?) { if (names.add(word, of)) left += word to of }
            from.all(::add)
            val found = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Declared, Boolean>())
            fun found(at: In) {
                if (!wanted(at.one) || !found.add(at.one)) return
                add(at.one.name, at.one.own)
                for (sign in at.one.signs) add(sign, at.one.own)
                at.one.on?.let { (name, own) -> add(name, own) }
            }
            while (left.isNotEmpty()) {
                val (word, of) = left.removeFirst()
                for (at in naming[word].orEmpty()) if (of == null || at.file.sees(of)) found(at)
                if (of == null) for (alias in aliases[word].orEmpty()) add(alias, null)
                else if (word == of.name) for ((file, alias) in aliasing[of].orEmpty()) for (at in naming[alias].orEmpty()) if (at.file === file) found(at)
            }
            return names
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
    private fun inside(file: FileNames, range: TextRange, reach: Names): Boolean =
        generateSequence<PsiElement>(file.file.findElementAt(range.startOffset)) { it.parent }.filterIsInstance<KtClassOrObject>().any { type ->
            type.name?.let { reach.seen(it, file) } == true || listOfNotNull(type.getSuperTypeList(), type.primaryConstructor).any { reach.wordsIn(file, it.textRange) }
        }

    /** Whether [file] imports a member of [group] by itself, as an object's can be. */
    private fun imports(file: KtFile, group: Group): Boolean = file.importDirectives.any { import ->
        import.importedFqName?.let { if (import.isAllUnder) group.owner?.holds(it.shortNameOrSpecial().asString()) == true else group.names.holds(it.shortNameOrSpecial().asString()) } == true
    }

    /**
     * A declaration other files can name: its [name], [own] where it is in no class, and the [words] of the code that says
     * what its type is, with the enum's an entry is of; and of a function's parameters, each [given] a value of a type
     * that may be a function. An operator is used without its name: a class's on a value of the class, [on]; an extension
     * by its [signs].
     */
    private class Declared(
        val name: String, val own: Own?, val signs: List<String>, val on: Pair<String, Own?>?, val alias: Boolean, val words: Set<String>, val given: List<Pair<String, Set<String>>>,
    )

    companion object {
        /**
         * Mentions of [declarations]; of those in [operators], by the conventions that call them too. With [anyOwner], the
         * members of other classes that override them, or that they override, as well: one of those may be seen where they are not.
         */
        fun of(declarations: List<KtNamedDeclaration>, operators: Set<KtNamedDeclaration>, anyOwner: Boolean = false): KotlinMentions =
            KotlinMentions(declarations.groupBy { declaration -> declaration.containingClassOrObject?.takeIf { !anyOwner } to (!anyOwner && KotlinUsages.isWithin(declaration, KtTokens.INTERNAL_KEYWORD)) }.map { (group, members) ->
                val (owner, internal) = group
                Group(Names().apply { for (one in members) for (word in listOf(one.name!!) + if (one in operators) signsOf(one.name!!) else emptyList()) add(word, ownOf(one)) }, owner?.let(::ownerNames), internal)
            })

        /** [declaration] as a file's own; null where it is in a class. */
        private fun ownOf(declaration: KtNamedDeclaration): Own? = if (declaration.parent is KtFile) Own(declaration.containingKtFile.packageFqName.asString(), declaration.name!!) else null

        private fun ownerNames(owner: KtClassOrObject): Names = Names().apply {
            owner.name?.let { add(it, ownOf(owner)) }
            if (owner is KtObjectDeclaration && owner.isCompanion() || owner is KtEnumEntry) owner.containingClassOrObject?.let { of -> of.name?.let { add(it, ownOf(of)) } }
        }

        /** Whether a function named [name] can be called by a convention, not its name. */
        fun isConvention(name: String): Boolean = name in SIGNS || COMPONENT.matches(name)

        private fun signsOf(name: String): List<String> = if (COMPONENT.matches(name)) listOf("(") else SIGNS[name].orEmpty()

        private fun org.jetbrains.kotlin.psi.KtModifierListOwner.isPrivate(): Boolean = hasModifier(KtTokens.PRIVATE_KEYWORD)

        private fun declared(names: FileNames): List<Declared> {
            val file = names.file
            val out = ArrayList<Declared>()
            val pack = file.packageFqName.asString()
            fun of(declarations: List<KtDeclaration>, owner: KtClassOrObject?) {
                // A companion's operators are used on its class's name.
                val on = (if (owner is KtObjectDeclaration && owner.isCompanion()) owner.containingClassOrObject else owner)?.let { it.name?.let { name -> name to ownOf(it) } }
                fun add(name: String?, vararg type: PsiElement?, operator: Boolean = false, alias: Boolean = false, of: String? = null, member: Boolean = owner != null, given: List<Pair<String, TextRange>> = emptyList(), private: Boolean = false) {
                    if (name == null) return
                    val words = HashSet<String>()
                    for (one in type) if (one != null) names.words.into(words, one.textRange)
                    if (of != null) words += of
                    val signs = if (operator && !member) signsOf(name) else emptyList()
                    out += Declared(name, if (private) Own(pack, name, file) else if (member) null else Own(pack, name), signs, on.takeIf { operator }, alias, words, given.map { (type, range) -> type to HashSet<String>().also { names.words.into(it, range) } })
                }
                for (declaration in declarations) when (declaration) {
                    is KtTypeAlias -> add(declaration.name, declaration.getTypeReference(), alias = true, private = declaration.isPrivate())
                    is KtNamedFunction -> {
                        // What overrides `Any`'s own gives what that does.
                        val made = declaration.typeReference ?: declaration.bodyExpression.takeIf { !declaration.hasBlockBody() && !(declaration.hasModifier(KtTokens.OVERRIDE_KEYWORD) && declaration.name in ANYS) }
                        // A function given a function calls it with what that takes. One given a value of a class makes none.
                        val (named, given) = declaration.valueParameters.map { it.typeReference }.partition { (it?.typeElement as? KtUserType)?.typeArgumentList == null && it?.typeElement is KtUserType }
                        val operator = declaration.hasModifier(KtTokens.OPERATOR_KEYWORD) || declaration.hasModifier(KtTokens.OVERRIDE_KEYWORD)
                        add(
                            declaration.name, made, declaration.typeParameterList, *given.toTypedArray(),
                            operator = operator && isConvention(declaration.name.orEmpty()), private = declaration.isPrivate(),
                            given = named.mapNotNull { type -> (type?.typeElement as? KtUserType)?.referencedName?.let { it to type.textRange } },
                        )
                    }
                    is KtProperty -> if (declaration.typeReference != null) add(declaration.name, declaration.typeReference, private = declaration.isPrivate())
                        else add(declaration.name, declaration.initializer, declaration.delegate, declaration.getter, private = declaration.isPrivate())
                    is KtClassOrObject -> {
                        val parameters = declaration.primaryConstructor?.valueParameters.orEmpty().filter { it.hasValOrVar() }
                        for (parameter in parameters) add(parameter.name, parameter.typeReference, member = true, private = parameter.isPrivate())
                        // Its instances have what its supertypes' members are of; a data class's come apart without a name,
                        // and an interface's may be a function given what its method takes.
                        val members = if (declaration is KtClass && declaration.isInterface()) declaration.declarations.filterIsInstance<KtCallableDeclaration>() else emptyList()
                        val parts = declaration.primaryConstructor.takeIf { (declaration as? KtClass)?.isData() == true }
                        // A class's name is its companion as a value.
                        val companions = declaration.declarations.filterIsInstance<KtObjectDeclaration>().filter { it.isCompanion() }.map { it.getSuperTypeList() }
                        add(
                            declaration.name, declaration.getSuperTypeList(), declaration.typeParameterList, parts, *companions.toTypedArray(),
                            *members.flatMap { it.valueParameters }.toTypedArray(), of = if (declaration is KtEnumEntry) declaration.containingClassOrObject?.name else null, private = declaration.isPrivate(),
                        )
                        of(declaration.declarations, declaration)
                    }
                    else -> {}
                }
            }
            of(file.declarations, null)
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

        private val NAMES = Key.create<FileNames>("ditto.ide.names")

        /** [file]'s words, what they can stand for and what it declares, read once: a tree's text never changes. */
        private fun namesOf(file: KtFile): FileNames = file.getUserData(NAMES) ?: FileNames(file).also { file.putUserData(NAMES, it) }

        /** Reads what is looked for in [file] once, whichever declarations are looked for: files can be read side by side. */
        fun read(file: KtFile) { namesOf(file).run { declared; functions } }

        /** Releases cached word tables so idle memory returns to the system. */
        fun clearCache() = Words.clearCache()

        /** The functions of `Any`: an override of one gives what that does. */
        private val ANYS = setOf("equals", "hashCode", "toString")

        private val COMPONENT = Regex("""component\d+""")

        private val ASCII_START = BooleanArray(128) { Character.isJavaIdentifierStart(it) }
        private val ASCII_PART = BooleanArray(128) { Character.isJavaIdentifierPart(it) }

        // What the code that calls an operator by its convention is written with, one character of it at least.
        // Not `equals`: the compiler resolves `==` to no function, so it is no use of one ([KotlinAnalysis.Resolved.operatorUses]).
        private val SIGNS = mapOf(
            "plus" to listOf("+"), "minus" to listOf("-"), "times" to listOf("*"), "div" to listOf("/"), "rem" to listOf("%"),
            "plusAssign" to listOf("+="), "minusAssign" to listOf("-="), "timesAssign" to listOf("*="), "divAssign" to listOf("/="), "remAssign" to listOf("%="),
            "unaryPlus" to listOf("+"), "unaryMinus" to listOf("-"), "not" to listOf("!"), "inc" to listOf("++"), "dec" to listOf("--"),
            "rangeTo" to listOf(".."), "rangeUntil" to listOf("..<"), "contains" to listOf("in"), "compareTo" to listOf("<", ">"),
            "get" to listOf("["), "set" to listOf("["), "invoke" to listOf("(", "{"),
            "iterator" to listOf("for"), "hasNext" to listOf("for"), "next" to listOf("for"),
            "getValue" to listOf("by"), "setValue" to listOf("by"), "provideDelegate" to listOf("by"),
        )
    }

    /** Where each word of [text] is, in order, and each sign asked for. */
    private class Words(private val text: String) {
        private val words: ArrayList<String>
        private val starts: IntArray
        private val unique: Array<String>
        private val signs = java.util.concurrent.ConcurrentHashMap<String, IntArray>()

        companion object {
            private const val MAX_CACHED = 2048
            private val ASCII_SINGLE = Array(128) { it.toChar().toString() }
            private val cache = object : LinkedHashMap<String, Words>(512, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Words>): Boolean = size > MAX_CACHED
            }

            /** Reuses scanned words for identical source text across platforms and `mayMention`/`analyseMentions` passes. */
            fun of(text: String): Words {
                synchronized(cache) { cache[text] }?.let { return it }
                val built = Words(text)
                return synchronized(cache) { cache.putIfAbsent(text, built) ?: built }
            }

            fun clearCache() = synchronized(cache) { cache.clear() }
        }

        init {
            val cap = (text.length ushr 3).coerceAtLeast(32)
            val list = ArrayList<String>(cap)
            val once = HashMap<String, String>((cap ushr 1).coerceAtLeast(32))
            var at = IntArray(cap)
            val asciiStart = ASCII_START
            val asciiPart = ASCII_PART
            val single = ASCII_SINGLE
            var i = 0
            val length = text.length
            while (i < length) {
                val c = text[i]
                val isStart = if (c.code < 128) asciiStart[c.code] else Character.isJavaIdentifierStart(c)
                if (!isStart) {
                    // A name written in backticks may hold any other character.
                    if (c == '`') {
                        val end = text.indexOf('`', i + 1)
                        if (end > i + 1) {
                            val size = list.size
                            if (size == at.size) at = at.copyOf(at.size * 2)
                            at[size] = i
                            val word = text.substring(i + 1, end)
                            list += once.putIfAbsent(word, word) ?: word
                        }
                    }
                    i++
                    continue
                }
                val start = i++
                while (i < length) {
                    val p = text[i]
                    if (if (p.code < 128) !asciiPart[p.code] else !Character.isJavaIdentifierPart(p)) break
                    i++
                }
                val size = list.size
                if (size == at.size) at = at.copyOf(at.size * 2)
                at[size] = start
                val word = if (i - start == 1 && c.code < 128) single[c.code] else text.substring(start, i)
                list += once.putIfAbsent(word, word) ?: word
            }
            words = list
            starts = at.copyOf(list.size)
            unique = once.keys.toTypedArray()
        }

        /** Whether a word that starts in [range] is one [wanted]. */
        fun any(range: TextRange, wanted: (String) -> Boolean): Boolean {
            if (range.startOffset == 0 && range.endOffset >= text.length) {
                for (word in unique) if (wanted(word)) return true
                return false
            }
            var i = java.util.Arrays.binarySearch(starts, range.startOffset).let { if (it >= 0) it else -it - 1 }
            while (i < starts.size && starts[i] < range.endOffset) if (wanted(words[i++])) return true
            return false
        }

        fun has(word: String, range: TextRange): Boolean = any(range) { it == word }

        fun into(out: MutableSet<String>, range: TextRange) { any(range) { out += it; false } }

        fun sign(sign: String, range: TextRange): Boolean = within(
            signs.getOrPut(sign) { generateSequence(text.indexOf(sign).takeIf { it >= 0 }) { from -> text.indexOf(sign, from + 1).takeIf { it >= 0 } }.toList().toIntArray() }, range,
        )

        private fun within(offsets: IntArray, range: TextRange): Boolean =
            java.util.Arrays.binarySearch(offsets, range.startOffset).let { if (it >= 0) it else -it - 1 }.let { it < offsets.size && offsets[it] < range.endOffset }
    }
}
