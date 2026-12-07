package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test

/** De Morgan's law as Alt+Enter offers it on `&&` and `||`: each result is read by the analysis, with no error. */
class DeMorgansLawTest {
    private fun function(body: String) = "fun f(a: Boolean, b: Boolean, c: Boolean, n: Int, s: String?): Boolean {\n    return $body\n}\n"

    private fun check(from: String, action: String, to: String) =
        IntentionRun.check(function(from), action, function(to))

    @Test
    fun anAndBecomesTheNegationOfAnOrOfNegations() = check("a §&& b", "Replace '&&' with '||'", "!(!a || !b)")

    @Test
    fun anOrBecomesTheNegationOfAnAndOfNegations() = check("a == b §|| c", "Replace '||' with '&&'", "!(a != b && !c)")

    @Test
    fun aChainIsTakenWholeFromAnyOperatorInIt() {
        check("a && b §&& c", "Replace '&&' with '||'", "!(!a || !b || !c)")
        check("a && §b && c", "Replace '&&' with '||'", "!(!a || !b || !c)")
    }

    @Test
    fun anOperandsNegationIsTakenOffAndAComparisonTurnsToItsOpposite() {
        check("!a §&& n > 1", "Replace '&&' with '||'", "!(a || n <= 1)")
        check("n == 0 §&& s !is String", "Replace '&&' with '||'", "!(n != 0 || s is String)")
        check("n in 1..2 §&& n !in 5..6", "Replace '&&' with '||'", "!(n !in 1..2 || n in 5..6)")
    }

    @Test
    fun aParenthesisedOperandIsNegatedAsAWhole() = check("(a || b) §&& !c", "Replace '&&' with '||'", "!(!(a || b) || c)")

    @Test
    fun aNegatedChainHasTheNegationGoneIn() = check("!(a §&& b)", "Replace '&&' with '||'", "!a || !b")

    @Test
    fun aChainInsideParenthesesIsTakenAlone() = check("(a §&& b) || c", "Replace '&&' with '||'", "(!(!a || !b)) || c")

    @Test
    fun aCallOrAPropertyTakesAPlainNegation() = check("c.not() §&& s.isNullOrEmpty()", "Replace '&&' with '||'", "!(!c.not() || !s.isNullOrEmpty())")

    @Test
    fun noOtherOperatorOffersIt() {
        IntentionRun.notOffered(function("n §+ 1 > 0"), "Replace '&&' with '||'")
        IntentionRun.notOffered(function("n §+ 1 > 0"), "Replace '||' with '&&'")
    }
}
