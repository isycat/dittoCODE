package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The quick fixes for common errors and findings (IDE-06): each is offered at the finding and makes error-free code. */
class QuickFixTest {
    @Test fun uselessCastIsRemoved() = IntentionRun.check(
        """
        fun f(): String {
            val s = "a" §as String
            return s
        }
        """,
        "Remove redundant cast",
        """
        fun f(): String {
            val s = "a"
            return s
        }
        """,
    )

    @Test fun uselessCastIsNotOfferedAwayFromIt() = IntentionRun.notOffered(
        """
        fun f(): String {
            val s§ = "a" as String
            return s
        }
        """,
        "Remove redundant cast",
    )

    @Test fun neededCastStays() = IntentionRun.notOffered(
        """
        fun f(x: Any): String {
            return x §as String
        }
        """,
        "Remove redundant cast",
    )

    @Test fun unnecessaryAssertionIsRemoved() = IntentionRun.check(
        """
        fun f(s: String): Int {
            return s§!!.length
        }
        """,
        "Remove unnecessary non-null assertion (!!)",
        """
        fun f(s: String): Int {
            return s.length
        }
        """,
    )

    @Test fun neededAssertionStays() = IntentionRun.notOffered(
        """
        fun f(s: String?): Int {
            return s§!!.length
        }
        """,
        "Remove unnecessary non-null assertion (!!)",
    )

    @Test fun unusedVariableIsRemovedWithItsLine() = IntentionRun.check(
        """
        fun f(): Int {
            val un§used = 5
            return 1
        }
        """,
        "Remove variable 'unused'",
        """
        fun f(): Int {
            return 1
        }
        """,
    )

    @Test fun unusedVariableKeepsWhatItsInitializerDoes() = IntentionRun.check(
        """
        fun g(): Int = 1
        fun f(): Int {
            val un§used = g()
            return 1
        }
        """,
        "Remove variable 'unused'",
        """
        fun g(): Int = 1
        fun f(): Int {
            g()
            return 1
        }
        """,
    )

    @Test fun usedVariableStays() = IntentionRun.notOffered(
        """
        fun f(): Int {
            val us§ed = 5
            return used
        }
        """,
        "Remove variable 'used'",
    )

    @Test fun variableUsedInATemplateStays() = IntentionRun.notOffered(
        """
        fun f(): String {
            val us§ed = 5
            return "${'$'}used"
        }
        """,
        "Remove variable 'used'",
    )

    @Test fun varNeverAssignedBecomesVal() = IntentionRun.check(
        """
        fun f(): Int {
            v§ar v = 3
            return v
        }
        """,
        "Change to 'val'",
        """
        fun f(): Int {
            val v = 3
            return v
        }
        """,
    )

    @Test fun varAssignedStays() = IntentionRun.notOffered(
        """
        fun f(): Int {
            v§ar v = 3
            v += 1
            return v
        }
        """,
        "Change to 'val'",
    )

    @Test fun varIncrementedStays() = IntentionRun.notOffered(
        """
        fun f(): Int {
            v§ar v = 3
            v++
            return v
        }
        """,
        "Change to 'val'",
    )

    @Test fun hidingMemberGetsOverride() = IntentionRun.check(
        """
        open class A { open fun f() {} }
        class B : A() { fun §f() {} }
        """,
        "Add 'override' modifier",
        """
        open class A { open fun f() {} }
        class B : A() { override fun f() {} }
        """,
    )

    @Test fun hidingPropertyGetsOverrideAfterModality() = IntentionRun.check(
        """
        open class A { open val p: Int = 1 }
        class B : A() { final val §p: Int = 2 }
        """,
        "Add 'override' modifier",
        """
        open class A { open val p: Int = 1 }
        class B : A() { final override val p: Int = 2 }
        """,
    )

    @Test fun mismatchedInitializerCanBeCast() = IntentionRun.check(
        """
        fun f(x: Any) {
            val i: Int = §x
            println(i)
        }
        """,
        "Cast expression 'x' to 'Int'",
        """
        fun f(x: Any) {
            val i: Int = x as Int
            println(i)
        }
        """,
    )

    @Test fun castOfABinaryIsParenthesised() = IntentionRun.check(
        """
        fun f(x: Number, y: Int) {
            val i: Int = §if (y > 0) x else x
            println(i)
        }
        """,
        "Cast expression 'if (y > 0) x else x' to 'Int'",
        """
        fun f(x: Number, y: Int) {
            val i: Int = (if (y > 0) x else x) as Int
            println(i)
        }
        """,
    )

    @Test fun mismatchedInitializerCanChangeTheType() = IntentionRun.check(
        """
        fun f(n: Int) {
            val s: String = §n
            println(s)
        }
        """,
        "Change type of 's' to 'Int'",
        """
        fun f(n: Int) {
            val s: Int = n
            println(s)
        }
        """,
    )

    @Test fun unrelatedTypesAreNotCast() = IntentionRun.notOffered(
        """
        fun f(n: Int) {
            val s: String = §n
        }
        """,
        "Cast expression 'n' to 'String'",
    )

    @Test fun mismatchedReturnCanChangeTheFunctionsType() = IntentionRun.check(
        """
        fun f(x: Any): Int {
            return §x
        }
        """,
        "Change return type of enclosing function 'f' to 'Any'",
        """
        fun f(x: Any): Any {
            return x
        }
        """,
    )

    @Test fun mismatchedReturnCanBeCast() = IntentionRun.check(
        """
        fun f(x: Any): Int {
            return §x
        }
        """,
        "Cast expression 'x' to 'Int'",
        """
        fun f(x: Any): Int {
            return x as Int
        }
        """,
    )

    @Test fun missingReturnTypeIsOffered() {
        val offered = IntentionRun.offered("fun §f() = 1")
        assertTrue("Specify return type explicitly" in offered, "$offered")
        assertEquals("fun f(): Int = 1", IntentionRun.apply("fun §f() = 1", "Specify return type explicitly"))
    }
}

/** IDE-03: an unresolved name is offered the imports the project and its libraries have for it. */
class AddImportTest {
    private val vec3 = KotlinAnalysis.Source("Vec3.kt", "package dittocode.math\n\nclass Vec3(val x: Float)\n")

    private fun libs() = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(java.nio.file.Path::of)
        .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }.map { it.toFile() }

    private fun offers(marked: String, others: List<KotlinAnalysis.Source>): Pair<String, List<KotlinIntentions.Action>> = SharedTestAnalysis.use(libs()) { analysis ->
        val caret = marked.indexOf('§')
        val text = marked.removeRange(caret, caret + 1)
        val resolved = analysis.analyse(KotlinAnalysis.Source("Use.kt", text), others) ?: error("no tree")
        text to KotlinIntentions.at(resolved, caret).filter { it.family == "Import" }
    }

    private fun applied(marked: String, others: List<KotlinAnalysis.Source>, pick: String): String = SharedTestAnalysis.use(libs()) { analysis ->
        val caret = marked.indexOf('§')
        val text = marked.removeRange(caret, caret + 1)
        val resolved = analysis.analyse(KotlinAnalysis.Source("Use.kt", text), others) ?: error("no tree")
        val listed = KotlinIntentions.at(resolved, caret).filter { it.family == "Import" }
        val action = listed.flatMap { it.choose?.actions ?: listOf(it) }.first { it.text == pick }
        KotlinChanges.apply(text, action.change())
    }

    @Test fun unresolvedTypeIsImportedFromTheProject() {
        val (_, listed) = offers("package app\n\nfun f(v: §Vec3) {}\n", listOf(vec3))
        assertEquals(listOf("Import 'dittocode.math.Vec3'"), listed.map { it.text })
        assertEquals("package app\n\nimport dittocode.math.Vec3\n\nfun f(v: Vec3) {}\n", applied("package app\n\nfun f(v: §Vec3) {}\n", listOf(vec3), "Import 'dittocode.math.Vec3'"))
    }

    @Test fun unresolvedConstructorCallIsImported() {
        val text = applied("package app\n\nfun f() = §Vec3(1f)\n", listOf(vec3), "Import 'dittocode.math.Vec3'")
        assertEquals("package app\n\nimport dittocode.math.Vec3\n\nfun f() = Vec3(1f)\n", text)
    }

    @Test fun importIsPlacedSortedAmongTheFilesOwn() {
        val text = applied("package app\n\nimport dittocode.math.Alpha\nimport dittocode.zeta.Zeta\n\nfun f(a: Alpha, z: Zeta, v: §Vec3) {}\n", listOf(vec3), "Import 'dittocode.math.Vec3'")
        assertTrue("import dittocode.math.Alpha\nimport dittocode.math.Vec3\nimport dittocode.zeta.Zeta" in text, text)
    }

    @Test fun jdkClassesAreOffered() {
        val (_, listed) = offers("package app\n\nfun f(a: §LocalDate) {}\n", emptyList())
        assertEquals(listOf("Import 'java.time.LocalDate'"), listed.map { it.text })
    }

    @Test fun libraryClassesAreOffered() {
        val (_, listed) = offers("package app\n\nfun f(a: §Random) {}\n", emptyList())
        // Kotlin's first, then Java's.
        assertEquals(listOf("Import 'kotlin.random.Random'", "Import 'java.util.Random'"), listed.single().choose!!.actions.map { it.text })
    }

    @Test fun libraryFunctionsAndPropertiesAreOffered() {
        assertEquals(listOf("Import 'kotlin.math.sqrt'"), offers("package app\n\nfun f() = §sqrt(2.0)\n", emptyList()).second.map { it.text })
        assertEquals(listOf("Import 'kotlin.math.PI'"), offers("package app\n\nval turn = 2 * §PI\n", emptyList()).second.map { it.text })
        val text = applied("package app\n\nfun f() = §sqrt(2.0)\n", emptyList(), "Import 'kotlin.math.sqrt'")
        assertEquals("package app\n\nimport kotlin.math.sqrt\n\nfun f() = sqrt(2.0)\n", text)
        assertEquals(emptyList(), IntentionRun.errors(text))
    }

    @Test fun extensionsAreOfferedAfterADotForTheirReceiver() {
        assertEquals(listOf("Import 'kotlin.math.absoluteValue'"), offers("package app\n\nfun f(x: Int) = x.§absoluteValue\n", emptyList()).second.map { it.text })
        assertEquals(listOf("Import 'kotlin.math.pow'"), offers("package app\n\nfun f(x: Double) = x.§pow(2)\n", emptyList()).second.map { it.text })
        assertEquals(emptyList(), offers("package app\n\nfun f(x: String) = x.§absoluteValue\n", emptyList()).second.map { it.text })
        // Not by its name alone, which has no receiver.
        assertEquals(emptyList(), offers("package app\n\nfun f() = §absoluteValue\n", emptyList()).second.map { it.text })
        val own = KotlinAnalysis.Source("Ext.kt", "package dittocode.math\n\nfun String.shout() = uppercase()\n")
        assertEquals(listOf("Import 'dittocode.math.shout'"), offers("package app\n\nfun f(x: String) = x.§shout()\n", listOf(own)).second.map { it.text })
        assertEquals(emptyList(), offers("package app\n\nfun f(x: Int) = x.§shout()\n", listOf(own)).second.map { it.text })
    }

    @Test fun infixFunctionsOperatorsAndConventionsAreOffered() {
        val own = KotlinAnalysis.Source("Ops.kt", """
            package ops
            class Host
            infix fun Host.shout(o: Int): Int = o
            fun Host.shine() {}
            operator fun Host.plus(o: Host) = o
            operator fun Host.plusAssign(o: Int) {}
            operator fun Host.inc() = this
            operator fun Host.unaryMinus() = 1
            operator fun Host.contains(o: Int) = true
            operator fun Host.get(o: Int) = 1
            operator fun Host.component1() = 1
            operator fun Host.component2() = 1
            operator fun Host.iterator() = listOf(1).iterator()
            operator fun Host.getValue(t: Any?, p: Any?) = 1
            operator fun Host.setValue(t: Any?, p: Any?, v: Int) {}
            object Tools { fun Host.sharpen() {} }
        """.trimIndent())
        fun names(code: String) = offers("fun f(h: ops.Host) {\n    $code\n}\n", listOf(own)).second.flatMap { it.choose?.actions ?: listOf(it) }.map { it.text.removePrefix("Import ") }
        for ((code, names) in listOf(
            "h sh§out 1" to "'ops.shout'", "h §+ h" to "'ops.plus'", "-§h" to "'ops.unaryMinus'", "1 i§n h" to "'ops.contains'", "h§[1]" to "'ops.get'",
            "var i = h; i+§+" to "'ops.inc'", "val (a, b) = h§" to "'ops.component1', 'ops.component2'", "listOf(h).map { (§a, b) -> a }" to "'ops.component1', 'ops.component2'",
            "for (i in h§) {}" to "'ops.iterator'", "val d b§y h" to "'ops.getValue'", "var d b§y h" to "'ops.getValue', 'ops.setValue'",
            "h.run { sh§ine() }" to "'ops.shine'", "h::sh§ine" to "'ops.shine'", "h.shar§pen()" to "'ops.Tools.sharpen'", "5.sec§onds" to "'kotlin.time.Duration.Companion.seconds'",
        )) assertEquals(listOf(names), names(code), code)
        assertEquals("'ops.plusAssign'", names("h +§= 1").first())
        // Not for code that sees one, nor for what is in the loop.
        assertEquals(emptyList(), names("1 §+ 1"))
        assertEquals(emptyList(), names("for (i in h) { println(§i) }"))
        val made = applied("fun f(h: ops.Host) {\n    var d b§y h\n}\n", listOf(own), "Import 'ops.getValue', 'ops.setValue'")
        assertEquals("import ops.getValue\nimport ops.setValue\n\nfun f(h: ops.Host) {\n    var d by h\n}\n", made)
    }

    @Test fun functionsAreNotOfferedAsTypes() {
        assertEquals(emptyList(), offers("package app\n\nfun f(x: §sqrt) {}\n", emptyList()).second.map { it.text })
    }

    @Test fun severalCandidatesAreAChoiceWithTheProjectsFirst() {
        val other = KotlinAnalysis.Source("Other.kt", "package dittocode.other\n\nclass Vec3\n")
        val (_, listed) = offers("package app\n\nfun f(v: §Vec3) {}\n", listOf(vec3, other))
        val chooser = listed.single()
        assertEquals("Import…", chooser.text)
        assertEquals(listOf("Import 'dittocode.math.Vec3'", "Import 'dittocode.other.Vec3'"), chooser.choose!!.actions.map { it.text })
    }

    @Test fun aNameThatResolvesIsNotOffered() {
        val (_, listed) = offers("package app\n\nimport dittocode.math.Vec3\n\nfun f(v: §Vec3) {}\n", listOf(vec3))
        assertEquals(emptyList(), listed.map { it.text })
    }

    @Test fun anUnknownNameOffersNothing() {
        val (_, listed) = offers("package app\n\nfun f(v: §NoSuchThing) {}\n", listOf(vec3))
        assertEquals(emptyList(), listed.map { it.text })
    }

    /** What is offered for [marked] in code for a page, which has Kotlin's library and no Java, and what the first makes of it. */
    private fun inPage(marked: String, family: String): Pair<List<String>, String?> =
        KotlinAnalysis(listOf(java.io.File(System.getProperty("ditto.ide.wasmStdlib"))), platform = ditto.ide.gradle.GradleModel.Platform("wasm", "js")).use { analysis ->
            val caret = marked.indexOf('§')
            val text = marked.removeRange(caret, caret + 1)
            val listed = KotlinIntentions.at(analysis.analyse(KotlinAnalysis.Source("Use.kt", text))!!, caret).filter { it.family == family }
            listed.map { it.text } to listed.firstOrNull()?.change?.invoke()?.let { change ->
                KotlinChanges.apply(text, change).also { made ->
                    assertEquals(emptyList(), analysis.analyse(KotlinAnalysis.Source("Use.kt", made))!!.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.message })
                }
            }
        }

    @Test fun codeForAPageIsOfferedKotlinsLibraryAlone() {
        assertEquals(listOf("Import 'kotlin.math.sqrt'") to "import kotlin.math.sqrt\n\nfun f() = sqrt(2.0)", inPage("fun f() = §sqrt(2.0)", "Import"))
        assertEquals(listOf("Import 'kotlin.math.absoluteValue'") to "import kotlin.math.absoluteValue\n\nfun f(x: Int) = x.absoluteValue", inPage("fun f(x: Int) = x.absolute§Value", "Import"))
        assertEquals(listOf("Import 'kotlin.random.Random'") to "import kotlin.random.Random\n\nfun f() = Random.nextInt()", inPage("fun f() = §Random.nextInt()", "Import"))
        assertEquals(listOf("Import 'kotlin.time.Duration.Companion.seconds'") to "import kotlin.time.Duration.Companion.seconds\n\nfun f() = 5.seconds", inPage("fun f() = 5.sec§onds", "Import"))
        assertEquals(emptyList<String>() to null, inPage("fun f(x: §LocalDate) {}", "Import"))
    }

    @Test fun javasMathIsReplacedByKotlinsWhereThereIsNoJava() {
        val family = "Replace with Kotlin's function"
        assertEquals(listOf("Replace with 'kotlin.math.sqrt'") to "import kotlin.math.sqrt\n\nfun f() = sqrt(2.0)", inPage("fun f() = Ma§th.sqrt(2.0)", family))
        assertEquals(listOf("Replace with 'kotlin.math.PI'") to "import kotlin.math.PI\n\nval p = PI", inPage("val p = Math.P§I", family))
        // Of another meaning in Kotlin, or not there.
        for (other in listOf("log(2.0)", "round(2.5)", "toRadians(1.0)")) assertEquals(emptyList<String>() to null, inPage("fun f() = Ma§th.$other", family), other)
        assertEquals(emptyList(), IntentionRun.offered("fun f() = Ma§th.sqrt(2.0)").filter { it.startsWith("Replace with 'kotlin") }, "Java's own resolves")
    }
}
