package ditto.ide.gradle

import ditto.ide.code.kotlin.KotlinFollow
import toolkit.files.filePath
import org.junit.jupiter.api.parallel.Isolated
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import ditto.ide.code.CodeEditor
import ditto.ide.code.awaitThat
import ditto.ide.code.kotlin.KotlinColouring
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A Gradle build of two projects read from Gradle as the IDE reads one: each source set's directories and classpath, a
 * project's code analysed with the project it depends on and the library it names (an annotation from a jar, as her
 * `@ReplaceReferencesWithLiteral`), its build scripts analysed as Gradle compiles them, the model kept by its files and
 * read again from Gradle only once they change. Offline, with the repository's own Gradle (its wrapper's).
 */
// Alone: it turns Gradle's reads on for the whole process (GradleBuilds.reads), so a test beside it analysing one of
// the repository's own files had the repository's build read and made by Gradle, counted among this test's reads and
// publishing models other tests count (seen 12-15: 13 reads asked for 14).
@Isolated
class GradleBuildsTest {
    private val build: Path = Files.createTempDirectory("ditto-gradle-build")

    @AfterEach
    fun cleanUp() {
        GradleBuilds.reads = false
        GradleBuilds.readAfter(java.util.concurrent.CompletableFuture.completedFuture(Unit))
        GradleBuilds.forget()
        build.toFile().deleteRecursively()
    }

    private fun write(path: String, text: String): Path = build.resolve(path).also { it.parent.createDirectories(); it.writeText(text) }

    /**
     * A jar at [path] holding class [name] of [pkg], compiled from Java, with a `-sources.jar` beside it holding the
     * class's Kotlin source, as a Kotlin library is published to a Maven repository.
     */
    private fun libraryWithSources(path: String, pkg: String, name: String): Path {
        val jar = build.resolve(path).also { it.parent.createDirectories() }
        val classes = Files.createTempDirectory(build, "classes")
        val source = classes.resolve("$name.java").also { it.writeText("package $pkg;\n\npublic class $name {}\n") }
        val compiler = javax.tools.ToolProvider.getSystemJavaCompiler()
        assertEquals(0, compiler.run(null, null, null, "-d", classes.toString(), source.toString()), "the library compiles")
        val entry = pkg.replace('.', '/') + "/$name"
        java.util.jar.JarOutputStream(Files.newOutputStream(jar)).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("$entry.class"))
            Files.copy(classes.resolve("$entry.class"), out)
        }
        java.util.jar.JarOutputStream(Files.newOutputStream(jar.resolveSibling(jar.fileName.toString().removeSuffix(".jar") + "-sources.jar"))).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("$entry.kt"))
            out.write("package $pkg\n\nopen class $name\n".toByteArray())
        }
        classes.toFile().deleteRecursively()
        return jar.toRealPath()
    }

    /** A jar of the test's classpath, by its name's start. */
    private fun jar(start: String): String = System.getProperty("java.class.path").split(File.pathSeparator)
        .first { File(it).name.startsWith(start) && it.endsWith(".jar") }.replace('\\', '/')

    @Test
    fun aBuildIsReadFromGradleItsCodeAndScriptsAnalysedWithWhatItCompilesAgainstAndItsModelKeptByItsFiles() = runBlocking {
        GradleBuilds.reads = true
        // The repository's wrapper: the Gradle already on the machine, which needs nothing downloaded.
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        // Its daemon leaves soon after the test.
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "pluginManagement {\n    repositories { gradlePluginPortal() }\n}\nrootProject.name = \"game\"\ninclude(\"app\", \"lib\")\n")
        write("lib/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\n")
        // A library with its sources beside it, as Maven publishes one (her BaseNPC, from mavenLocal).
        val npc = libraryWithSources("libs/npc-1.jar", "acme.npc", "BaseNpc")
        write("app/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\ndependencies {\n    implementation(project(\":lib\"))\n" +
            "    implementation(files(\"${jar("kotlin-stdlib-")}\", \"${jar("annotations-")}\", \"${npc.toString().replace('\\', '/')}\"))\n}\n" +
            "tasks.compileJava { options.release = 21; options.compilerArgs.add(\"--add-exports=java.base/sun.nio.ch=ALL-UNNAMED\") }\n")
        write("lib/src/acme/lib/Rules.kt", "package acme.lib\n\nobject Rules {\n    const val NAME = \"rules\"\n}\n\ninternal object Hidden\n")
        val code = write("app/src/acme/app/Use.kt", "package acme.app\n\nimport acme.lib.Rules\nimport acme.npc.BaseNpc\nimport org.jetbrains.annotations.NotNull\n\n@NotNull\nfun name(): String = Rules.NAME\n\nfun npc(): BaseNpc = BaseNpc()\n")
        val root = build.toRealPath()
        val app = root.resolve("app/src/acme/app/Use.kt")

        val read = assertNotNull(GradleBuilds.buildOf(app))
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read within five minutes")
        val model = assertNotNull(read.model, "the build is read: ${read.failure}")
        val set = assertNotNull(model.sourceSetOf(app))
        assertEquals(":app", set.module)
        assertTrue(set.classpath.any { it.endsWith(File(jar("annotations-")).name) }, "the app compiles against its library: ${set.classpath}")
        assertEquals(listOf(":lib:main"), set.sees, "the app sees the code of the project it depends on")
        assertTrue(root.resolve("lib/src").toString() in model.sourceSets.single { it.id == ":lib:main" }.roots)
        assertTrue(GradleBuilds.isCodeRoot(root.resolve("app/src")), "its source directory is a package root")
        assertTrue(!GradleBuilds.isCodeRoot(root.resolve("app")), "its project directory is not")
        assertEquals(CodeRoot.SOURCE, GradleBuilds.codeRootOf(root.resolve("app/src")), "main's directory holds its code")
        assertEquals(CodeRoot.TEST, GradleBuilds.codeRootOf(root.resolve("app/src/test/java")), "test's, which its Test task runs, holds tests")

        // What Java's analysis compiles the app's Java with (IDE-144): its class path, the Java of the project it uses, the
        // release and arguments its compile task has.
        assertEquals(21 to listOf("--add-exports=java.base/sun.nio.ch=ALL-UNNAMED"), set.javaRelease to set.javaArgs)
        val compiled = JavaContexts.of(root.resolve("app/src/acme/app/Tool.java"))
        assertTrue("\"full\":true" in compiled && "\"release\":21" in compiled && "lib/src" in compiled.replace("\\\\", "/"), compiled)
        // A Java file the build names nowhere is not known: only its syntax is checked.
        assertTrue("\"full\":false" in JavaContexts.of(root.resolve("app/scratch/Tool.java")))
        // The app's code resolves the library's annotation and the other project's object, with no directory named for it.
        assertEquals(emptyList(), errorsIn(app, code.toFile().readText()))
        // Going to a definition (Ctrl+click, Ctrl+Enter) from the import and from code reaches the other project's object.
        val text = code.toFile().readText()
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        val document = KotlinFollow.newDocument()
        val rules = root.resolve("lib/src/acme/lib/Rules.kt")
        for (at in listOf(text.indexOf("Rules"), text.indexOf("Rules.NAME") + 1)) {
            val found = KotlinColouring.definition(document, app, text, at, null, emptyMap())
            assertEquals(rules, found?.file, "the definition of Rules at $at")
            assertEquals(rules.toFile().readText().indexOf("Rules"), found?.offset, "at its name")
        }
        // And from the import and from code to the library's class, in the sources beside its jar.
        for (at in listOf(text.indexOf("BaseNpc"), text.indexOf(": BaseNpc") + 3)) {
            val found = assertNotNull(KotlinColouring.definition(document, app, text, at, null, emptyMap()), "the definition of BaseNpc at $at")
            assertEquals("BaseNpc.kt", found.file.fileName.toString())
            assertEquals(found.file.toFile().readText().indexOf("BaseNpc"), found.offset)
        }
        // The other project is a module of its own, as Gradle compiles it: its internal declarations are not the app's.
        val internalUse = "package acme.app\n\nfun hidden(): Any = acme.lib.Hidden\n"
        val hidden = errorsIn(root.resolve("app/src/acme/app/Hidden.kt").also { it.writeText(internalUse) }, internalUse)
        assertTrue(hidden.singleOrNull()?.contains("internal") == true, "the lib's internal object is not visible to the app: $hidden")
        // Its scripts resolve as Gradle compiles them: `pluginManagement`, `plugins`, the `implementation` accessor.
        for (script in listOf("settings.gradle.kts", "app/build.gradle.kts")) {
            val file = root.resolve(script)
            assertNotNull(GradleBuilds.scriptOf(file), "Gradle gives $script's classpath")
            assertEquals(emptyList(), errorsIn(file, file.toFile().readText()), script)
        }

        // Kept: read again by the IDE, from its cache, with no Gradle run.
        val syncs = GradleBuilds.syncs.get()
        GradleBuilds.forget()
        val again = assertNotNull(GradleBuilds.buildOf(app))
        assertTrue(GradleBuilds.awaitIdle(60_000))
        assertNotNull(again.model?.sourceSetOf(app), "the kept model is read")
        assertEquals(syncs, GradleBuilds.syncs.get(), "nothing asked Gradle while the build's files are as they were")

        // A build file changed is read again from Gradle in the background.
        write("lib/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\nsourceSets.test { java.srcDir(\"checks\") }\n")
        awaitThat("the changed build read again", limitSeconds = 300) { again.model?.sourceSets?.any { set -> set.id == ":lib:test" && set.roots.any { it.endsWith("checks") } } == true }
        assertEquals(syncs + 1, GradleBuilds.syncs.get())

        // A library Gradle could not find, published after, as no build file says: the kept model is read again from
        // Gradle when the build is next opened.
        val repository = root.resolve("repository").toUri()
        write("lib/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\nrepositories { maven(\"$repository\") }\ndependencies { implementation(\"acme:later:1\") }\n")
        awaitThat("the build read with the library missing", limitSeconds = 300) { again.model?.failures?.any { "acme:later:1" in it } == true }
        write("repository/acme/later/1/later-1.pom", "<project><modelVersion>4.0.0</modelVersion><groupId>acme</groupId><artifactId>later</artifactId><version>1</version></project>\n")
        java.util.jar.JarOutputStream(Files.newOutputStream(write("repository/acme/later/1/later-1.jar", ""))).close()
        GradleBuilds.forget()
        val opened = assertNotNull(GradleBuilds.buildOf(app))
        assertTrue(GradleBuilds.awaitIdle(300_000))
        assertEquals(emptyList(), opened.model?.failures, "the library published since is found")
    }

    /**
     * With a kept model to analyse with, Gradle runs once the analysis at work has ended; without one, at once. Another
     * build changes meanwhile, as one an earlier test left does where Windows deletes it in parts: each build's reads
     * are counted apart.
     */
    @Test
    fun gradleWaitsForTheAnalysisAtWorkWhereAModelIsKept() {
        GradleBuilds.reads = true
        val wrapper = Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText()
        for (name in listOf("game", "other")) {
            write("$name/gradle/wrapper/gradle-wrapper.properties", wrapper)
            write("$name/gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
            write("$name/settings.gradle.kts", "rootProject.name = \"$name\"\n")
            write("$name/build.gradle.kts", "plugins { java }\n")
        }
        val root = build.toRealPath()
        val analysing = GradleBuilds.analysing
        try {
            GradleBuilds.analysing = { true }
            val (game, other) = listOf("game", "other").map { assertNotNull(GradleBuilds.buildOf(root.resolve("$it/build.gradle.kts"))) }
            // Not awaitIdle: a build an earlier test left may wait for the analysis too.
            runBlocking { awaitThat("both builds read while an analysis is at work") { game.model != null && other.model != null && !game.syncing && !other.syncing } }
            assertEquals(listOf(1, 1), listOf(game.syncs, other.syncs))
            write("game/build.gradle.kts", "plugins { java }\n\nversion = \"2\"\n")
            write("other/build.gradle.kts", "plugins { java }\n\nversion = \"3\"\n")
            GradleBuilds.checkNow()
            GradleBuilds.checkNow()
            assertEquals(listOf(1, 1), listOf(game.syncs, other.syncs), "the changed builds wait for the analysis")
            GradleBuilds.analysing = { false }
            GradleBuilds.checkNow()
            assertEquals(listOf(2, 2), listOf(game.syncs, other.syncs), "each read once, once the analysis has ended")
        } finally {
            GradleBuilds.analysing = analysing
        }
    }

    @Test
    fun aBuildGradleCannotReadLeavesEveryFileAnalysed() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        // Not a build Gradle can read: its settings do not compile.
        val settings = write("settings.gradle.kts", "rootProject.name = \"game\"\nthis is not Kotlin\n")
        write("build.gradle.kts", "plugins { java }\n")
        write("src/main/kotlin/acme/Rules.kt", "package acme\n\nobject Rules {\n    const val NAME = \"rules\"\n}\n")
        val text = "package acme\n\nfun name(): String = Rules.NAME + missing\n"
        val code = write("src/main/kotlin/acme/Use.kt", text)
        val root = build.toRealPath()
        // Held, as the IDE holds them until its start is shown: the build is asked for, and Gradle not run.
        // What earlier tests' builds left queued done first: only this build is read from here on.
        assertTrue(GradleBuilds.awaitIdle(300_000), "earlier builds settled")
        val shown = java.util.concurrent.CompletableFuture<Unit>()
        GradleBuilds.readAfter(shown)
        val syncs = GradleBuilds.syncs.get()
        val read = assertNotNull(GradleBuilds.buildOf(root.resolve("src/main/kotlin/acme/Use.kt")))
        // Its kept model looked for, and the check the builds' thread makes every few seconds made: neither reads it.
        assertTrue(read.kept.await(300, java.util.concurrent.TimeUnit.SECONDS), "the kept model is looked for")
        GradleBuilds.checkNow()
        assertEquals(syncs, GradleBuilds.syncs.get(), "no read from Gradle before the start is shown")
        shown.complete(Unit)
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read within five minutes")
        assertEquals(syncs + 1, GradleBuilds.syncs.get(), "the build read from Gradle once the start is shown")
        assertNotNull(read.failure, "Gradle cannot read the build")
        // The code is analysed as without a build: the other file's object resolves, the name that does not exist is marked.
        assertEquals(listOf("missing: Unresolved reference 'missing'."), errorsIn(root.resolve(build.relativize(code)), text, root.resolve("src")))
        // A script too, alone: its own error is marked, and what Kotlin resolves without Gradle resolves.
        val scriptText = settings.toFile().readText()
        assertTrue(errorsIn(root.resolve("settings.gradle.kts"), scriptText, root.resolve("src")).isNotEmpty(), "the script is analysed")
    }

    /**
     * A build Gradle fails to configure (its script throws, as one does where a plugin of it fails) still has its
     * scripts analysed with what Gradle compiles them with: Gradle's API, the Kotlin DSL and the accessors of the
     * plugins it applies resolve, where before every name of the script read as unresolved.
     */
    @Test
    fun aBuildThatFailsToConfigureHasItsScriptsAnalysedWithTheirClasspath() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\n")
        val scriptText = "plugins {\n    java\n}\n\nrepositories {\n    mavenLocal()\n}\n\njava {\n    withSourcesJar()\n}\n\nthrow GradleException(\"this build is broken\")\n"
        val script = write("build.gradle.kts", scriptText)
        val root = build.toRealPath()
        val read = assertNotNull(GradleBuilds.buildOf(root.resolve(build.relativize(script))))
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read within five minutes")
        assertNotNull(read.failure, "Gradle cannot configure the build")
        assertTrue(read.failedScripts.isNotEmpty(), "Gradle gives the scripts' classpaths all the same")
        assertEquals(emptyList(), errorsIn(root.resolve(build.relativize(script)), scriptText, root.resolve("src")))
    }

    /**
     * A version catalog's accessors in a build script resolve, and each goes to its entry in `gradle/libs.versions.toml`,
     * as IntelliJ's Gradle support takes them: a library's, a group's (its first entry), a version's, a plugin's.
     */
    @Test
    fun aCatalogsAccessorsGoToTheirEntries() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\n")
        val catalogText = "[versions]\nacme = \"1.2\"\n\n[libraries]\nacme-core = { module = \"acme:core\", version.ref = \"acme\" }\nacme-extra = \"acme:extra:1.2\"\n\n" +
            "[plugins]\nacme-gen = { id = \"acme.gen\", version.ref = \"acme\" }\n"
        val catalog = write("gradle/libs.versions.toml", catalogText)
        val scriptText = "plugins {\n    java\n}\n\ndependencies {\n    implementation(libs.acme.core)\n    implementation(libs.acme.extra)\n}\n\n" +
            "val version: String = libs.versions.acme.get()\nval generator = libs.plugins.acme.gen\n"
        val root = build.toRealPath()
        val script = root.resolve(build.relativize(write("build.gradle.kts", scriptText)))
        assertNotNull(GradleBuilds.buildOf(script))
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read within five minutes")
        assertEquals(emptyList(), errorsIn(script, scriptText))
        val editor = CodeEditor(scriptText, ditto.ide.code.languages.KotlinLanguage)
        val document = KotlinFollow.newDocument()
        val toml = root.resolve(build.relativize(catalog))
        for ((at, entry) in listOf(
            scriptText.indexOf("core)") to "acme-core",
            scriptText.indexOf("extra)") to "acme-extra",
            scriptText.indexOf("acme.core") to "acme-core",
            scriptText.indexOf("acme.get") to "acme =",
            scriptText.indexOf("gen\n") to "acme-gen",
        )) {
            val found = assertNotNull(KotlinColouring.definition(document, script, scriptText, at, null, emptyMap()), "the entry of $entry, from $at")
            assertEquals(toml, found.file)
            assertEquals(catalogText.indexOf(entry), found.offset, "at $entry's key")
        }
    }

    /**
     * A build's `buildSrc` is a build of its own, read with the Gradle of the build around it: its code is analysed
     * with what Gradle compiles it against (the Gradle API), not as code of no source set.
     */
    @Test
    fun aBuildSrcIsABuildOfItsOwnItsCodeResolvedWithTheGradleApi() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\n")
        write("build.gradle.kts", "plugins { java }\n")
        write("buildSrc/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\ndependencies {\n    implementation(gradleApi())\n    implementation(files(\"${jar("kotlin-stdlib-")}\"))\n}\n")
        val text = "package acme\n\nimport org.gradle.api.Plugin\nimport org.gradle.api.Project\n\nclass Rules : Plugin<Project> {\n    override fun apply(target: Project) = Unit\n}\n"
        val code = write("buildSrc/src/acme/Rules.kt", text)
        val root = build.toRealPath()
        val file = root.resolve(build.relativize(code))
        val read = assertNotNull(GradleBuilds.buildOf(file))
        assertEquals(root.resolve("buildSrc"), read.root, "buildSrc is a build of its own")
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read within five minutes")
        assertEquals(null, read.failure)
        assertNotNull(GradleBuilds.sourceSetOf(file), "its code is its main source set's")
        assertEquals(emptyList(), errorsIn(file, text, root.resolve("buildSrc/src")))
    }

    /**
     * A build that includes another (`includeBuild`) compiles against that build's classes, which Gradle builds first:
     * its code is read from the included build's sources, so it resolves before anything is built, as one project's
     * code resolves against another's of the same build: also where the included build builds elsewhere for a build
     * including it than by itself, and in the code of another project (`lib`) read with this one's.
     */
    @Test
    fun anIncludedBuildsCodeIsReadFromItsSourcesNotItsBuiltClasses() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\nincludeBuild(\"tools\")\ninclude(\"lib\")\n")
        val usesTools = "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\ndependencies {\n    implementation(\"acme:tools\")\n    implementation(files(\"${jar("kotlin-stdlib-")}\"))\n"
        write("lib/build.gradle.kts", "$usesTools}\n")
        write("lib/src/acme/lib/Shown.kt", "package acme.lib\n\nobject Shown {\n    val rules = acme.tools.Rules\n}\n")
        write("build.gradle.kts", "$usesTools    implementation(project(\":lib\"))\n}\n")
        write("tools/settings.gradle.kts", "rootProject.name = \"tools\"\n")
        write("tools/build.gradle.kts", "plugins { java }\ngroup = \"acme\"\nif (gradle.parent != null) layout.buildDirectory.set(file(\"build/included\"))\nsourceSets.main { java.srcDir(\"src\") }\ndependencies { implementation(files(\"${jar("kotlin-stdlib-")}\")) }\n")
        write("tools/src/acme/tools/Rules.kt", "package acme.tools\n\nobject Rules {\n    const val NAME = \"rules\"\n}\n")
        val text = "package acme\n\nimport acme.lib.Shown\nimport acme.tools.Rules\n\nfun name(): String = Rules.NAME + Shown.rules.NAME\n"
        val code = write("src/acme/Use.kt", text)
        val root = build.toRealPath()
        val file = root.resolve(build.relativize(code))
        assertNotNull(GradleBuilds.buildOf(file))
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read within five minutes")
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build it includes is read within five minutes")
        assertNotNull(GradleBuilds.modelOf(root.resolve("tools/src/acme/tools/Rules.kt")), "the included build is read as the build including it is")
        assertTrue(listOf("tools/build/libs", "tools/build/included/libs").all { java.nio.file.Files.notExists(root.resolve(it)) }, "nothing is built")
        assertEquals(emptyList(), errorsIn(file, text, root.resolve("src")))
    }

    /**
     * A file of a build whose model is not read (not yet, or never) is analysed with its own project's code as Gradle lays it
     * out (`src/<set>/<language>`), never the whole build: a large build's code as one module would not fit in memory.
     */
    /**
     * A plugin that compiles other sources to classes before the Kotlin or Java (a shader compiler, a code generator)
     * puts them on the compile task's classpath, not in a configuration: the code compiled against them resolves.
     */
    @Test
    fun classesAPluginAddsToTheCompileTaskAreOnTheClasspath() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\n")
        write("build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\ndependencies { implementation(files(\"${jar("kotlin-stdlib-")}\")) }\n" +
            "tasks.compileJava { classpath += files(\"build/generated-classes\") }\n")
        val generated = write("gen/acme/gen/Made.java", "package acme.gen;\n\npublic final class Made {\n    public static final String NAME = \"made\";\n}\n")
        val compiler = assertNotNull(javax.tools.ToolProvider.getSystemJavaCompiler())
        assertEquals(0, compiler.run(null, null, null, "-d", build.resolve("build/generated-classes").toString(), generated.toString()))
        val text = "package acme\n\nimport acme.gen.Made\n\nfun name(): String = Made.NAME\n"
        val code = write("src/acme/Use.kt", text)
        val root = build.toRealPath()
        val file = root.resolve(build.relativize(code))
        assertNotNull(GradleBuilds.buildOf(file))
        assertTrue(GradleBuilds.awaitIdle(300_000), "the build is read within five minutes")
        assertEquals(emptyList(), errorsIn(file, text, root.resolve("src")))
    }

    /** A build read whose task generating code fails: said as that, not as a build that could not be read. */
    @Test
    fun aTaskThatFailsToMakeCodeIsNotABuildThatCannotBeRead() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\n")
        write("build.gradle.kts", "plugins { java }\nval generate = tasks.register(\"generate\") {\n    outputs.dir(layout.buildDirectory.dir(\"made\"))\n" +
            "    doLast { error(\"no code today\") }\n}\nsourceSets.main { java.srcDir(generate) }\n")
        val file = write("src/main/java/acme/Use.java", "package acme;\n\nclass Use {}\n").toRealPath()
        val read = assertNotNull(GradleBuilds.buildOf(file))
        awaitThat("the task to fail", limitSeconds = 300) { read.failure != null && !read.making }
        assertNotNull(read.model, "the build is read")
        val said = assertNotNull(ProjectBuilds.failureOf(file.parent))
        assertTrue(said.startsWith("Gradle could not make all the files the code is compiled against: "), said)
    }

    /** A task that leaves its files out here (a cinterop of macOS' on another system) is run once, not at every start. */
    @Test
    fun aTaskThatLeavesItsFilesOutIsNotRunAtEveryStart() = runBlocking {
        assertTrue(GradleBuilds.awaitIdle(300_000), "earlier builds settled")
        val targetRoot = build.toRealPath()
        val makes = java.util.concurrent.atomic.AtomicInteger()
        GradleBuilds.runs = object : GradleRuns by GradleTooling {
            override fun make(root: Path, tasks: List<String>, wanted: () -> Boolean) {
                if (root == targetRoot) makes.incrementAndGet()
                GradleTooling.make(root, tasks, wanted)
            }
        }
        try {
            GradleBuilds.reads = true
            write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
            write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
            write("settings.gradle.kts", "rootProject.name = \"game\"\n")
            write("build.gradle.kts", "plugins { java }\nval generate = tasks.register(\"generate\") {\n    outputs.dir(layout.buildDirectory.dir(\"made\"))\n" +
                "    enabled = false\n}\nsourceSets.main { java.srcDir(generate) }\n")
            val file = write("src/main/java/acme/Use.java", "package acme;\n\nclass Use {}\n").toRealPath()
            val first = assertNotNull(GradleBuilds.buildOf(file))
            awaitThat("the task to have run", limitSeconds = 300) { makes.get() == 1 && !first.making }
            assertEquals(null, first.failure)
            GradleBuilds.forget()
            val again = assertNotNull(GradleBuilds.buildOf(file))
            awaitThat("the kept model to be read") { again.model != null }
            GradleBuilds.checkNow()
            assertTrue(GradleBuilds.awaitIdle(60_000))
            assertEquals(1, makes.get(), "Gradle ran at the second start")
        } finally {
            GradleBuilds.runs = GradleTooling
        }
    }

    @Test
    fun aBuildNotReadAnalysesAFileWithWhatItsFilesSay() = runBlocking {
        write("settings.gradle.kts", "rootProject.name = \"game\"\ninclude(\"app\", \"lib\")\n")
        write("app/src/main/kotlin/acme/app/Rules.kt", "package acme.app\n\nobject Rules {\n    const val NAME = \"rules\"\n}\n")
        write("lib/src/main/kotlin/acme/lib/Other.kt", "package acme.lib\n\nobject Other\n")
        // Another project's code it doesn't use may be a library's too.
        val text = "package acme.app\n\nfun name(): String = Rules.NAME + acme.lib.Other.toString()\nfun title(): String = Rules.TITLE\n"
        val code = write("app/src/test/kotlin/acme/app/RulesTest.kt", text)
        val root = build.toRealPath()
        assertNotNull(GradleBuilds.buildOf(root.resolve(build.relativize(code))), "the file is in a build")
        // Its project's main code resolves.
        assertEquals(listOf("TITLE: Unresolved reference 'TITLE'."), errorsIn(root.resolve(build.relativize(code)), text, root))
    }

    /**
     * A build of four projects (`src/jvmTest/resources/gradle-builds/multiplatform`), which compiles, has no error the IDE
     * marks and Gradle reads whole: two multiplatform projects (one with a Kotlin/Native target, an `expect class` given
     * by an `actual typealias`, an `expect open class`
     * subclassed by another project, a source set between `commonMain` and `jvmMain`, `commonTest` helpers used by
     * `jvmTest`, another project's `internal` code, a `jvmTest` using a project that uses its main code), a JVM library of Kotlin and Java with a `compileOnly` library, and
     * an app with tests and test fixtures. Every source set's code is analysed with what Gradle compiles it with.
     */
    @Test
    fun aMultiplatformBuildResolvesEveryFile() {
        GradleBuilds.reads = true
        val fixture = Path.of(checkNotNull(javaClass.getResource("/gradle-builds/multiplatform/settings.gradle.kts")).toURI()).parent
        Files.walk(fixture).use { files ->
            for (file in files.filter(Files::isRegularFile).toList()) {
                write(fixture.relativize(file).toString().replace('\\', '/'), file.toFile().readText().replace("\"KOTLIN\"", "\"$KOTLIN\""))
            }
        }
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        val root = build.toRealPath()
        // Until the build is read, what can use a file is not known: its uses are not counted.
        val affection = root.resolve("shared/src/commonMain/kotlin/demo/shared/Affection.kt")
        assertTrue(GradleBuilds.awaitIdle(300_000), "earlier builds settled")
        val shown = java.util.concurrent.CompletableFuture<Unit>()
        GradleBuilds.readAfter(shown)
        assertNotNull(GradleBuilds.buildOf(affection))
        kotlin.test.assertNull(runBlocking { KotlinColouring.usageCounts(affection, affection.toFile().readText(), root, emptyMap()) })
        shown.complete(Unit)
        val out = java.io.ByteArrayOutputStream()
        val result = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(out), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, result, java.io.PrintStream(out))
        assertEquals(emptyMap(), result.buildFailures, out.toString())
        assertEquals(emptyMap(), result.unresolvedConfigurations, out.toString())
        assertEquals(19, result.files.size, out.toString())
        assertEquals(0, result.errors, out.toString())
        usesInEverySourceSetAreCounted(root, affection)
        inliningKeepsProjectsApart()
    }

    /**
     * A build (`src/jvmTest/resources/gradle-builds/compiler-plugins`) whose code compiles by its compiler plugins alone:
     * all-open on a multiplatform project's JVM and Kotlin/Native code, and a plugin the build makes itself, of a project
     * of its own, with an option given as the compiler takes it. Each file is without an error, and nothing is left out.
     */
    @Test
    fun aBuildsCompilerPluginsRunInItsAnalysis() {
        GradleBuilds.reads = true
        val fixture = Path.of(checkNotNull(javaClass.getResource("/gradle-builds/compiler-plugins/settings.gradle.kts")).toURI()).parent
        Files.walk(fixture).use { files ->
            for (file in files.filter(Files::isRegularFile).toList()) write(fixture.relativize(file).toString().replace('\\', '/'), file.toFile().readText().replace("KOTLIN", KOTLIN))
        }
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        val root = build.toRealPath()
        assertTrue(GradleBuilds.awaitIdle(300_000), "earlier builds settled")
        val out = java.io.ByteArrayOutputStream()
        val result = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(out), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, result, java.io.PrintStream(out))
        assertEquals(emptyMap(), result.buildFailures, out.toString())
        assertEquals(emptyMap(), result.unresolvedConfigurations, out.toString())
        assertEquals(9, result.files.size, out.toString())
        assertEquals(0, result.errors, out.toString())
        assertEquals(null, ProjectBuilds.failureOf(root), out.toString())
    }

    /** A declaration's uses are those of every source set of the build that can use it: tests, other projects, other platforms. */
    private fun usesInEverySourceSetAreCounted(root: Path, affection: Path) {
        write("shared/src/linuxX64Main/kotlin/demo/shared/Linux.kt", "package demo.shared\n\nfun linuxOnly() = Affection(3).current\n")
        fun counts(file: Path, text: String): Map<String, Int> {
            var counted: List<ditto.ide.code.kotlin.KotlinUsageCount>? = null
            while (counted == null) counted = runBlocking { KotlinColouring.usageCounts(file, text, root, emptyMap()) }
            return counted.associate { text.substring(it.name).takeWhile(Char::isLetter) to it.count }
        }
        val text = affection.toFile().readText()
        // Affection: its test 1, jvmMain 1, core 2 and its tests 2, the app 2, linuxX64Main 1.
        val expected = mapOf("Affection" to 9, "level" to 3, "current" to 4, "raise" to 2, "secret" to 2)
        assertEquals(expected, counts(affection, text) - "platformName")
        // An edit in a body leaves what is counted elsewhere; one of a declaration has it counted again.
        assertEquals(expected + ("level" to 4), counts(affection, text.replace("{ level.value += by }", "{ level.value += by; level.value++ }")) - "platformName")
        assertEquals(expected - "raise" + ("lift" to 0), counts(affection, text.replace("fun raise(", "fun lift(")) - "platformName")
        val lib = root.resolve("lib/src/main/kotlin/demo/lib/Lib.kt")
        // Its test's `Floor` is the test's own class, not main's.
        assertEquals(mapOf("Person" to 2, "guarded" to 3, "libSecret" to 0, "Floor" to 0, "storeys" to 1), counts(lib, lib.toFile().readText()))

        // Asked for where it is used, they are found from its declaration, as a rename needs.
        val main = root.resolve("app/src/main/kotlin/demo/app/Main.kt")
        val used = main.toFile().readText()
        for (exact in listOf(true, false)) {
            val uses = assertNotNull(runBlocking { KotlinColouring.uses(main, used, used.indexOf("Affection(0)"), root, emptyMap(), exact) })
            assertEquals("Affection", uses.name)
            assertEquals(10, uses.byFile.values.sumOf { it.size }, uses.byFile.toString())
            assertEquals(8, uses.byFile.size, uses.byFile.toString())
            for ((file, ranges) in uses.byFile) for (range in ranges) assertEquals("Affection", uses.texts.getValue(file).substring(range), file.toString())
        }

        // What overrides the same in modules that use the declaring one is a use of it too: a rename of one renames all.
        write("shared/src/commonMain/kotlin/demo/shared/Mood.kt", "package demo.shared\n\ninterface Mood { val mood: Int }\n")
        val calm = write("core/src/commonMain/kotlin/demo/core/Calm.kt", "package demo.core\n\nclass Calm : demo.shared.Mood { override val mood = 0 }\n").toRealPath()
        write("app/src/main/kotlin/demo/app/Loud.kt", "package demo.app\n\nclass Loud : demo.shared.Mood { override val mood = 1 }\n")
        val overriding = calm.toFile().readText()
        val moods = assertNotNull(runBlocking { KotlinColouring.uses(calm, overriding, overriding.indexOf("mood ="), root, emptyMap()) })
        assertEquals(setOf("Mood.kt", "Calm.kt", "Loud.kt"), moods.byFile.keys.mapTo(HashSet()) { it.fileName.toString() })
    }

    /** Code is inlined with each project's as Gradle compiles it, not all of them as one module: what is `internal` in one is not seen by another, and dependent projects and tests update together. */
    private fun inliningKeepsProjectsApart() {
        write("core/src/commonMain/kotlin/demo/more/Twice.kt", "package demo.more\n\nfun twice(n: Int) = n + n\n")
        val sharedTwiceText = "package demo\n\ninternal fun twice(n: Int) = n * 2\n\nfun grown(n: Int) = n + 1\n"
        val sharedTwice = write("shared/src/commonMain/kotlin/demo/Twice.kt", sharedTwiceText).toRealPath()
        val sharedTestText = "package demo\n\nfun checkTwice() = twice(2) + grown(6)\n"
        write("shared/src/commonTest/kotlin/demo/TwiceTest.kt", sharedTestText)
        val appUseText = "package demo.app\n\nimport demo.grown\n\nfun appGrown() = grown(5)\n"
        write("app/src/main/kotlin/demo/app/GrownUse.kt", appUseText)
        val use = "package demo\n\nimport demo.more.*\n\nfun size(): Int {\n    val start = 3\n    return twice(start) + grown(4)\n}\n"
        val file = write("core/src/commonMain/kotlin/demo/Size.kt", use).toRealPath()
        fun inlined(from: Path, text: String, at: String, choice: Int = 0): Map<String, String> {
            val made = runBlocking { KotlinColouring.inline(from, text, text.indexOf(at), choice, null, emptyMap()) }
            assertEquals(listOf(null, null), listOf(made.why, made.conflict))
            return made.files.entries.associate { (path, change) ->
                val (project, inside) = path.replace('\\', '/').split("/src/").takeLast(2)
                "${project.substringAfterLast('/')}/$inside" to change.second.sortedByDescending { it.start }.fold(change.first) { t, edit -> t.replaceRange(edit.start, edit.end, edit.text) }
            }
        }
        val path = "commonMain/kotlin/demo"
        assertEquals(mapOf("core/$path/Size.kt" to use.replace("    val start = 3\n", "").replace("start", "3")), inlined(file, use, "start"))
        // The one its own project gives, never the other's of that name.
        val own = inlined(file, use, "twice")
        assertEquals(use.replace("twice(start)", "start + start"), own["core/$path/Size.kt"]?.replace("(start + start)", "start + start"))
        assertEquals(setOf("core/$path/Size.kt", "core/$path/more/Twice.kt"), own.keys)
        // Another project's public function, inlined from a call site OR from its declaration: updates every dependent project and test.
        val expectedAllGrown = mapOf(
            "core/$path/Size.kt" to use.replace("grown(4)", "(4 + 1)"),
            "shared/$path/Twice.kt" to "package demo\n\ninternal fun twice(n: Int) = n * 2\n\n",
            "shared/commonTest/kotlin/demo/TwiceTest.kt" to sharedTestText.replace("grown(6)", "(6 + 1)"),
            "app/main/kotlin/demo/app/GrownUse.kt" to appUseText.replace("import demo.grown\n\n", "").replace("grown(5)", "5 + 1"),
        )
        assertEquals(expectedAllGrown, inlined(file, use, "grown"))
        assertEquals(expectedAllGrown, inlined(sharedTwice, sharedTwiceText, "grown"))
        // Offer at a call site in another project reports all 3 choices and highlights the local call.
        val callOffer = assertNotNull(runBlocking { KotlinColouring.inlineOffer(file, use, use.indexOf("grown"), null, emptyMap()) })
        assertEquals(3, callOffer.choices.size, callOffer.choices.toString())
        assertEquals(listOf(use.indexOf("grown") until use.indexOf("grown") + "grown".length), callOffer.marks.first())
        // Inlining a single call site ("Inline this only and keep") updates only that call and keeps the declaration and other callers.
        assertEquals(
            mapOf("core/$path/Size.kt" to use.replace("grown(4)", "(4 + 1)")),
            inlined(file, use, "grown", choice = 2),
        )
        // An internal declaration inlines into its own friend test source set, leaving other projects' same-named functions untouched.
        val internalInlined = inlined(sharedTwice, sharedTwiceText, "twice")
        assertEquals(setOf("shared/$path/Twice.kt", "shared/commonTest/kotlin/demo/TwiceTest.kt"), internalInlined.keys)
        assertEquals("package demo\n\nfun checkTwice() = 2 * 2 + grown(6)\n", internalInlined["shared/commonTest/kotlin/demo/TwiceTest.kt"])
    }

    /**
     * A build kept among another's resources (a test's fixture, as `gradle-builds/multiplatform` here) is that build's
     * data: Gradle never reads it, nothing of it fails the check, and its code is not counted.
     */
    @Test
    fun aBuildAmongAnotherBuildsResourcesIsDataNotRead() {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"outer\"\n")
        write("build.gradle.kts", "plugins { java }\n")
        // Not a build Gradle can run alone: its test fills the Kotlin version in.
        write("src/test/resources/fixture/settings.gradle.kts", "rootProject.name = \"fixture\"\n")
        write("src/test/resources/fixture/build.gradle.kts", "plugins { kotlin(\"jvm\") version \"KOTLIN\" }\n")
        val code = write("src/test/resources/fixture/src/main/kotlin/A.kt", "class A\n")
        val root = build.toRealPath()
        val out = java.io.ByteArrayOutputStream()
        val result = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(out), gradleMinutes = 5)
        assertEquals(emptyMap(), result.buildFailures, out.toString())
        assertTrue(root.resolve(build.relativize(code)) in result.outside, out.toString())
        assertTrue("Reading 1 Gradle build(s)" in out.toString() && "Reading 2" !in out.toString(), out.toString())
    }

    /**
     * A script of a definition its project's classpath carries (her `hud.dota.xml.kts`, by ktox's DSL), outside every
     * source set's code: read by the template its library names in `META-INF/kotlin/script/templates`, whose members
     * it calls, with its project's main code, which it uses. Counted by the check, with no error; a wrong name in it is one.
     */
    @Test
    fun aScriptOfADefinitionOnItsProjectsClasspathResolves() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\ninclude(\"app\")\n")
        // The DSL's library: a template (`@KotlinScript`, of the files `*.layout.kts`) and its marker.
        val classes = Files.createTempDirectory(build, "classes")
        val source = classes.resolve("LayoutScript.java").also {
            it.writeText("package acme.dsl;\n\n@kotlin.script.experimental.annotations.KotlinScript(fileExtension = \"layout.kts\")\npublic abstract class LayoutScript {\n    public void panel(String title) {}\n}\n")
        }
        val compiler = javax.tools.ToolProvider.getSystemJavaCompiler()
        assertEquals(0, compiler.run(null, null, null, "-cp", jar("kotlin-scripting-common"), "-d", classes.toString(), source.toString()), "the template compiles")
        val dsl = build.resolve("libs/layout-dsl.jar").also { it.parent.createDirectories() }
        java.util.jar.JarOutputStream(Files.newOutputStream(dsl)).use { out ->
            out.putNextEntry(java.util.zip.ZipEntry("acme/dsl/LayoutScript.class"))
            Files.copy(classes.resolve("acme/dsl/LayoutScript.class"), out)
            out.putNextEntry(java.util.zip.ZipEntry("META-INF/kotlin/script/templates/acme.dsl.LayoutScript"))
        }
        classes.toFile().deleteRecursively()
        write("app/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\ndependencies {\n" +
            "    compileOnly(files(\"${jar("kotlin-stdlib-")}\", \"${dsl.toRealPath().toString().replace('\\', '/')}\"))\n}\n")
        write("app/src/acme/app/Titles.kt", "package acme.app\n\nfun title(): String = \"Shop\"\n")
        val text = "panel(acme.app.title())\n"
        write("app/layout/hud.layout.kts", text)
        val root = build.toRealPath()
        val script = root.resolve("app/layout/hud.layout.kts")
        val out = java.io.ByteArrayOutputStream()
        val result = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(out), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, result, java.io.PrintStream(out))
        assertEquals(emptyMap(), result.buildFailures, out.toString())
        assertTrue(result.files.any { it.file == script }, "the script is checked: $out")
        assertEquals(0, result.errors, out.toString())
        // In the editor too, where a wrong name is an error.
        assertEquals(emptyList(), errorsIn(script, text))
        val wrong = "panel(acme.app.titel())\n"
        assertEquals(listOf("titel: Unresolved reference 'titel'."), errorsIn(script, wrong))
    }

    /**
     * A project with settings of its own that the build around it includes (ktox's `ktox-core`, which alone names a
     * project it has not): built as the outer build's project, as a terminal in the outer directory builds it. Its own
     * build, which fails, is never read; its code resolves the outer build's other project.
     */
    @Test
    fun aProjectWithSettingsOfItsOwnIsTheOuterBuildsWhereThatIncludesIt() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"suite\"\ninclude(\"core\", \"lib\")\n")
        write("lib/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\ndependencies { implementation(files(\"${jar("kotlin-stdlib-")}\")) }\n")
        write("lib/src/acme/lib/Rules.kt", "package acme.lib\n\nobject Rules\n")
        write("core/settings.gradle.kts", "rootProject.name = \"core\"\n")
        write("core/build.gradle.kts", "plugins { java }\nsourceSets.main { java.srcDir(\"src\") }\ndependencies {\n    implementation(project(\":lib\"))\n" +
            "    implementation(files(\"${jar("kotlin-stdlib-")}\"))\n}\n")
        val text = "package acme.core\n\nval rules = acme.lib.Rules\n"
        write("core/src/acme/core/Use.kt", text)
        val root = build.toRealPath()
        val code = root.resolve("core/src/acme/core/Use.kt")
        val out = java.io.ByteArrayOutputStream()
        val result = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(out), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, result, java.io.PrintStream(out))
        assertEquals(root, assertNotNull(GradleBuilds.buildOf(code)).root, "the file is the outer build's")
        assertEquals(emptyMap(), result.buildFailures, out.toString())
        assertTrue(result.files.any { it.file == code }, "its code is checked: $out")
        assertEquals(0, result.errors, out.toString())
        assertTrue("Reading 2" !in out.toString(), out.toString())
    }

    /**
     * A script plugin a build script applies (`apply(from = rootProject.file("gradle/v8.gradle.kts"))`, as ktox's): given
     * its classpath by Gradle, which models it only where it is named, and analysed as Gradle compiles it, its project
     * the implicit receiver. Counted by the check, with no error.
     */
    @Test
    fun aScriptPluginABuildScriptAppliesResolves() = runBlocking {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"game\"\ninclude(\"app\")\n")
        write("app/build.gradle.kts", "plugins { java }\napply(from = rootProject.file(\"gradle/hello.gradle.kts\"))\n")
        write("gradle/hello.gradle.kts", "version = \"1\"\n\ntasks.register(\"hello\") {\n    doLast { println(project.name) }\n}\n")
        val root = build.toRealPath()
        val plugin = root.resolve("gradle/hello.gradle.kts")
        val out = java.io.ByteArrayOutputStream()
        val result = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(out), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, result, java.io.PrintStream(out))
        assertEquals(emptyMap(), result.buildFailures, out.toString())
        assertTrue(result.files.any { it.file == plugin }, "the script plugin is checked: $out")
        assertEquals(0, result.errors, out.toString())
    }

    /**
     * A precompiled script plugin (`kotlin-dsl`, `src/main/kotlin/my.conventions.gradle.kts`) using another plugin's
     * generated Kotlin DSL accessors (`kotlin { jvmToolchain(21) }`, `dependencies { implementation(...) }`) resolves
     * with zero errors on the very first read from a clean checkout (CODE-54).
     */
    @Test
    fun aPrecompiledScriptPluginResolvesFromACleanCheckout() {
        GradleBuilds.reads = true
        write("gradle/wrapper/gradle-wrapper.properties", Path.of(System.getProperty("user.dir")).resolve("../gradle/wrapper/gradle-wrapper.properties").toFile().readText())
        write("gradle.properties", "org.gradle.daemon.idletimeout=20000\n")
        write("settings.gradle.kts", "rootProject.name = \"conventions\"\n")
        write(
            "build.gradle.kts",
            """
            plugins {
                `kotlin-dsl`
            }
            repositories {
                mavenCentral()
                gradlePluginPortal()
            }
            dependencies {
                implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:$KOTLIN")
            }
            """.trimIndent() + "\n",
        )
        write(
            "src/main/kotlin/my.conventions.gradle.kts",
            """
            plugins {
                id("org.jetbrains.kotlin.jvm")
            }
            kotlin {
                jvmToolchain(21)
            }
            dependencies {
                implementation("org.jetbrains:annotations:24.0.0")
            }
            """.trimIndent() + "\n",
        )
        val root = build.toRealPath()
        val plugin = root.resolve("src/main/kotlin/my.conventions.gradle.kts")
        val out = java.io.ByteArrayOutputStream()
        val result = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(out), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, result, java.io.PrintStream(out))
        assertEquals(emptyMap(), result.buildFailures, out.toString())
        assertTrue(result.files.any { it.file == plugin }, "the precompiled script plugin is checked: $out")
        assertEquals(0, result.errors, out.toString())

        // Stored model preserves the generated accessor imports on a fresh start without re-syncing.
        GradleBuilds.forget()
        val syncsBefore = GradleBuilds.syncs.get()
        val cachedOut = java.io.ByteArrayOutputStream()
        val cached = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(cachedOut), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, cached, java.io.PrintStream(cachedOut))
        assertEquals(syncsBefore, GradleBuilds.syncs.get(), "cached model reused without re-sync")
        assertEquals(0, cached.errors, cachedOut.toString())

        // Deleting only the stored model and re-reading still resolves with zero errors.
        Files.deleteIfExists(root.resolve("build/ditto/ide-gradle.model"))
        GradleBuilds.forget()
        val rereadOut = java.io.ByteArrayOutputStream()
        val reread = ditto.ide.code.kotlin.ResolutionCheck.check(root, root, java.io.PrintStream(rereadOut), gradleMinutes = 5)
        ditto.ide.code.kotlin.ResolutionCheck.report(root, reread, java.io.PrintStream(rereadOut))
        assertEquals(0, reread.errors, rereadOut.toString())
    }

    /** The errors the IDE's analysis finds in [file] holding [text]. */
    private suspend fun errorsIn(file: Path, text: String, sourceDirectory: Path? = null): List<String> = kotlinx.coroutines.coroutineScope {
        var problems: List<ditto.ide.code.kotlin.KotlinProblem>? = null
        val analysed = KotlinFollow.analysed
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        val document = KotlinFollow.newDocument()
        val following = launch { KotlinFollow.follow(editor, document, file.filePath, sourceDirectory?.filePath, { emptyList() }, failed = { throw it }, problems = { problems = it }) }
        try {
            awaitThat("the analysis of $file", step = { Snapshot.sendApplyNotifications() }) { KotlinFollow.analysed != analysed && problems != null }
            checkNotNull(problems).filter { it.error }.map { "${text.substring(it.start, it.end)}: ${it.message}" }
        } finally {
            following.cancel()
        }
    }

    private companion object {
        /** The Kotlin the IDE analyses with, whose Gradle plugin the machine has. */
        val KOTLIN: String = org.jetbrains.kotlin.config.KotlinCompilerVersion.VERSION
    }
}
