package ditto.ide.code.kotlin

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Parameter-name hints (IDE-07): which arguments get a name, shown as `‹name:›` before them. */
class ParameterHintsTest {
    private fun libraries() = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(java.nio.file.Path::of)
        .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }.map { it.toFile() }

    /** [text] with each hint written in as `‹name:›` before its argument. */
    private fun hinted(text: String): String = SharedTestAnalysis.use(libraries()) { analysis ->
        val resolved = analysis.analyse(KotlinAnalysis.Source("Hints.kt", text), emptyList()) ?: error("no tree")
        val out = StringBuilder(text)
        for (hint in KotlinParameterHints.of(resolved).sortedByDescending { it.offset }) out.insert(hint.offset, "‹${hint.text}›")
        out.toString()
    }

    private val declarations = """
        fun launch(speed: Float, loop: Boolean, label: String = "", count: Int = 0) {}
        fun one(value: Int) {}
        fun many(vararg names: String) {}
        fun lambda(times: Int, block: () -> Unit) {}
        class Box(val width: Int, val title: String?)
    """.trimIndent() + "\n"

    @Test fun literalsAndNullsGetTheirParametersNames() = assertEquals(
        declarations + "fun f() { launch(‹speed:›4.5f, ‹loop:›true, ‹label:›\"go\", ‹count:›-1); Box(‹width:›3, ‹title:›null) }\n",
        hinted(declarations + "fun f() { launch(4.5f, true, \"go\", -1); Box(3, null) }\n"),
    )

    @Test fun namesAndExpressionsGetNone() = assertEquals(
        declarations + "fun f(s: Float, b: Boolean) { launch(s, b, label = \"x\", count = 2); launch(‹speed:›1f, !b); one(s.toInt()) }\n",
        hinted(declarations + "fun f(s: Float, b: Boolean) { launch(s, b, label = \"x\", count = 2); launch(1f, !b); one(s.toInt()) }\n"),
    )

    @Test fun aSingleLiteralArgumentGetsItsName() = assertEquals(
        declarations + "fun f() { one(‹value:›5) }\n",
        hinted(declarations + "fun f() { one(5) }\n"),
    )

    @Test fun varargsAndLambdasGetNone() = assertEquals(
        declarations + "fun f() { many(\"a\", \"b\"); lambda(‹times:›3) { } }\n",
        hinted(declarations + "fun f() { many(\"a\", \"b\"); lambda(3) { } }\n"),
    )

    @Test fun templatesAreNotLiterals() = assertEquals(
        declarations + "fun f(n: Int) { launch(‹speed:›1f, ‹loop:›false, \"n=\${'$'}n\"); launch(‹speed:›2f, ‹loop:›true, ‹label:›\"plain\") }\n",
        hinted(declarations + "fun f(n: Int) { launch(1f, false, \"n=\${'$'}n\"); launch(2f, true, \"plain\") }\n"),
    )

    // The JDK's compiled classes keep no parameter names: they are read from its sources (src.zip), the overload by its
    // parameters' types.
    @Test fun jdkMethodsGetTheirSourcesNames() = assumeJdkSources().let { assertEquals(
        "fun f() { Thread.sleep(‹millis:›5); java.util.ArrayList<String>(‹initialCapacity:›10); StringBuilder().insert(‹offset:›0, ‹b:›true) }\n",
        hinted("fun f() { Thread.sleep(5); java.util.ArrayList<String>(10); StringBuilder().insert(0, true) }\n"),
    ) }

    // A packaged IDE's runtime image has no sources: it reads the names from the index it was packaged with.
    @Test fun aPackagedIdeReadsThemFromItsIndex() {
        assumeJdkSources()
        val text = "fun f() { Thread.sleep(5); java.util.ArrayList<String>(10) }\n"
        SharedTestAnalysis.use(libraries()) { analysis ->
            val home = java.io.File(System.getProperty("java.home"))
            val written = java.io.ByteArrayOutputStream()
            JdkParameterNames.writeIndex(JdkParameterNames.sources(home)!!, "21.0.0", written, analysis::parseJava) { it == "java.lang.Thread" || it == "java.util.ArrayList" }
            val resolved = analysis.analyse(KotlinAnalysis.Source("Hints.kt", text), emptyList()) ?: error("no tree")
            resolved.jdkNames = JdkParameterNames.ofIndex(written.toByteArray().inputStream(), "21.0.0")
            assertEquals(listOf("millis:", "initialCapacity:"), KotlinParameterHints.of(resolved).map { it.text })
            // An index made from another JDK is not read.
            assertEquals(null, JdkParameterNames.ofIndex(written.toByteArray().inputStream(), "25.0.1"))
        }
    }

    /** A JDK's source that can't be read costs that call's names alone, never the file's (CODE-51: all were gone, and nothing said so). */
    @Test fun aSourceThatCantBeReadCostsItsOwnNamesAlone() {
        val text = declarations + "fun f() { one(1); Thread.sleep(5); one(2) }\n"
        val home = kotlin.io.path.createTempDirectory("ditto-jdk").toFile()
        try {
            val zip = java.io.File(home, "src.zip")
            java.util.zip.ZipOutputStream(zip.outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("java.base/java/lang/Thread.java")); it.write("package java.lang;\n".toByteArray()) }
            SharedTestAnalysis.use(libraries()) { analysis ->
                val resolved = analysis.analyse(KotlinAnalysis.Source("Hints.kt", text), emptyList()) ?: error("no tree")
                resolved.jdkNames = JdkParameterNames.of(home) { _, _ -> error("unreadable") }
                assertEquals(listOf("value:", "value:"), KotlinParameterHints.of(resolved).map { it.text })
            }
        } finally {
            home.deleteRecursively()
        }
    }

    companion object {
        /** Skips a test that reads the JDK's sources where the JDK running it has none (a container set up before them). */
        fun assumeJdkSources() = Assumptions.assumeTrue(
            JdkParameterNames.sources(java.io.File(System.getProperty("java.home"))) != null, "the JDK has no sources (lib/src.zip): run scripts/cloud-native-setup.sh")
    }
}
