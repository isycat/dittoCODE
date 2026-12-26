package ditto.ide.gradle

import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.kotlin.KotlinUnread
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** A build known by its files' text alone, as until Gradle has read it, and in a page: its projects, source sets and what each uses, and what its code is told to be wrong. */
class GradleTextTest {
    @TempDir lateinit var root: Path

    private val library = System.getProperty("ditto.ide.wasmStdlib")
    private val platform = GradleModel.Platform(GradleModel.Platform.WASM, "js")

    private fun write(path: String, text: String): Path = root.resolve(path).also { it.createParentDirectories().writeText(text) }

    private fun sets(): Map<String, GradleModel.SourceSet> = GradleText.read(root, platform, listOf(library)).sourceSets.associateBy { it.id }

    /** A file of Kotlin in each of the source set directories [sets], so that they are there. */
    private fun code(vararg sets: String) = sets.forEach { write("$it/kotlin/Code.kt", "") }

    @Test
    fun aScriptIsReadAsItsBlocksWithoutItsComments() {
        val script = BuildScriptText.of("/* { */ plugins {\n    kotlin(\"jvm\") // }\n}\nval url = \"http://a{b\"\ninclude(\n    \":a\",\n    \":b\",\n)\nx\n    .y()\n")
        assertEquals(listOf("plugins", "val url = \"http://a{b\"", "x\n    .y()"), script.statements.map { it.head }.filter { !it.startsWith("include") }.map { it.replace(Regex("x\\s+"), "x\n    ") })
        assertEquals(listOf("kotlin(\"jvm\")"), script.blocks("plugins").single().statements.map { it.head })
        assertEquals(listOf(":a", ":b"), BuildScriptText.strings(script.statements.single { it.head.startsWith("include") }.head))
    }

    @Test
    fun projectsAreThoseTheSettingsNameWhereverTheyAre() {
        write("settings.gradle.kts", "include(\":core:model\", \"app\")\nproject(\":app\").projectDir = file(\"apps/main\")\n")
        code("core/model/src/main", "apps/main/src/main", "apps/main/src/test")
        assertEquals(setOf(":core:model:main", ":app:main", ":app:test"), sets().keys)
        assertEquals(listOf(":app:main"), sets().getValue(":app:test").friends)
    }

    @Test
    fun aMultiplatformProjectsSourceSetsDependOnEachOtherAsKotlinsHierarchyAndItsScriptSay() {
        write("settings.gradle.kts", "")
        write(
            "build.gradle.kts",
            "plugins { kotlin(\"multiplatform\") version \"2.3.0\" }\nkotlin {\n    jvm(\"desktop\")\n    iosArm64()\n    linuxX64()\n    sourceSets {\n" +
                "        val posixMain by creating { dependsOn(commonMain.get()) }\n        nativeMain.get().dependsOn(posixMain)\n    }\n}\n",
        )
        code("src/commonMain", "src/desktopMain", "src/posixMain", "src/nativeMain", "src/iosMain", "src/linuxX64Main", "src/commonTest", "src/desktopTest")
        val sets = sets()
        fun on(name: String) = sets.getValue(":$name").dependsOn.map { it.removePrefix(":") }.toSet()
        assertEquals(setOf("commonMain"), on("desktopMain"))
        assertEquals(setOf("nativeMain", "posixMain", "commonMain"), on("iosMain"))
        assertEquals(setOf("nativeMain", "posixMain", "commonMain"), on("linuxX64Main"))
        assertEquals(emptySet(), on("commonMain"))
        assertEquals(setOf("commonTest"), on("desktopTest"))
        assertEquals(setOf(":desktopMain", ":commonMain"), sets.getValue(":desktopTest").friends.toSet())
        assertEquals(listOf("-language-version", "2.3", "-api-version", "2.3"), sets.getValue(":commonMain").arguments)
        assertTrue(sets.getValue(":desktopMain").unread!!.java)
        assertTrue(!sets.getValue(":nativeMain").unread!!.java)
    }

    @Test
    fun aProjectSeesThoseItUsesAndWhatTheyGiveOnAndNoOther() {
        write("settings.gradle.kts", "include(\":app\", \":ui-kit\", \":core\", \":hidden\")\n")
        write("app/build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies {\n    implementation(projects.uiKit)\n    // implementation(project(\":hidden\"))\n}\n")
        write("ui-kit/build.gradle.kts", "plugins { kotlin(\"multiplatform\") }\nkotlin {\n    jvm()\n    js()\n    sourceSets {\n        commonMain.dependencies {\n            api(project(\":core\"))\n            implementation(project(\":hidden\"))\n        }\n    }\n}\n")
        code("app/src/main", "app/src/test", "ui-kit/src/commonMain", "ui-kit/src/jvmMain", "ui-kit/src/jsMain", "core/src/main", "hidden/src/main")
        val sets = sets()
        assertEquals(setOf(":ui-kit:commonMain", ":ui-kit:jvmMain", ":core:main"), sets.getValue(":app:main").sees.toSet())
        assertEquals(setOf(":ui-kit:commonMain", ":ui-kit:jvmMain", ":core:main"), sets.getValue(":app:test").sees.toSet())
        assertEquals(setOf(":core:main", ":hidden:main"), sets.getValue(":ui-kit:jsMain").sees.toSet())
    }

    @Test
    fun aPluginTheBuildWritesSaysWhatItsProjectsAre() {
        write("settings.gradle.kts", "include(\":core\", \":app\")\n")
        write("buildSrc/src/main/kotlin/shared.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies { implementation(project(\":core\")) }\n")
        write("app/build.gradle.kts", "plugins { id(\"shared\") }\n")
        code("core/src/main", "app/src/main")
        assertEquals(listOf(":core:main"), sets().getValue(":app:main").sees)
        assertEquals(false, sets().getValue(":app:main").unread!!.generated)
        write("app/build.gradle.kts", "plugins { id(\"org.example.generator\") }\n")
        assertEquals(true, sets().getValue(":app:main").unread!!.generated)
    }

    /** The errors shown of [path], each as the text it is shown at, the same as Java's code and as a page's. */
    private fun errors(path: String): List<String> {
        val inPage = errors(path, listOf(Path.of(library)), platform)
        assertEquals(inPage, errors(path, KotlinColouring.classpath(), GradleModel.Platform.JVM), "analysed as Java's code")
        return inPage
    }

    private fun errors(path: String, libraries: List<Path>, platform: GradleModel.Platform): List<String> {
        val file = root.resolve(path)
        val text = file.readText()
        val before = KotlinColouring.classpath to KotlinColouring.platform
        try {
            KotlinColouring.classpath = { libraries }
            KotlinColouring.platform = platform
            KotlinUnread.javaNames = setOf("System")
            GradleBuilds.buildOf(file)
            assertTrue(GradleBuilds.awaitIdle(30_000))
            val coloured = runBlocking { JvmKotlinAnalyses().colour(1, file.toString(), text, null, emptyList()) }
            return coloured.problems.filter { it.error }.map { text.substring(it.start, it.end) }
        } finally {
            GradleBuilds.forget()
            KotlinUnread.javaNames = emptySet()
            KotlinColouring.classpath = before.first
            KotlinColouring.platform = before.second
        }
    }

    private fun shop(main: String) {
        write("settings.gradle.kts", "include(\":core\", \":app\")\n")
        write("core/build.gradle.kts", "plugins { kotlin(\"multiplatform\") }\nkotlin { jvm() }\n")
        write("core/src/commonMain/kotlin/shop/Price.kt", "package shop\n\nopen class Price(val cents: Int)\nexpect fun today(): String\n")
        write("core/src/jvmMain/kotlin/shop/Today.kt", "package shop\n\nimport java.util.concurrent.locks.ReentrantLock\n\nactual fun today(): String = java.time.LocalDate.now().toString()\ntypealias Lock = ReentrantLock\n")
        write("app/build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies {\n    implementation(project(\":core\"))\n    implementation(\"org.example:library:1.0\")\n}\n")
        write("app/src/main/java/shop/app/Till.java", "")
        write("app/src/main/kotlin/shop/app/App.kt", main)
    }

    @Test
    fun whatAnotherModuleOrALibraryDeclaresIsNoError() {
        shop(
            """
            package shop.app

            import org.example.Library
            import org.example.Screen
            import org.example.assertTrue
            import shop.Lock
            import shop.Price
            import shop.today

            class Home : Screen() {
                override fun draw(state: State) = paint(state.colour)
            }

            fun main() {
                val price: Any = Price(5)
                Library.start { shown -> println(shown) }
                assertTrue(price is Library)
                price.begin()
                Lock().lock()
                println(today().length + Till.count(1) + System.nanoTime())
                org.example.more.Tools.run()
            }
            """.trimIndent(),
        )
        assertEquals(emptyList(), errors("app/src/main/kotlin/shop/app/App.kt"))
    }

    @Test
    fun whatIsWrongWhateverTheLibrariesAreIsSaid() {
        shop(
            """
            package shop.app

            import org.example.Library
            import shop.Price
            import shop.Prise

            fun main() {
                val library = Library()
                val price = Price(5)
                price.centz
                val name: String = price.cents
                nowhere(price)
                Price("5")
                library.anything()
            }
            """.trimIndent(),
        )
        assertEquals(listOf("Prise", "centz", "cents", "nowhere", "\"5\""), errors("app/src/main/kotlin/shop/app/App.kt"))
    }

    @Test
    fun gradlesModelTakesTheTextsPlaceAndAFailedReadLeavesIt() {
        shop("package shop.app\n\nimport org.example.Library\n\nval price = shop.Price(1)\n")
        val file = root.resolve("app/src/main/kotlin/shop/app/App.kt")
        val gradle = java.util.concurrent.CompletableFuture<GradleModel>()
        GradleBuilds.runs = object : GradleRuns by GradleTooling {
            override fun read(root: Path, wanted: () -> Boolean): GradleModel = try {
                gradle.get()
            } catch (failure: java.util.concurrent.ExecutionException) {
                throw checkNotNull(failure.cause)
            }
        }
        try {
            GradleBuilds.reads = true
            val build = GradleBuilds.buildOf(file)!!
            assertEquals(listOf(":core:commonMain", ":core:jvmMain"), GradleBuilds.sourceSetOf(file)!!.sees, "known before Gradle has read it")
            assertEquals(null, build.model)
            gradle.completeExceptionally(IllegalStateException("no Gradle here"))
            assertTrue(GradleBuilds.awaitIdle(30_000))
            assertEquals("no Gradle here", build.failure)
            assertEquals(":app:main", GradleBuilds.sourceSetOf(file)!!.id)
            assertTrue(GradleBuilds.unreadOf(file) != null)
        } finally {
            GradleBuilds.forget()
            GradleBuilds.reads = false
            GradleBuilds.runs = GradleTooling
        }
    }
}
