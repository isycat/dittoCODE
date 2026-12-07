package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test

/** Concatenation to template and back, as Alt+Enter offers them: each result read by the analysis, with no error. */
class ConcatenationTemplateTest {
    private fun function(body: String) =
        "fun f(name: String, count: Int, items: List<String>, c: Char, flag: Boolean, s: String?): String {\n    return $body\n}\n"

    private fun toTemplate(from: String, to: String) =
        IntentionRun.check(function(from), "Convert concatenation to template", function(to))

    private fun toConcatenation(from: String, to: String) =
        IntentionRun.check(function(from), "Convert template to concatenated string", function(to))

    @Test
    fun literalsNamesAndExpressionsBecomeTheTemplate() {
        toTemplate("§\"Hello, \" + name + \"!\"", "\"Hello, \$name!\"")
        toTemplate("§\"There are \" + count + \" items: \" + items.joinToString()", "\"There are \$count items: \${items.joinToString()}\"")
    }

    @Test
    fun aParenthesisedOperandLosesItsParentheses() = toTemplate("na§me + \" has \" + (count * 2) + \" halves\"", "\"\$name has \${count * 2} halves\"")

    @Test
    fun aNameFollowedByAnIdentifierCharacterIsBraced() = toTemplate("name §+ \"s\" + count", "\"\${name}s\$count\"")

    @Test
    fun aCharAndNumbersAreWrittenInPlace() = toTemplate("§\"letter \" + 'a' + 1 + 2.5", "\"letter a12.5\"")

    @Test
    fun aDollarAndAQuoteStayLiteral() = toTemplate("§\"price \\\$\" + count + '\"'", "\"price \\\$\$count\\\"\"")

    @Test
    fun aChainIsTakenWholeFromAnyPartOfIt() {
        toTemplate("name + \"x\" §+ count", "\"\${name}x\$count\"")
        toTemplate("na§me + \"x\" + count", "\"\${name}x\$count\"")
    }

    @Test
    fun aSumOfNumbersIsNotOffered() = IntentionRun.notOffered("fun f(a: Int, b: Int): Int {\n    return a §+ b\n}\n", "Convert concatenation to template")

    @Test
    fun aTemplateBecomesTheConcatenation() {
        toConcatenation("\"Hello §\$name, \$count\"", "\"Hello \" + name + \", \" + count")
        toConcatenation("\"a\${name.length}b§\"", "\"a\" + name.length + \"b\"")
    }

    @Test
    fun aValueThatBindsLooserThanPlusStandsInParentheses() = toConcatenation("\"§x\${if (flag) 1 else 2}y\${s ?: \"none\"}\"", "\"x\" + (if (flag) 1 else 2) + \"y\" + (s ?: \"none\")")

    @Test
    fun aTemplateOpeningWithANonStringGetsAnEmptyStringBefore() {
        toConcatenation("\"§\$count\$name\"", "\"\" + count + name")
        toConcatenation("\"§\$name\$count\"", "name + count")
    }

    @Test
    fun aTemplateOfOneValueIsAStringStill() = toConcatenation("\"§\$count\"", "\"\" + count")

    @Test
    fun aTemplateWithNoValueIsNotOffered() = IntentionRun.notOffered(function("\"plain §text\""), "Convert template to concatenated string")
}
