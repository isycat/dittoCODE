package ditto.ide.code.kotlin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KotlIntelligenceTest {

    private val intel = KotlIntelligence("hello.kotl")

    @Test
    fun validKotlScriptProducesZeroDiagnostics() {
        val code = """
            fun greet(name: String, count: Int = 1): String =
                "Hello, ${'$'}name!" + if (count > 1) " (x${'$'}count)" else ""

            val names = listOf("kotl", "dittoCODE", "WebAssembly")
            for (i in 0..<names.size) {
                println(greet(names[i], i + 1))
            }
            val squares = (1..5).map { it * it }
            println("Squares: ${'$'}{squares.joinToString(", ")}")
        """.trimIndent()
        assertEquals(emptyList(), intel.diagnose(code))
    }

    @Test
    fun syntaxAndSemanticErrorsReportLineAndColumn() {
        val syntaxErr = intel.diagnose("val x = \nprintln(1)")
        assertTrue(syntaxErr.isNotEmpty(), "Expected syntax diagnostic")
        assertTrue(syntaxErr.first().error)

        val semanticErr = intel.diagnose("val x = unknownSymbol + 1")
        assertTrue(semanticErr.isNotEmpty(), "Expected semantic diagnostic")
        assertEquals(0, semanticErr.first().start.line)
        assertTrue(semanticErr.first().message?.isNotBlank() == true)
    }

    @Test
    fun missingClosingParenWithTrailingBlankLinesMarksCodeLineNotBlankLine() {
        val code = "val squares = (1..5).map { it * it }\nprintln(\"Squares: \${squares.joinToString(\", \")}\"\n\n"
        val errs = intel.diagnose(code)
        assertTrue(errs.isNotEmpty(), "Expected syntax diagnostic for missing ')'")
        assertEquals(1, errs.first().start.line, "Diagnostic should land on the println line, not the trailing blank line: $errs")
    }

    @Test
    fun reportsMultipleSemanticErrorsAcrossTopLevelAndFunctionBody() {
        val code = """
            val a = unknownOne + 1
            val b: Int = "hello"
            fun helper(n: Int): Int {
                val x = missingInFun
                val y = alsoMissingInFun
                return n + 1
            }
            println(unknownTail)
        """.trimIndent()
        val errs = intel.diagnose(code)
        assertEquals(listOf(0, 1, 3, 4, 7), errs.map { it.start.line }, "Expected all five semantic errors: $errs")
    }

    @Test
    fun suppressesCascadeForFailedDeclarationWhileStillReportingLaterErrors() {
        val code = """
            val broken = unknownInit + 1
            println(broken)
            val other = unknownSecond
        """.trimIndent()
        val errs = intel.diagnose(code)
        assertEquals(listOf(0, 2), errs.map { it.start.line }, "Expected cascade on 'broken' to be suppressed: $errs")
    }

    @Test
    fun reportsMultipleSyntaxAndSemanticErrorsInOneScript() {
        val code = """
            val a = (1 + 2
            val b = unknownAfterSyntax
            val c =
            val d: Int = "wrong"
        """.trimIndent()
        val errs = intel.diagnose(code)
        val lines = errs.map { it.start.line }
        assertTrue(0 in lines, "Expected syntax error on line 0: $errs")
        assertTrue(1 in lines, "Expected semantic error on line 1: $errs")
        assertTrue(3 in lines, "Expected semantic error on line 3: $errs")
        assertTrue(errs.size >= 3, "Expected at least 3 diagnostics, got: $errs")
    }

    @Test
    fun marksFullTokenAndLiteralSpansNotSingleCharacters() {
        val strCode = """val x: Int = "hello""""
        val strErr = intel.diagnose(strCode).single()
        assertEquals("\"hello\"", strCode.substring(strErr.start.column, strErr.end.column), "String literal span: $strErr")

        val floatCode = "val x: Int = 3.14"
        val floatErr = intel.diagnose(floatCode).single()
        assertEquals("3.14", floatCode.substring(floatErr.start.column, floatErr.end.column), "Float literal span: $floatErr")

        val charCode = "val x: Int = 'z'"
        val charErr = intel.diagnose(charCode).single()
        assertEquals("'z'", charCode.substring(charErr.start.column, charErr.end.column), "Char literal span: $charErr")

        val identCode = "val x = unknownSymbol + 1"
        val identErr = intel.diagnose(identCode).single()
        assertEquals("unknownSymbol", identCode.substring(identErr.start.column, identErr.end.column), "Identifier span: $identErr")

        val parenCode = """val x: Int = ("a" + "b")"""
        val parenErr = intel.diagnose(parenCode).single()
        assertEquals("(\"a\" + \"b\")", parenCode.substring(parenErr.start.column, parenErr.end.column), "Parenthesized expr span: $parenErr")
    }

    @Test
    fun topLevelCompletionOffersStdlibAndBufferSymbols() {
        val code = """
            fun greet(name: String): String = "Hi ${'$'}name"
            val result = gr
        """.trimIndent()
        val offers = intel.complete(code, code.length - 2, code.length)
        assertTrue(offers.any { it.text == "greet" }, "Expected local fun greet in ${offers.map { it.text }}")

        val printCode = "pr"
        val printOffers = intel.complete(printCode, 0, printCode.length)
        assertTrue(printOffers.any { it.text == "println" }, "Expected stdlib println in ${printOffers.map { it.text }}")
        assertTrue(printOffers.any { it.text == "print" }, "Expected stdlib print in ${printOffers.map { it.text }}")
    }

    @Test
    fun dotCompletionOffersMembersAndExtensionsForInferredReceivers() {
        val listCode = """
            val names = listOf("kotl", "dittoCODE")
            names.
        """.trimIndent()
        val listOffers = intel.complete(listCode, listCode.length, listCode.length)
        val listNames = listOffers.map { it.text }
        assertTrue("size" in listNames, "Expected size in $listNames")
        assertTrue("map" in listNames, "Expected map in $listNames")
        assertTrue("joinToString" in listNames, "Expected joinToString in $listNames")

        val strCode = """"hello"."""
        val strOffers = intel.complete(strCode, strCode.length, strCode.length)
        val strNames = strOffers.map { it.text }
        assertTrue("length" in strNames, "Expected length in $strNames")

        val rangeCode = "(1..5)."
        val rangeOffers = intel.complete(rangeCode, rangeCode.length, rangeCode.length)
        val rangeNames = rangeOffers.map { it.text }
        assertTrue("map" in rangeNames, "Expected map in $rangeNames")
    }

    @Test
    fun hoverDocumentationReturnsSignaturesForLocalAndStdlib() {
        val code = "fun greet(name: String): String = name\nprintln(greet(\"x\"))"
        val printlnDoc = intel.documentation(code, code.indexOf("println") + 2)
        assertNotNull(printlnDoc)
        assertTrue("println" in printlnDoc, "Unexpected doc: $printlnDoc")

        val greetDoc = intel.documentation(code, code.lastIndexOf("greet") + 2)
        assertNotNull(greetDoc)
        assertTrue("greet" in greetDoc && "String" in greetDoc, "Unexpected doc: $greetDoc")
    }

    /** Natively a stack that runs out ends the program: what nests far past any code is not checked, and the text around it stands. */
    @Test
    fun codeNestedFarDeeperThanAStackHoldsIsNotChecked() {
        val r = { s: String -> s.repeat(100_000) }
        for (text in listOf(
            "val a = " + r("(") + "1" + r(")"), "fun f() " + r("{\n") + r("}\n"), "val a = " + r("\"\${") + "1" + r("}\""),
            "val a: " + r("List<") + "Int" + r(">") + " = 1", "class A " + r("{ class A "), "val a: " + r("(A<") + "Int" + r(">)") + " = 1",
        )) assertEquals(emptyList(), intel.diagnose(text), text.take(20))
        assertEquals(emptyList(), intel.diagnose("val a = " + "(".repeat(30) + "1" + ")".repeat(30)))
    }
}
