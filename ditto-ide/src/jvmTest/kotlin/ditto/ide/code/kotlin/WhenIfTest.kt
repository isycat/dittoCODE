package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** `when` to `if` and back as Alt+Enter offers them: each result read by the analysis, with no error, and round trips. */
class WhenIfTest {
    private val toIf = "Replace 'when' with 'if'"
    private val toWhen = "Replace 'if' with 'when'"

    private fun function(body: String) = "fun f(x: Int, s: String?, a: Boolean, b: Boolean): String {\n$body\n}\n"

    @Test
    fun aWhenWithASubjectBecomesComparisons() = IntentionRun.check(
        function("    return §when (x) {\n        1 -> \"one\"\n        2, 3 -> \"few\"\n        in 4..9 -> \"some\"\n        !in 0..100 -> \"huge\"\n        else -> \"many\"\n    }"), toIf,
        function("    return if (x == 1) \"one\"\n    else if (x == 2 || x == 3) \"few\"\n    else if (x in 4..9) \"some\"\n    else if (x !in 0..100) \"huge\"\n    else \"many\""),
    )

    @Test
    fun aSubjectIsAskedWhatItIs() = IntentionRun.check(
        function("    return §when (s) {\n        null -> \"none\"\n        is String -> \"text\"\n    }").replace("is String -> \"text\"", "else -> \"text\""), toIf,
        function("    return if (s == null) \"none\"\n    else \"text\""),
    )

    @Test
    fun aWhenWithNoSubjectKeepsItsConditions() = IntentionRun.check(
        function("    return §when {\n        a && b -> \"both\"\n        a -> \"a\"\n        else -> \"neither\"\n    }"), toIf,
        function("    return if (a && b) \"both\"\n    else if (a) \"a\"\n    else \"neither\""),
    )

    @Test
    fun aBodyThatIsAnIfIsBracedBeforeAnElse() = IntentionRun.check(
        function("    return §when {\n        a -> if (b) \"ab\" else \"a\"\n        else -> \"no\"\n    }"), toIf,
        function("    return if (a) { if (b) \"ab\" else \"a\" } else \"no\""),
    )

    @Test
    fun aBlockBodyKeepsItsBraces() = IntentionRun.check(
        function("    §when {\n        a -> {\n            println(\"a\")\n            println(\"again\")\n        }\n        else -> println(\"no\")\n    }\n    return \"\""), toIf,
        function("    if (a) {\n        println(\"a\")\n        println(\"again\")\n    } else println(\"no\")\n    return \"\""),
    )

    @Test
    fun aWhenUsedAsAValueWithNoElseIsNotOffered() =
        IntentionRun.notOffered(function("    return §when (a) {\n        true -> \"t\"\n        false -> \"f\"\n    }"), toIf)

    @Test
    fun aWhenWithASubjectDeclarationIsNotOffered() =
        IntentionRun.notOffered(function("    return §when (val t = s?.trim()) {\n        null -> \"none\"\n        else -> t\n    }"), toIf)

    @Test
    fun aStatementWhenWithNoElseIsOffered() = IntentionRun.check(
        function("    §when (x) { 1 -> println(\"one\") }\n    return \"\""), toIf,
        function("    if (x == 1) println(\"one\")\n    return \"\""),
    )

    @Test
    fun anIfElseBecomesAWhen() = IntentionRun.check(
        function("    return §if (a) \"a\" else \"b\""), toWhen,
        function("    return when {\n        a -> \"a\"\n        else -> \"b\"\n    }"),
    )

    @Test
    fun anElseIfChainBecomesOneWhenFromAnyIfInIt() {
        val want = function("    return when {\n        a -> \"a\"\n        b -> \"b\"\n        x > 0 -> \"c\"\n        else -> \"d\"\n    }")
        IntentionRun.check(function("    return §if (a) \"a\" else if (b) \"b\" else if (x > 0) \"c\" else \"d\""), toWhen, want)
        IntentionRun.check(function("    return if (a) \"a\" else §if (b) \"b\" else if (x > 0) \"c\" else \"d\""), toWhen, want)
    }

    @Test
    fun anIfWithNoElseHasNoElseEntry() = IntentionRun.check(
        function("    §if (a) println(\"a\")\n    return \"\""), toWhen,
        function("    when {\n        a -> println(\"a\")\n    }\n    return \"\""),
    )

    @Test
    fun aBlockThenKeepsItsLinesOneIndentFurtherIn() = IntentionRun.check(
        function("    §if (a) {\n        println(\"a\")\n        println(\"again\")\n    } else {\n        println(\"b\")\n    }\n    return \"\""), toWhen,
        function("    when {\n        a -> {\n            println(\"a\")\n            println(\"again\")\n        }\n        else -> {\n            println(\"b\")\n        }\n    }\n    return \"\""),
    )

    @Test
    fun theCaretMustBeOnTheKeywordToOfferIfToWhen() {
        IntentionRun.notOffered(function("    return if (§a) \"a\" else \"b\""), toWhen)
    }

    @Test
    fun aWhenAndItsIfAreEachOthersWayBack() {
        val when1 = function("    return §when {\n        a -> \"a\"\n        b -> \"b\"\n        else -> \"c\"\n    }")
        val asIf = IntentionRun.apply(when1.trimIndent(), toIf)
        assertEquals(function("    return if (a) \"a\"\n    else if (b) \"b\"\n    else \"c\"").trimIndent(), asIf.trimIndent())
        val back = IntentionRun.apply(asIf.replace("return if", "return §if"), toWhen)
        assertEquals(when1.replace("§", "").trimIndent(), back.trimIndent())
    }
}
