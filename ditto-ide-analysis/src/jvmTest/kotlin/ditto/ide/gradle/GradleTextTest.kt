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

    /** Libraries [held], each with what it uses, whose one file is what [file] says. */
    private class Held(private val held: Map<String, List<String>>, private val file: (String) -> String = { "/libraries/$it" }) : BuildLibraries {
        val fetched = ArrayList<String>()
        override fun versions(module: String) = held.keys.filter { it.substringBeforeLast(':') == module }.map { it.substringAfterLast(':') }
        override fun uses(library: String) = held.getValue(library)
        override fun files(library: String) = listOf(file(library).also { fetched += library })
    }

    private fun <T> with(libraries: BuildLibraries, run: () -> T): T {
        val before = GradleText.libraries
        GradleText.libraries = libraries
        try {
            return run()
        } finally {
            GradleText.libraries = before
        }
    }

    @Test
    fun theVersionTakenIsTheOneNamedOrTheNearestToIt() {
        val held = listOf("1.9.0", "1.10.2", "1.11.0-RC", "1.11.0", "2.0.0")
        fun nearest(wanted: String) = BuildLibraries.nearest(held, wanted)
        assertEquals("1.10.2", nearest("1.10.2"))
        assertEquals("1.10.2", nearest("1.10.0"), "a later one of its minor version")
        assertEquals("1.10.2", nearest("1.10.9"), "an earlier one of it")
        assertEquals("1.9.0", nearest("1.6.4"), "the next later one of its major version")
        assertEquals("2.0.0", nearest(""), "the newest, for none named")
        assertEquals("2.0.0", nearest("3.1.0"))
        assertEquals(null, BuildLibraries.nearest(emptyList(), "1.0"))
    }

    @Test
    fun theLibrariesABuildNamesAreFetchedAsTheirCodeIsAsked() {
        write("settings.gradle.kts", "pluginManagement { plugins { id(\"org.jetbrains.compose\") version \"1.13.0\" } }\ninclude(\":core\", \":app\")\n")
        write(
            "gradle/libs.versions.toml",
            "[versions]\nkotlin = \"2.4.21\"\nserial = \"1.8.0\"\n[libraries]\nserial-json = { module = \"org.a:json\", version.ref = \"serial\" }\n" +
                "compose-ui = \"org.a:ui:1.0\"\nlog = { group = \"org.a\", name = \"log\", version = \"3.0\" }\n[plugins]\nmultiplatform = { id = \"org.jetbrains.kotlin.multiplatform\", version.ref = \"kotlin\" }\n[bundles]\nbase = [\n    \"log\",\n]\n",
        )
        write("core/build.gradle.kts", "plugins { kotlin(\"multiplatform\") }\nkotlin { wasmJs()\n sourceSets { commonMain.dependencies {\n api(libs.serial.json)\n implementation(libs.bundles.base)\n } } }\n")
        write(
            "app/build.gradle.kts",
            "plugins { kotlin(\"multiplatform\") }\nkotlin { wasmJs()\n sourceSets { commonMain.dependencies {\n implementation(project(\":core\"))\n implementation(compose.runtime)\n" +
                " implementation(libs.compose.ui)\n implementation(\"org.a:written:\${libs.versions.serial.get()}\")\n }\n commonTest.dependencies { implementation(kotlin(\"test\")) } } }\n",
        )
        code("core/src/commonMain", "app/src/commonMain", "app/src/commonTest")
        val held = Held(mapOf(
            "org.a:json:1.8.0" to listOf("org.a:core:1.7.0"), "org.a:core:1.7.0" to emptyList(), "org.a:core:1.8.0" to emptyList(), "org.a:log:3.0" to emptyList(),
            "org.a:ui:1.0" to listOf("org.a:core:1.8.0"), "org.a:written:1.8.0" to emptyList(), "org.a:other:1.0" to emptyList(),
            "org.jetbrains.compose.runtime:runtime:1.13.0" to emptyList(), "org.jetbrains.kotlin:kotlin-test:2.4.21" to emptyList(),
        ))
        with(held) {
            val sets = sets()
            assertEquals(emptyList(), held.fetched, "none before its code is analysed")
            fun of(id: String) = sets.getValue(id).classpath.drop(1).map { it.removePrefix("/libraries/") }.toSet()
            assertEquals(setOf("org.a:json:1.8.0", "org.a:core:1.7.0", "org.a:log:3.0"), of(":core:commonMain"))
            // What core gives on, not what it keeps to itself; one library once, in the newest version asked for.
            val app = setOf("org.a:json:1.8.0", "org.a:core:1.8.0", "org.a:ui:1.0", "org.a:written:1.8.0", "org.jetbrains.compose.runtime:runtime:1.13.0")
            assertEquals(app, of(":app:commonMain"))
            assertEquals(app + "org.jetbrains.kotlin:kotlin-test:2.4.21", of(":app:commonTest"))
            assertEquals(false, sets.getValue(":app:commonTest").unread!!.libraries, "every one is had")
        }
    }

    @Test
    fun libraryLookupsAreCachedAcrossTransitiveEdgesAndSourceSets() {
        write("settings.gradle.kts", "include(\":a\", \":b\")\n")
        write("a/build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies { implementation(\"org.a:x:1.0\")\n implementation(\"org.a:y:1.0\") }\n")
        write("b/build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies { implementation(\"org.a:x:1.0\")\n implementation(\"org.a:z:1.0\") }\n")
        code("a/src/main", "b/src/main")
        var versionCalls = 0
        var usesCalls = 0
        var filesCalls = 0
        val counting = object : BuildLibraries {
            private val graph = mapOf(
                "org.a:x:1.0" to listOf("org.a:shared:1.0"),
                "org.a:y:1.0" to listOf("org.a:shared:1.0"),
                "org.a:z:1.0" to listOf("org.a:shared:1.0"),
                "org.a:shared:1.0" to emptyList(),
            )
            override fun versions(module: String): List<String> {
                versionCalls++
                return graph.keys.filter { it.substringBeforeLast(':') == module }.map { it.substringAfterLast(':') }
            }
            override fun uses(library: String): List<String> {
                usesCalls++
                return graph.getValue(library)
            }
            override fun files(library: String): List<String> {
                filesCalls++
                return listOf("/libraries/$library")
            }
        }
        with(counting) {
            val sets = sets()
            sets.getValue(":a:main").classpath.size
            sets.getValue(":b:main").classpath.size
            // 4 unique modules (x, y, z, shared) across both source sets and 3 transitive edges to shared.
            assertEquals(4, versionCalls, "each module's versions should be looked up once across all source sets")
            assertEquals(4, usesCalls, "each library's POM uses should be read once across all source sets")
            assertEquals(4, filesCalls, "each library's files should be resolved once across all source sets")
        }
    }

    @Test
    fun exactVersionFastPathSkipsScanningAllVersionsAndReusesFiles() {
        write("settings.gradle.kts", "include(\":a\")\n")
        write("a/build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies { implementation(\"org.a:exact:1.0\")\n implementation(\"org.a:missing:2.0\") }\n")
        code("a/src/main")
        var versionCalls = 0
        var exactCalls = 0
        var filesCalls = 0
        val exact = object : BuildLibraries {
            override fun versions(module: String): List<String> {
                versionCalls++
                return if (module == "org.a:missing") listOf("1.9") else listOf("1.0")
            }
            override fun uses(library: String) = emptyList<String>()
            override fun files(library: String): List<String> {
                filesCalls++
                return listOf("/libraries/$library")
            }
            override fun exactFiles(library: String): List<String>? {
                exactCalls++
                return if (library == "org.a:exact:1.0") listOf("/libraries/$library") else null
            }
        }
        with(exact) {
            val classpath = sets().getValue(":a:main").classpath.toList()
            assertTrue(classpath.contains("/libraries/org.a:exact:1.0"))
            assertTrue(classpath.contains("/libraries/org.a:missing:1.9"))
            assertEquals(1, versionCalls, "only missing version should fall back to scanning all versions")
            assertEquals(2, exactCalls)
            assertEquals(1, filesCalls, "exact match should reuse files cached by exactFiles without calling files() again")
        }
    }

    @Test
    fun whatAScriptLeavesOpenIsNotTakenForAll() {
        write("settings.gradle.kts", "include(\":threads\", \":net\", \":plugin\", \":plain\", \":bare\")\n")
        val middle = { kind: String -> "kotlin {\n jvm()\n wasmJs()\n linuxX64()\n compilerOptions { optIn.addAll(\"a.First\", \"a.Second\") }\n sourceSets {\n val threads$kind by creating { dependsOn(common$kind.get()) }\n jvm$kind { dependsOn(threads$kind) }\n native$kind { dependsOn(threads$kind) }\n" }
        write("threads/build.gradle.kts", "plugins { kotlin(\"multiplatform\") }\n" + middle("Main") + " }\n}\n")
        write("net/build.gradle.kts", "plugins { kotlin(\"multiplatform\") }\n" + middle("Test") + " commonMain.dependencies { api(project(\":threads\")) }\n }\n}\n")
        write("plugin/build.gradle.kts", "plugins { `kotlin-dsl` }\n")
        write("plain/build.gradle.kts", "plugins { kotlin(\"jvm\") }\n")
        code("threads/src/commonMain", "threads/src/threadsMain", "net/src/commonMain", "net/src/commonTest", "net/src/threadsTest", "plugin/src/main", "plain/src/main", "bare/src/main")
        val sets = with(Held(emptyMap()), ::sets)
        assertEquals(setOf(":threads:commonMain", ":threads:threadsMain"), sets.getValue(":net:threadsTest").sees.filter { it.startsWith(":threads") }.toSet())
        assertEquals(listOf(":threads:commonMain"), sets.getValue(":net:commonTest").sees.filter { it.startsWith(":threads") })
        assertEquals(listOf("a.First", "a.Second"), sets.getValue(":net:commonMain").optIns)
        fun lacks(id: String) = with(Held(emptyMap())) { sets.getValue(id).unread!!.libraries }
        assertEquals(listOf(true, false, true), listOf(":plugin:main", ":plain:main", ":bare:main").map(::lacks), "Gradle's own code, nothing, and no script to say")
    }

    @Test
    fun aLibraryHadIsAnalysedWithAndItsOtherVersionIsSaid() {
        val coroutines = Path.of(kotlinx.coroutines.CoroutineScope::class.java.protectionDomain.codeSource.location.toURI()).toString()
        val text = "import kotlinx.coroutines.CoroutineScope\nimport kotlinx.coroutines.delay\n\nsuspend fun main() {\n    delay(\"5\")\n    delay(5)\n    CoroutineScope(1)\n    kotlinx.coroutines.nothing()\n}\n"
        write("settings.gradle.kts", "")
        val file = write("src/main/kotlin/Main.kt", text)
        fun shown(named: String): Pair<List<String>, String?> = with(Held(mapOf("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0" to emptyList())) { coroutines }) {
            write("build.gradle.kts", "plugins { kotlin(\"jvm\") }\ndependencies { implementation(\"org.jetbrains.kotlinx:kotlinx-coroutines-core:$named\") }\n")
            try {
                GradleBuilds.buildOf(file)
                assertTrue(GradleBuilds.awaitIdle(30_000))
                val analyses = JvmKotlinAnalyses()
                val errors = runBlocking { analyses.colour(1, file.toString(), text, null, emptyList()) }.problems.filter { it.error }.map { text.substring(it.start, it.end) }
                val at = text.indexOf("delay(5")
                errors to runBlocking { analyses.inspect(1, file.toString(), text, at, at + 5, true, null, emptyList()) }?.place
            } finally {
                GradleBuilds.forget()
            }
        }
        val (errors, place) = shown("1.11.0")
        assertEquals(setOf("delay", "1", "nothing"), errors.toSet())
        assertTrue("the build names" !in place.orEmpty(), place)
        val (unsure, other) = shown("1.10.1")
        assertEquals(emptyList(), unsure, "it may take other values in the version named")
        assertTrue("kotlinx-coroutines-core 1.11.0, the build names 1.10.1" in other.orEmpty(), other)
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

    /** As the system's own temporary directory is on a Mac. */
    @Test
    @org.junit.jupiter.api.condition.DisabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS, disabledReason = "links take rights of their own there")
    fun aBuildOpenedThroughALinkIsKnownByIt() {
        shop("package shop.app\n\nval price = shop.Price(1)\n")
        val link = java.nio.file.Files.createSymbolicLink(root.resolve("link"), java.nio.file.Files.createDirectory(root.resolve("real")))
        listOf("settings.gradle.kts", "core", "app").forEach { java.nio.file.Files.move(root.resolve(it), root.resolve("real").resolve(it)) }
        try {
            val file = link.resolve("app/src/main/kotlin/shop/app/App.kt")
            GradleBuilds.buildOf(file)
            assertTrue(GradleBuilds.awaitIdle(30_000))
            assertEquals(listOf(":core:commonMain", ":core:jvmMain"), GradleBuilds.sourceSetOf(file)?.sees)
            assertTrue(GradleBuilds.isCodeRoot(link.resolve("app/src/main/kotlin")))
        } finally {
            GradleBuilds.forget()
        }
    }
}
