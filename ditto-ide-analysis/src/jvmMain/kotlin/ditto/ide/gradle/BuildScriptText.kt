package ditto.ide.gradle

/**
 * A Gradle build script's text, Kotlin's or Groovy's, as the blocks and statements it is written as, for a build no Gradle
 * reads ([GradleText]): nothing of it is run. Comments are left out; what stands in quotes is kept as written.
 */
internal class BuildScriptText private constructor(
    /** What stands before a block's brace (`commonMain.dependencies`, `val desktop by creating`), or a whole statement without one. */
    val head: String,
    val statements: List<BuildScriptText>,
) {
    /** All of it as one text, its comments left out. */
    val text: String by lazy { if (statements.isEmpty()) head else statements.joinToString("\n", "$head {\n", "\n}") { it.text } }

    /** This statement and every one inside it. */
    fun all(): Sequence<BuildScriptText> = sequence {
        yield(this@BuildScriptText)
        for (statement in statements) yieldAll(statement.all())
    }

    /** The blocks named [name] directly inside, whatever is called on them or given to them (`plugins`, `kotlin`). */
    fun blocks(name: String): List<BuildScriptText> = statements.filter { it.head == name || it.head.startsWith("$name(") || it.head == "configure<$name>" }

    companion object {
        fun of(text: String): BuildScriptText = Reader(text).read()

        /** What stands in quotes in [text], none with a value put in. */
        fun strings(text: String): List<String> = STRING.findAll(text).map { it.groupValues[2] }.filter { '$' !in it }.toList()

        private val STRING = Regex("""(["'])((?:(?!\1).)*)\1""")
    }

    private class Reader(private val text: String) {
        private var at = 0

        fun read(): BuildScriptText = BuildScriptText("", inside())

        /** The statements up to the brace that closes them, or the end. */
        private fun inside(): List<BuildScriptText> {
            val found = ArrayList<BuildScriptText>()
            val head = StringBuilder()
            var parentheses = 0
            // Blocks in a call's arguments (`include(listOf("a").map { ":$it" })`) are inside its statement.
            var within = ArrayList<BuildScriptText>()
            fun end() {
                val written = head.toString().trim()
                if (written.isNotEmpty() || within.isNotEmpty()) found += BuildScriptText(written, within)
                head.clear()
                within = ArrayList()
            }
            while (at < text.length) {
                val c = text[at]
                when {
                    text.startsWith("//", at) -> at = text.indexOf('\n', at).let { if (it < 0) text.length else it }
                    text.startsWith("/*", at) -> at = text.indexOf("*/", at + 2).let { if (it < 0) text.length else it + 2 }
                    c == '"' || c == '\'' -> head.append(quoted(c))
                    c == '{' -> {
                        at++
                        within += inside()
                        if (parentheses == 0 && !goesOn()) end()
                    }
                    c == '}' -> {
                        at++
                        end()
                        return found
                    }
                    c == '\n' || c == ';' -> {
                        at++
                        if (parentheses == 0 && !(c == '\n' && (goesOn() || head.trimEnd().endsWith(',')))) end() else head.append(' ')
                    }
                    else -> {
                        if (c == '(' || c == '[') parentheses++
                        if ((c == ')' || c == ']') && parentheses > 0) parentheses--
                        head.append(c)
                        at++
                    }
                }
            }
            end()
            return found
        }

        /** Whether what comes next is said of what came before (`.forEach`, `.get()`). */
        private fun goesOn(): Boolean {
            var next = at
            while (next < text.length && text[next].isWhitespace()) next++
            return next < text.length && (text[next] == '.' && text.getOrNull(next + 1) != '.' || text.startsWith("?.", next))
        }

        private fun quoted(quote: Char): String {
            val start = at
            val three = quote.toString().repeat(3)
            if (text.startsWith(three, at)) {
                at = text.indexOf(three, at + 3).let { if (it < 0) text.length else it + 3 }
                return text.substring(start, at)
            }
            at++
            while (at < text.length && text[at] != quote && text[at] != '\n') at += if (text[at] == '\\') 2 else 1
            if (at < text.length && text[at] == quote) at++
            at = at.coerceAtMost(text.length)
            return text.substring(start, at)
        }
    }
}
