package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test

/** Calls into `with`, `run`, `also` and `apply`: each result read by the analysis, with no error. */
class ScopeFunctionTest {
    private fun function(body: String) =
        "fun f(names: List<String>, text: String?, other: String) {\n$body\n}\n"

    @Test
    fun aCallChainBecomesWithOrRunOnItsName() {
        IntentionRun.check(function("    println(§names.firstOrNull())"), "Convert to with", function("    println(with(names) { firstOrNull() })"))
        IntentionRun.check(function("    println(§names.firstOrNull())"), "Convert to run", function("    println(names.run { firstOrNull() })"))
    }

    @Test
    fun aWholeChainGoesInsideItsFirstName() =
        IntentionRun.check(function("    §names.map { it.uppercase() }.filter(String::isNotBlank)"), "Convert to run", function("    names.run { map { it.uppercase() }.filter(String::isNotBlank) }"))

    @Test
    fun theLambdaParameterItStaysNamedInside() =
        IntentionRun.check(function("    names.forEach { println(§it.trim()) }"), "Convert to with", function("    names.forEach { println(with(it) { it.trim() }) }"))

    @Test
    fun aCallEndingInALambdaIsNotOffered() {
        IntentionRun.notOffered(function("    §names.forEach { println(it) }"), "Convert to with")
        IntentionRun.notOffered(function("    §names.forEach { println(it) }"), "Convert to run")
    }

    @Test
    fun aPropertyOrAnOperandOrAnInitializerIsNotOffered() {
        IntentionRun.notOffered(function("    println(§names.size)"), "Convert to run")
        IntentionRun.notOffered(function("    println(1 + §names.size.hashCode())"), "Convert to run")
        IntentionRun.notOffered(function("    val first = §names.firstOrNull()"), "Convert to run")
    }

    @Test
    fun aDeclarationAndTheCallsAfterItBecomeAlsoOrApply() {
        val from = function("    val builder = §StringBuilder()\n    builder.append(\"a\")\n    builder.append(other).append(1)\n    println(builder)")
        IntentionRun.check(from, "Convert to also", function("    val builder = StringBuilder().also {\n        it.append(\"a\")\n        it.append(other).append(1)\n    }\n    println(builder)"))
        IntentionRun.check(from, "Convert to apply", function("    val builder = StringBuilder().apply {\n        append(\"a\")\n        append(other).append(1)\n    }\n    println(builder)"))
    }

    @Test
    fun theStatementsAfterTheDeclarationOfferItToo() =
        IntentionRun.check(function("    val builder = StringBuilder()\n    §builder.append(\"a\")"), "Convert to apply", function("    val builder = StringBuilder().apply {\n        append(\"a\")\n    }"))

    @Test
    fun aValueThatIsNotACallGetsParenthesesBeforeTheScope() =
        IntentionRun.check(function("    val s = §(text ?: other)\n    s.trim()"), "Convert to also",
            function("    val s = (text ?: other).also {\n        it.trim()\n    }"))

    @Test
    fun aDeclarationWithNoCallAfterItIsNotOffered() {
        IntentionRun.notOffered(function("    val builder = §StringBuilder()\n    println(builder)"), "Convert to also")
        IntentionRun.notOffered(function("    val builder = §StringBuilder()\n    builder.length"), "Convert to also")
    }
}
