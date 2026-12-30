package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.declarations.utils.hasStableParameterNames
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.KtRealSourceElementKind
import org.jetbrains.kotlin.CoreEnvironmentDeprecation
import org.jetbrains.kotlin.K1Deprecation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.cli.jvm.compiler.VfsBasedProjectEnvironment
import org.jetbrains.kotlin.cli.common.CLIConfigurationKeys
import org.jetbrains.kotlin.cli.jvm.compiler.psiJavaInterop
import org.jetbrains.kotlin.cli.jvm.compiler.toVfsBasedProjectEnvironment
import org.jetbrains.kotlin.cli.common.arguments.CommonCompilerArgumentsConfigurator
import org.jetbrains.kotlin.cli.common.arguments.K2JVMCompilerArguments
import org.jetbrains.kotlin.cli.common.arguments.parseCommandLineArguments
import org.jetbrains.kotlin.cli.common.arguments.toLanguageVersionSettings
import org.jetbrains.kotlin.cli.create
import org.jetbrains.kotlin.cli.pipeline.jvm.JvmFrontendPipelinePhase
import org.jetbrains.kotlin.cli.jvm.config.JvmClasspathRoot
import org.jetbrains.kotlin.fir.DependencyListForCliModule
import org.jetbrains.kotlin.jvm.environment.JvmClasspath
import org.jetbrains.kotlin.jvm.environment.JvmCompilationEnvironment
import org.jetbrains.kotlin.jvm.environment.JvmClasspathRootId
import org.jetbrains.kotlin.cli.jvm.config.addJavaSourceRoots
import org.jetbrains.kotlin.cli.jvm.config.addJvmClasspathRoots
import org.jetbrains.kotlin.com.intellij.openapi.Disposable
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiFileFactory
import org.jetbrains.kotlin.com.intellij.psi.impl.PsiFileFactoryImpl
import org.jetbrains.kotlin.com.intellij.testFramework.LightVirtualFile
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.scripting.compiler.plugin.ScriptingK2CompilerPluginRegistrar
import org.jetbrains.kotlin.idea.KotlinFileType
import org.jetbrains.kotlin.idea.KotlinLanguage
import org.jetbrains.kotlin.com.intellij.openapi.vfs.StandardFileSystems
import org.jetbrains.kotlin.com.intellij.openapi.vfs.VirtualFileManager
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.JVMConfigurationKeys
import org.jetbrains.kotlin.config.JvmTarget
import org.jetbrains.kotlin.config.LanguageFeature
import org.jetbrains.kotlin.config.LanguageVersion
import org.jetbrains.kotlin.config.languageVersionSettings
import org.jetbrains.kotlin.fir.FirSourceModuleData
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.resolve.providers.impl.FirBuiltinSyntheticFunctionInterfaceProvider
import org.jetbrains.kotlin.fir.resolve.providers.impl.syntheticFunctionInterfacesSymbolProvider
import org.jetbrains.kotlin.fir.session.FirJavaInterop
import org.jetbrains.kotlin.fir.session.FirJvmSessionFactory
import org.jetbrains.kotlin.fir.session.KmpModuleKind
import org.jetbrains.kotlin.platform.jvm.JvmPlatforms
import org.jetbrains.kotlin.diagnostics.KtDiagnosticWithSource
import org.jetbrains.kotlin.diagnostics.impl.DiagnosticsCollectorImpl
import org.jetbrains.kotlin.compiler.plugin.getCompilerExtensions
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirResolvedImport
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirImplicitInvokeCall
import org.jetbrains.kotlin.fir.expressions.FirResolvedQualifier
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.config.AnalysisFlags
import org.jetbrains.kotlin.diagnostics.impl.PendingDiagnosticsReporterImpl
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.DeclarationCheckersDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.checkers.expression.ExpressionCheckersDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.checkers.type.TypeCheckersDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.collectors.AbstractDiagnosticCollector
import org.jetbrains.kotlin.fir.analysis.collectors.CheckerRunningDiagnosticCollectorVisitor
import org.jetbrains.kotlin.fir.analysis.collectors.CliDiagnosticsCollector
import org.jetbrains.kotlin.fir.analysis.collectors.DiagnosticCollectorComponents
import org.jetbrains.kotlin.fir.analysis.checkers.context.MutableCheckerContext
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.asResolveState
import org.jetbrains.kotlin.fir.resolve.transformers.ReturnTypeCalculatorForFullBodyResolve
import org.jetbrains.kotlin.fir.analysis.collectors.components.AbstractDiagnosticCollectorComponent
import org.jetbrains.kotlin.fir.analysis.collectors.components.ControlFlowAnalysisDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.collectors.components.ErrorNodeDiagnosticCollectorComponent
import org.jetbrains.kotlin.fir.analysis.collectors.components.LanguageVersionSettingsDiagnosticComponent
import org.jetbrains.kotlin.fir.analysis.collectors.components.ReportCommitterDiagnosticComponent
import org.jetbrains.kotlin.fir.builder.PsiRawFirBuilder
import org.jetbrains.kotlin.fir.languageVersionSettings
import org.jetbrains.kotlin.fir.withFileAnalysisExceptionWrapping
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.resolve.providers.impl.FirProviderImpl
import org.jetbrains.kotlin.fir.resolve.transformers.FirGlobalResolveProcessor
import org.jetbrains.kotlin.fir.resolve.transformers.FirTransformerBasedResolveProcessor
import org.jetbrains.kotlin.fir.resolve.transformers.createAllCompilerResolveProcessors
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.FirResolvedTypeRef
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtAnonymousInitializer
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtTypeReference
import java.io.File
import ditto.ide.gradle.GradleModel
import org.jetbrains.kotlin.fir.session.AbstractFirKlibSessionFactory
import org.jetbrains.kotlin.fir.session.FirNativeSessionFactory
import org.jetbrains.kotlin.fir.session.FirWasmSessionFactory
import org.jetbrains.kotlin.io.ZipFileSystemCacheableAccessor
import org.jetbrains.kotlin.library.KotlinAbiVersion
import org.jetbrains.kotlin.library.loader.KlibLoader
import org.jetbrains.kotlin.library.loader.KlibPlatformChecker
import org.jetbrains.kotlin.load.kotlin.PackagePartProvider
import org.jetbrains.kotlin.platform.TargetPlatform
import org.jetbrains.kotlin.platform.konan.NativePlatforms
import org.jetbrains.kotlin.platform.wasm.WasmPlatforms
import org.jetbrains.kotlin.platform.wasm.WasmTarget
import org.jetbrains.kotlin.wasm.config.WasmConfigurationKeys
import org.jetbrains.kotlin.wasm.config.wasmTarget

/**
 * Kotlin source resolved by the Kotlin compiler's own K2 frontend (the Kotlin version the IDE builds with), as
 * IntelliJ's Kotlin plugin resolves it with the same frontend through its Analysis API: what each name, call and type in
 * the source refers to, for [KotlinColours] to colour as IntelliJ does.
 *
 * Holds a compiler environment over [classpath] (the JDK the editor runs on is added by the compiler); [analyse] parses
 * text given to it, so unsaved edits are read as they stand. One analysis runs at a time; [close] frees the environment.
 */
/**
 * [features]: the language features the code is compiled with beyond the release's own (`-Xcontext-parameters`), as
 * its compiler is given them.
 */
/**
 * [gradleScripts]: where given, the environment reads Kotlin build scripts as Gradle compiles them, with these implicit
 * imports (the Kotlin DSL's, which Gradle gives with each script's classpath): [GradleScriptDefinitions].
 */
/** [compilerPlugins]: the compiler plugins the code is compiled with, as its compiler is given them: [CompilerPlugins]. */
/**
 * [javaSources]: the directories of the Java code compiled with the Kotlin (a Gradle source set's `src/main/java`), whose
 * classes Kotlin code resolves to as the compiler reads them from their sources, every file's every top-level class.
 */
class KotlinAnalysis(
    val classpath: List<File>, features: Set<LanguageFeature> = emptySet(), gradleScripts: List<String>? = null, javaSources: List<File> = emptyList(),
    private val compilerPlugins: Plugins = Plugins.NONE,
    /** What the analysed module's code compiles against, where its modules' libraries ([Module.classpath]) are also in [classpath]. */
    private val moduleClasspath: List<File>? = null,
    /**
     * What the code is compiled for: the JVM, where [classpath] is a JVM classpath; else a Kotlin/Native target or
     * wasm, where it is the klibs the code compiles against, read as that platform's compiler reads them.
     */
    private val platform: GradleModel.Platform = GradleModel.Platform.JVM,
    /** The opt-in requirements the analysed module's code is compiled with (`languageSettings.optIn`), as its compiler is given them. */
    optIns: List<String> = emptyList(),
    /**
     * Whether Kotlin scripts (`hud.dota.xml.kts`) are analysed: by the script definitions [classpath] carries, as the
     * compiler finds them there ([ScriptTemplates]).
     */
    scripts: Boolean = false,
    /** The compiler arguments the code is compiled with, as `kotlinc` takes them: its language version, its Java version, its features. */
    arguments: List<String> = emptyList(),
) : AutoCloseable {
    /** Compiler plugins: the files they are loaded from, and their options (`<id>:<key>=<value>`). */
    data class Plugins(val classpath: List<File>, val options: List<String>) {
        companion object {
            val NONE = Plugins(emptyList(), emptyList())
        }
    }

    private val javaDirectories = javaSources
    private val disposable: Disposable = Disposer.newDisposable("ditto Kotlin analysis")
    /** What the code is compiled with but its build's plugins, over which other modules' own are loaded ([registrarsOf]). */
    private val withoutPlugins: CompilerConfiguration
    @OptIn(ExperimentalCompilerApi::class)
    private val configuration = CompilerConfiguration.create(messageCollector = MessageCollector.NONE).apply {
        put(CommonConfigurationKeys.MODULE_NAME, MODULE)
        val given = read(arguments) + optIns.flatMap { listOf("-opt-in", it) } + features.map { "-XXLanguage:+${it.name}" }
        // Read by the compiler's own reader of its arguments, so each means what it means to a build.
        val compiledWith = parseCommandLineArguments<K2JVMCompilerArguments>(given)
        if (given.isNotEmpty()) languageVersionSettings = compiledWith.toLanguageVersionSettings(CommonCompilerArgumentsConfigurator.Reporter.DoNothing)
        if (!platform.jvm) {
            // Klib code sees no JDK: its libraries are read from klibs alone (klibSessions).
            put(JVMConfigurationKeys.NO_JDK, true)
            if (platform.kind == GradleModel.Platform.WASM) put(WasmConfigurationKeys.WASM_TARGET, if (platform.target == "wasi") WasmTarget.WASI else WasmTarget.JS)
            return@apply
        }
        // The Java version its build compiles it for, which its inlined code may not be newer than; the IDE's own where none is said.
        put(JVMConfigurationKeys.JVM_TARGET, compiledWith.jvmTarget?.let(JvmTarget::fromString) ?: JvmTarget.JVM_21)
        // The JDK the editor runs on, which game code runs on.
        put(JVMConfigurationKeys.JDK_HOME, File(System.getProperty("java.home")))
        addJvmClasspathRoots(classpath)
        // The Java directories, and besides them each file declaring a top-level type not named as the file (`Circle` in
        // `Shapes.java`, which javac compiles with the rest): a directory finds a class by its file's name alone.
        addJavaSourceRoots(javaSources + JavaFileTypes.othersNamed(javaSources))
        // Particle effects are Kotlin scripts, which Kotlin reads through its scripting plugin: the project's script
        // definitions and the frontend's extensions for them.
        add(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, ScriptingK2CompilerPluginRegistrar())
        if (gradleScripts != null) GradleScriptDefinitions.configure(this, gradleScripts)
        else if (scripts) ScriptTemplates.definitions(classpath).takeIf { it.isNotEmpty() }?.let { put(org.jetbrains.kotlin.scripting.configuration.ScriptingConfigurationKeys.SCRIPT_DEFINITIONS, it) }
    }.also { made ->
        // Gradle's own for its scripts are none of a module's they are read with, whose build names those it has.
        withoutPlugins = made.copy().apply { if (platform.jvm) put(CompilerPluginRegistrar.COMPILER_PLUGIN_REGISTRARS, arrayListOf(ScriptingK2CompilerPluginRegistrar())) }
        check(CompilerPlugins.load(compilerPlugins, made, disposable)) { "the compiler could not load ${compilerPlugins.classpath}" }
    }
    // The compiler's own environment, which its K2 pipeline makes too, though the class is named part of K1's API.
    @OptIn(K1Deprecation::class, CoreEnvironmentDeprecation::class)
    private val environment = KotlinCoreEnvironment.createForProduction(disposable, configuration, EnvironmentConfigFiles.JVM_CONFIG_FILES)
    @OptIn(K1Deprecation::class, CoreEnvironmentDeprecation::class)
    private val projectEnvironment: VfsBasedProjectEnvironment = environment.toVfsBasedProjectEnvironment()

    /**
     * Java read as the compiler reads it, but for the finder of a session's Kotlin declarations as Java: each session's
     * would stay registered in the project for as long as the project lives.
     */
    private val javaInterop: FirJavaInterop = object : FirJavaInterop by projectEnvironment.psiJavaInterop() {
        override fun registerKotlinDeclarationsForJava(session: FirSession) {}
    }

    /**
     * The compiler's environment, which indexes the packages of a classpath once: the compiler's own reads every library's
     * index again for each session, and keeps each until the environment is freed.
     */
    private val compilation: JvmCompilationEnvironment = object : JvmCompilationEnvironment by projectEnvironment {
        private val packages = HashMap<JvmClasspath, PackagePartProvider>()

        override fun getPackagePartProvider(classpath: JvmClasspath): PackagePartProvider =
            synchronized(packages) { packages.getOrPut(classpath) { projectEnvironment.getPackagePartProvider(classpath) } }
    }
    private val factory = KtPsiFactory(environment.project, markGenerated = false)

    /** The JDK's parameter names, from its sources or the index the IDE carries ([JdkParameterNames.of]). */
    private val jdkNames by lazy { JdkParameterNames.of(File(System.getProperty("java.home")), ::parseJava) }

    /** [text], a Java source, parsed as the file [name] in this analysis' environment: a tree only, nothing resolved. */
    internal fun parseJava(name: String, text: String): org.jetbrains.kotlin.com.intellij.psi.PsiJavaFile =
        PsiFileFactory.getInstance(environment.project).createFileFromText(name, org.jetbrains.kotlin.com.intellij.lang.java.JavaLanguage.INSTANCE, text) as org.jetbrains.kotlin.com.intellij.psi.PsiJavaFile

    /**
     * [text] parsed as the file [name], in this analysis' environment: a tree only, nothing resolved. A source written
     * in Kotlin's grammar under a name of its own ([KotlinDialect]) is parsed as its compiler gives it to the Kotlin
     * compiler, at its own name, which its compiler's errors give: a file of declarations (`Blur.msl`) under its name
     * without the extension, and a script (`Fire.particles`) under Kotlin's script extension.
     */
    fun parse(name: String, text: String): KtFile {
        val unit = when {
            KotlinDialects.isDeclarations(name) -> name.substringBeforeLast('.')
            KotlinDialects.isScript(name) -> name.substringBeforeLast('.') + ".kts"
            // A script (`build.gradle.kts`) is configured by its path, which only a file with a virtual file has.
            name.endsWith(".kts") -> name
            else -> return factory.createFile(name, text).also { it.putUserData(SOURCE_TEXT, text) }
        }
        val source = object : LightVirtualFile(unit, KotlinFileType.INSTANCE, text) {
            override fun getPath(): String = name
        }
        // Physical, so the file is given its virtual file, whose path the IR, and so the shader compiler, names it by.
        return ((PsiFileFactory.getInstance(environment.project) as PsiFileFactoryImpl).trySetupPsiForFile(source, KotlinLanguage.INSTANCE, true, false) as KtFile)
            .also { it.putUserData(SOURCE_TEXT, text) }
    }

    /**
     * [text] of the file [name] parsed ([parse]) without the code of its functions, constructors, accessors and initializers
     * in braces, blanked so every declaration stays at its offset and line. Whoever uses a module sees none of that code,
     * and a module's trees with it take most of what the module holds. Kept is what gives a declaration its type (an
     * expression body, an initializer) and code that may say a contract.
     */
    private fun parseDeclarations(name: String, text: String): KtFile {
        if (!name.endsWith(".kt")) return parse(name, text)
        val blanked = KotlinBodyBlanker.blank(text) ?: return parse(name, text)
        return parse(name, blanked).also {
            it.putUserData(FULL_SOURCE_TEXT, text)
            it.putUserData(SOURCE_TEXT, text)
        }
    }

    /** What a tree was parsed from: [whole], or its declarations alone ([parseDeclarations]). */
    private data class Parsed(val module: String?, val name: String, val text: String, val whole: Boolean)

    /**
     * The modules of [sources] parsed with all their code: those the analysed one gives the `actual`s of and those that
     * use it, whose code may use its declarations, and those with a source whose bodies are asked for ([bodies], by its
     * index). Of the others, which it only uses, the declarations are.
     */
    private fun wholeModules(sources: List<Source>, bodies: (Int) -> Boolean): Set<Module> {
        val whole = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Module, Boolean>())
        for ((i, source) in sources.withIndex()) source.module?.let { if (it.use == Module.Use.DEPENDS_ON || it.use == Module.Use.DEPENDENT || it !in whole && bodies(i)) whole += it }
        return whole
    }

    // The trees the last analysis parsed, by module, name and text: a file not changed since is not parsed again (with its
    // bodies, which a tree parses as it is first read, a module's files take half a second to a second). A tree holds
    // no analysis: each session builds its own FIR from it.
    private var parsedLast = HashMap<Parsed, KtFile>()

    /** [source]'s whole tree, reused from [parsedLast] where unchanged. */
    @Synchronized
    internal fun parsed(source: Source): KtFile =
        parsedLast[Parsed(source.module?.name, source.name, source.text, whole = true)] ?: parse(source.name, source.text)

    /** [source]'s own text without its functions' bodies ([KotlinUsages.declaredText]), from its tree as last parsed. */
    @Synchronized
    internal fun declaredText(source: Source): String = KotlinUsages.declaredText(
        parsedLast[Parsed(source.module?.name, source.name, source.text, whole = false)]
            ?: parsedLast[Parsed(source.module?.name, source.name, source.text, whole = true)]
            ?: parseDeclarations(source.name, source.text),
    )

    /** The names of the last [Module.Use.DEPENDENT] modules read. */
    private var dependents: Set<String> = emptySet()

    /**
     * [sources] parsed ([parse]; of a module not in [whole], or a peer of the analysed module where ![ownWhole], its
     * declarations: [parseDeclarations], side by side), each tree of a module, name and text the last analysis had given
     * again; kept for the next where [keep].
     */
    private fun parsedAll(sources: List<Source>, whole: Set<Module>, ownWhole: Boolean = true, keep: Boolean = true): ArrayList<KtFile> =
        parsedAll(sources, BooleanArray(sources.size) { i -> sources[i].module.let { if (it == null) (i == 0 || ownWhole) else it in whole } }, keep)

    private fun parsedAll(sources: List<Source>, wholeFiles: BooleanArray, keep: Boolean = true): ArrayList<KtFile> {
        val now = HashMap<Parsed, KtFile>(sources.size * 2)
        // By module too: a module depended on keeps its own trees ([lastMade]), never one of the analysed module.
        val keys = sources.mapIndexed { i, it -> Parsed(it.module?.name, it.name, it.text, wholeFiles[i]) }
        fun parseKey(key: Parsed) = if (key.whole) parse(key.name, key.text) else parseDeclarations(key.name, key.text)
        val missing = keys.filterTo(LinkedHashSet()) { it !in parsedLast }
        val parsed = if (missing.size > 1) missing.associateWith { key ->
            java.util.concurrent.CompletableFuture.supplyAsync({ parseKey(key) }, treeBuilders)
        } else emptyMap()
        // None is left parsing where one fails: the environment may be freed once this returns.
        for (each in parsed.values) runCatching { each.join() }
        val files = keys.mapTo(ArrayList(sources.size)) { key ->
            // Two sources of one name and text are two files: each its own tree.
            if (key in now) parseKey(key)
            else (parsedLast[key] ?: parsed[key]?.join() ?: parseKey(key)).also { now[key] = it }
        }
        if (keep) {
            // The trees of the modules that use the analysed one stay for the next count of its uses.
            if (sources.any { it.module?.use == Module.Use.DEPENDENT }) dependents = sources.mapNotNullTo(HashSet()) { source -> source.module?.takeIf { it.use == Module.Use.DEPENDENT }?.name }
            else for ((key, tree) in parsedLast) if (key.module in dependents) now.putIfAbsent(key, tree)
            // Unchanged declarations-only trees stay cached across whole-module passes so the next edit or pass does not re-blank them.
            for ((key, tree) in parsedLast) if (!key.whole && Parsed(key.module, key.name, key.text, true) in now) now.putIfAbsent(key, tree)
            parsedLast = now
        } else {
            // Passing text is only target's (sources[0]); peer files' trees stay cached for subsequent completions,
            // while DEPENDENT modules checked by mayMention are not retained in the JVM analysis' cache.
            for (i in 1 until keys.size) if (sources[i].module?.use != Module.Use.DEPENDENT) now[keys[i]]?.let { parsedLast.putIfAbsent(keys[i], it) }
        }
        return files
    }

    /**
     * If [lastOwn] is unmutated and holds every own-module source of [sources] with the same name and text (and parsed
     * whole wherever [wholeFiles] asks for bodies), returns the mapping from [sources] index to [lastOwn]'s exact
     * [KtFile] so [ownModule] reuses [lastOwn] without rebuilding.
     */
    private fun matchLastOwn(sources: List<Source>, wholeFiles: BooleanArray): Map<Int, KtFile>? {
        val kept = lastOwn ?: return null
        if (kept.bodyMutated || kept.texts.size != kept.files.size) return null
        val byKey = HashMap<Pair<String, String>, ArrayDeque<KtFile>>(kept.files.size * 2)
        for (j in kept.files.indices) byKey.getOrPut(kept.texts[j]) { ArrayDeque(1) }.addLast(kept.files[j])
        val matched = HashMap<Int, KtFile>(kept.files.size * 2)
        var ownCount = 0
        for (i in sources.indices) {
            val source = sources[i]
            if (source.module != null) continue
            ownCount++
            val queue = byKey[source.name to source.text] ?: return null
            if (queue.isEmpty()) return null
            val candidate = if (wholeFiles[i]) {
                val whole = queue.firstOrNull { it.getUserData(FULL_SOURCE_TEXT) == null } ?: return null
                queue.remove(whole)
                whole
            } else {
                queue.removeFirst()
            }
            matched[i] = candidate
        }
        return if (ownCount == kept.files.size) matched else null
    }

    // The libraries' sessions (the classpath's and the JDK's classes, or the klibs'), made once and kept, so what they
    // read of the libraries is read once; each analysis makes only its sources' session over them, as the compiler's
    // `prepareJvmSessions` (`prepareNativeSessions`, `prepareWasmSessions`) makes the three for one module.
    private val rootName = Name.special("<$MODULE>")
    private val extensionRegistrars = configuration.getCompilerExtensions(FirExtensionRegistrar)

    /** What the code of modules compiled with other plugins than the analysed one's is read with, by those plugins. */
    private val otherRegistrars = HashMap<Plugins, List<FirExtensionRegistrar>>()

    /** The compiler's extensions [module]'s code is read with: its own plugins' ([Module.compilerPlugins]). */
    private fun registrarsOf(module: Module): List<FirExtensionRegistrar> {
        val plugins = module.compilerPlugins?.takeIf { it != compilerPlugins } ?: return extensionRegistrars
        return otherRegistrars.getOrPut(plugins) { CompilerPlugins.extensionsOf(plugins, extensionRegistrars, withoutPlugins, disposable) }
    }

    /** The compiler's session factory for klib code: Kotlin/Native's or wasm's; null for the JVM's. */
    private val klibFactory: AbstractFirKlibSessionFactory<*>? = when (platform.kind) {
        GradleModel.Platform.NATIVE -> FirNativeSessionFactory
        GradleModel.Platform.WASM -> FirWasmSessionFactory.of(configuration.wasmTarget)
        else -> null
    }

    /** The platform the compiler resolves the code for, as its pipeline for the platform names it. */
    private val targetPlatform: TargetPlatform = when (platform.kind) {
        GradleModel.Platform.NATIVE -> NativePlatforms.unspecifiedNativePlatform
        GradleModel.Platform.WASM -> if (configuration.wasmTarget == WasmTarget.WASI) WasmPlatforms.wasmWasi else WasmPlatforms.wasmJs
        else -> JvmPlatforms.unspecifiedJvmPlatform
    }

    private fun jvmContext(configuration: CompilerConfiguration, libraries: JvmClasspath) = FirJvmSessionFactory.Context(configuration, compilation, libraries, javaInterop)

    private val sharedLibrarySession: FirSession = klibFactory?.createSharedLibrarySession(rootName, configuration, extensionRegistrars)
        ?: FirJvmSessionFactory.createSharedLibrarySession(
            rootName, extensionRegistrars, configuration.languageVersionSettings, jvmContext(configuration, JvmClasspath.ProjectLibraries()),
        )

    /**
     * The klibs Kotlin/Native's compiler adds to those it is given: its distribution's standard library and the
     * target's platform libraries (`posix`, `windows`, ...).
     */
    private val distribution: List<File> = if (platform.kind == GradleModel.Platform.NATIVE && platform.home.isNotEmpty()) {
        listOf(File(platform.home, "klib/common"), File(platform.home, "klib/platform/${platform.target}"))
            .flatMap { directory -> directory.listFiles().orEmpty().sortedBy { it.name } }
    } else emptyList()

    /** The libraries a module's code is resolved with: its own [list] of them, their [roots] (the JVM's) and their [session]. */
    private class Libraries(val list: DependencyListForCliModule, val roots: JvmClasspath?, val session: FirSession)

    /** How many library sessions the analysis has made: each reads the libraries it is asked for once more. */
    internal var librarySessions = 0
        private set

    /** JVM libraries: the classpath [configuration] names, [roots] being what it holds. */
    private fun jvmLibraries(configuration: CompilerConfiguration, roots: JvmClasspath): Libraries {
        librarySessions++
        val list = JvmFrontendPipelinePhase.createLibraryListForJvm(MODULE, configuration, emptyList())
        val session = SharedLibraries.session(
            sharedLibrarySession, list.moduleDataProvider, extensionRegistrars, configuration.languageVersionSettings,
            jvmContext(configuration, roots),
        )
        return Libraries(list, roots, session)
    }

    // Klibs stay open once read, as the compiler keeps them, until the environment is freed: opening one reads its whole index.
    private val klibFiles = ZipFileSystemCacheableAccessor(KLIBS_OPEN).also { Disposer.register(disposable, it::reset) }

    /** Klib libraries: [files], with the distribution's, those of the platform's loaded as its compiler loads them. */
    private fun klibLibraries(files: List<File>, factory: AbstractFirKlibSessionFactory<*>): Libraries {
        val klibs = KlibLoader {
            libraryPaths((distribution + files).map { it.absolutePath }.distinct())
            platformChecker(if (platform.kind == GradleModel.Platform.NATIVE) KlibPlatformChecker.Native(platform.target) else KlibPlatformChecker.Wasm(configuration.wasmTarget.alias))
            maxPermittedAbiVersion(KotlinAbiVersion.CURRENT)
            zipFileSystemAccessor(klibFiles)
        }.load().librariesStdlibFirst
        val list = DependencyListForCliModule.build(Name.identifier(MODULE)) { dependencies(klibs.map { it.path.toString() }) }
        librarySessions++
        return Libraries(list, null, factory.createLibrarySession(klibs, sharedLibrarySession, list.moduleDataProvider, extensionRegistrars, configuration))
    }

    private val libraries: Libraries by lazy {
        klibFactory?.let { klibLibraries(classpath, it) } ?: jvmLibraries(configuration, JvmClasspath.ProjectLibraries())
    }

    /**
     * The analysed module's libraries: [moduleClasspath] alone, where the analysis' classpath also holds its modules'
     * libraries, which its code does not see, in a session of their own; else [libraries]. Its modules' code is
     * resolved with all of [libraries], one session for all of them: a session of each module's own read the same
     * libraries again for each (a source set using 50 projects: 18 sessions, 1.8 GB more of the heap). A module's code
     * may so see a library only another module brings, never fewer than its own; as the projects used without
     * multiplatform code always were, read together over all their libraries.
     */
    private val moduleLibraries: Libraries by lazy {
        val own = moduleClasspath?.mapTo(HashSet()) { it.absoluteFile } ?: return@lazy libraries
        val left = classpath.filter { it.absoluteFile !in own }
        if (left.isEmpty()) return@lazy libraries
        klibFactory?.let { factory -> return@lazy klibLibraries(classpath.filter { it.absoluteFile in own }, factory) }
        val seen = JvmClasspath.ProjectLibraries(left.map { JvmClasspathRootId.of(it.toPath()) })
        val named = configuration.copy().apply {
            put(CLIConfigurationKeys.CONTENT_ROOTS, getList(CLIConfigurationKeys.CONTENT_ROOTS).filter { it !is JvmClasspathRoot || it.file.absoluteFile in own })
        }
        jvmLibraries(named, seen)
    }

    /**
     * A new session for the module's sources, over the kept libraries' sessions (`SessionConstructionUtils.createSingleSession`),
     * and over [dependency], the session of the modules it depends on, where it has any.
     */
    private fun sourceSession(
        dependencies: List<FirSession> = emptyList(), name: Name = rootName, friends: List<FirSession> = emptyList(), dependsOn: List<FirSession> = emptyList(),
        libraries: Libraries = this.libraries, extensionRegistrars: List<FirExtensionRegistrar> = this.extensionRegistrars,
    ): FirSession {
        val list = libraries.list
        val moduleData = FirSourceModuleData(
            name, list.regularDependencies + dependencies.map { it.moduleData }, list.dependsOnDependencies + dependsOn.map { it.moduleData },
            list.friendDependencies + friends.map { it.moduleData }, targetPlatform,
        )
        // A module over the source sets it depends on is their platform's; one over none is a module of its own.
        val kind = if (dependsOn.isNotEmpty()) KmpModuleKind.LeafRegularModule else KmpModuleKind.SingleModule
        klibFactory?.let { factory ->
            return factory.createSourceSession(moduleData, extensionRegistrars, configuration, kind, null) {
                registerComponent(FirBuiltinSyntheticFunctionInterfaceProvider::class, sharedLibrarySession.syntheticFunctionInterfacesSymbolProvider)
            }
        }
        // A context of its own, so each session has its own Java components, as before 2.3.20 it was given them.
        return FirJvmSessionFactory.createSourceSession(
            moduleData, { null }, extensionRegistrars, configuration, jvmContext(configuration, libraries.roots!!), kind,
        ) { registerComponent(FirBuiltinSyntheticFunctionInterfaceProvider::class, libraries.session.syntheticFunctionInterfacesSymbolProvider) }
    }

    /**
     * How long the last analysis' parts took, in milliseconds: making its sessions, resolving, checking the target, and
     * checking its dialects' code ([KotlinDialect.problems]; 0 for a file without).
     */
    class Timings(val sessions: Double, val resolution: Double, val checks: Double, val dialects: Double = 0.0) {
        override fun toString() = "sessions %.0f ms, resolution %.0f ms, checks %.0f ms, dialects %.0f ms".format(sessions, resolution, checks, dialects)
    }

    @Volatile
    var timings: Timings? = null
        private set

    /**
     * A source file: its file [name] (`Bag.kt`, or a shader's `Blur.msl`), its text, and the [module] it is code of:
     * null, the analysed module's, else another module the analysed one compiles against, which is resolved in a session
     * of its own, as that module is compiled apart: its `internal` declarations are not visible, as the compiler sees them.
     */
    class Source(val name: String, val text: String, val module: Module? = null) {
        /** [dependency]: code of the module the analysed one depends on ([Module.DEPENDENCY]), a Gradle project's. */
        constructor(name: String, text: String, dependency: Boolean) : this(name, text, if (dependency) Module.DEPENDENCY else null)

        /** Whether it is code of another module than the analysed one. */
        val dependency: Boolean get() = module != null
    }

    /**
     * A module the analysed one compiles against, as its [use] says, its sources resolved in a session of their own over
     * the sessions of the modules it [dependsOn] (`commonMain`, for a multiplatform `jvmMain`), its [dependencies] (the
     * projects it uses) and its [friends] (whose `internal` declarations it sees), as the compiler's sessions for one
     * compilation's source sets are made. None of them may lead back to it.
     */
    class Module(
        val name: String,
        val use: Use,
        val dependsOn: List<Module> = emptyList(),
        val dependencies: List<Module> = emptyList(),
        val friends: List<Module> = emptyList(),
        /**
         * What its code compiles against, where not the analysed module's: a used project's own libraries, which the
         * analysis' [KotlinAnalysis.classpath] holds and the analysed module's code does not see. Its code is resolved
         * with all of that classpath, as every module's is (one library session for all).
         */
        val classpath: List<File>? = null,
        /**
         * Whether the analysed module's code sees it; else only those it is a dependency of do, as a project's own that
         * its build keeps from its users: declarations there, of a name a library has too, are not what the code names.
         */
        val seen: Boolean = true,
        /** The compiler plugins it is compiled with; null for the analysed module's. */
        val compilerPlugins: Plugins? = null,
    ) {
        /** How the analysed module uses a module. */
        enum class Use {
            /** Its code compiles against the module's, without its `internal` declarations: another project's. */
            DEPENDENCY,

            /** Its code compiles against the module's, `internal` declarations included: main's, for a test. */
            FRIEND,

            /** It gives the `actual`s of the module's `expect` declarations: a multiplatform source set it depends on. */
            DEPENDS_ON,

            /** Its code can use the analysed module's, or is used by code that can: read only to find uses ([analyseMentions]). */
            DEPENDENT,
        }

        companion object {
            /** The module that [Source.dependency] code is of: every other project a source set uses, together. */
            val DEPENDENCY = Module("dependencies", Use.DEPENDENCY)

            /** The analysed module itself, as the [Use.DEPENDENT]s that use it name it. */
            val OWN = Module("own", Use.DEPENDENCY)
        }
    }

    /** One file's analysis: its tree, what the compiler resolved in it, and the session that resolved it. */
    class Resolved(
        val file: KtFile, val session: FirSession, val fir: FirFile,
        /** The other sources' trees, in their order. */
        val others: List<KtFile> = emptyList(),
        /** The scopes resolution made, which member scopes are asked for through. */
        val scopeSession: org.jetbrains.kotlin.fir.resolve.ScopeSession = org.jetbrains.kotlin.fir.resolve.ScopeSession(),
        /** The classpath it was resolved against, where the classes an unresolved name may be imported from are looked up. */
        val libraries: List<File> = emptyList(),
    ) {
        /** The JDK's parameter names, where its sources are had ([parameterNames]). */
        internal var jdkNames: JdkParameterNames? = null

        /**
         * The names [function]'s parameters are called by: its own, or, a JDK method's compiled without them, its
         * source's; null where neither is had.
         */
        @OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)
        fun parameterNames(function: org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol<*>): List<String>? =
            if (function.fir.hasStableParameterNames) function.valueParameterSymbols.map { it.name.asString() } else jdkNames?.names(function)

        /** Each declaration's symbol by its PSI (a constructor's `val` parameter has two: the parameter and the property). */
        val declarations = HashMap<PsiElement, MutableList<FirBasedSymbol<*>>>()

        /** Each expression's resolved type, by its PSI, as completion after a dot needs its receiver's. */
        val expressionTypes = HashMap<PsiElement, ConeKotlinType>()

        /** Each name expression's resolved symbol, by the name's PSI. */
        val references = HashMap<PsiElement, FirBasedSymbol<*>>()

        /** Each call's callee symbol, by the call's PSI, and whether the call is an implicit `invoke`. */
        val calls = HashMap<PsiElement, FirBasedSymbol<*>>()
        val implicitInvokes = HashSet<PsiElement>()

        /** Each call itself, by the call's PSI, for what its receivers and its function's parameters say. */
        val callExpressions = HashMap<PsiElement, FirFunctionCall>()

        /**
         * The receivers the code does not write: for each thing read or called of a `this` left out, by its PSI, each
         * such `this`, a class's or that of a function or a lambda with a receiver (a layout's scope).
         */
        val implicitReceivers = HashMap<PsiElement, MutableList<org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression>>()

        /** What each `this` written is bound to: a class, or a function's or property's receiver (its receiver parameter). */
        val thisBound = HashMap<PsiElement, FirBasedSymbol<*>>()

        /** Each written type's resolved type, by its type reference. */
        val types = HashMap<KtTypeReference, ConeKotlinType>()

        /** Each `when`, by its PSI, for the cases it misses. */
        val whens = HashMap<PsiElement, org.jetbrains.kotlin.fir.expressions.FirWhenExpression>()

        /** Expressions the compiler smart-casts, stably. */
        val smartCasts = HashSet<PsiElement>()

        /** The type each of [smartCasts] has there, as smart-cast (`String` of an `Any` checked `is String`). */
        val smartCastTypes = HashMap<PsiElement, org.jetbrains.kotlin.fir.types.ConeKotlinType>()

        /**
         * Each call that takes arguments, by its PSI (a call, an annotation, a supertype's or a constructor's delegation
         * call): which parameter each argument goes to.
         */
        val argumentCalls = HashMap<PsiElement, org.jetbrains.kotlin.fir.expressions.FirCall>()

        /** Each function call written (`f()`, `a.f()`), by its call's PSI: its type arguments, written or inferred. */
        val functionCalls = HashMap<PsiElement, FirFunctionCall>()

        /** What each call or read of something with context parameters gives them, by the name it is made by: the context's values, in their order. */
        val contextArguments = HashMap<PsiElement, List<org.jetbrains.kotlin.fir.expressions.FirExpression>>()

        /** What each compound assignment (`a += b`) calls: `plusAssign`, or `plus` where its result is assigned. */
        val assignmentOperators = HashMap<PsiElement, FirBasedSymbol<*>>()

        /**
         * Each operator function the code uses by its convention, not its name (`a + b`, `-a`, `a[i]`, `a()`, `x in a`,
         * `a < b`, `for (x in a)`, `val (x, y) = a`, `by lazy`), by the PSI the use is written as (the operator's sign,
         * the brackets, the arguments, the loop's range, the entry, the `by`), as IntelliJ's references to them stand.
         */
        val operatorUses = HashMap<PsiElement, MutableList<FirBasedSymbol<*>>>()

        /** Every function and property the code uses, by its name or by a convention, the compiler's own calls of them among them. */
        internal val called = HashSet<org.jetbrains.kotlin.name.CallableId>()

        /** The imports nothing in the file uses, in their order. */
        internal val unusedImports: List<org.jetbrains.kotlin.psi.KtImportDirective> by lazy { KotlinUnusedImports.of(this) }

        /** Qualifier names that stand for their class's companion object (`Counter.make()`'s `Counter`). */
        val companionQualifiers = HashSet<PsiElement>()

        /** Each import's resolved form, by the import's imported name. */
        val imports = HashMap<PsiElement, FirResolvedImport>()

        /** The compiler's errors and warnings in the file, each on the ranges it marks. */
        val diagnostics = ArrayList<Diagnostic>()

        /** Maps original FIR PSI nodes to the current [file]'s PSI after in-block incremental edits. */
        internal var psiRemap: java.util.IdentityHashMap<PsiElement, PsiElement>? = null

        /** Parameter and type hints computed for this analysis, reused outside the edited body on incremental edits. */
        internal var cachedHints: List<KotlinParameterHints.Hint>? = null

        /** Previous hints and the edited body slice for O(edited body) incremental hint computation. */
        internal class IncrementalHints(
            val previous: List<KotlinParameterHints.Hint>,
            val oldStart: Int,
            val oldEnd: Int,
            val newBody: org.jetbrains.kotlin.psi.KtExpression,
            val delta: Int,
        )

        internal var incrementalHints: IncrementalHints? = null

        /** Base (before-resolve + semantic) colour marks for this analysis, reused on calm passes and incremental edits. */
        internal class BaseMarks(
            val lambdaBraces: Boolean,
            val before: List<KotlinColours.Mark>,
            val semantic: List<KotlinColours.Mark>,
        )

        internal var cachedBaseMarks: BaseMarks? = null

        /** Previous base colour marks and the edited body slice for O(edited body) incremental colouring. */
        internal class IncrementalMarks(
            val previous: BaseMarks,
            val oldStart: Int,
            val oldEnd: Int,
            val newBody: org.jetbrains.kotlin.psi.KtExpression,
            val delta: Int,
        )

        internal var incrementalMarks: IncrementalMarks? = null

        /** Outside import uses box and edited body for O(edited body) unused-import computation across edits in one function. */
        internal class IncrementalImports(
            val outside: KotlinUnusedImports.OutsideUsesBox,
            val newBody: org.jetbrains.kotlin.psi.KtExpression,
        )

        internal var incrementalImports: IncrementalImports? = null

        /** Returns [psi] mapped into the current [file], or [psi] itself when unchanged. */
        internal fun psiOf(psi: PsiElement): PsiElement = psiRemap?.get(psi) ?: psi
    }

    /** A compiler diagnostic: its factory's name (`UNRESOLVED_REFERENCE`), its severity and the ranges it marks. */
    class Diagnostic(val name: String, val severity: org.jetbrains.kotlin.diagnostics.Severity, val ranges: List<org.jetbrains.kotlin.com.intellij.openapi.util.TextRange>, val message: String = name)

    /** The sources of the classpath's libraries, found and parsed as they are first asked for. */
    val librarySources: LibrarySources by lazy { LibrarySources(::parse, classpath) }

    /**
     * Where [symbol], a library's declaration, is declared in its source, that source analysed on its own: its
     * analysis, and the declaration in it. Null where the library's sources are not to be found.
     */
    @Synchronized
    fun librarySource(symbol: org.jetbrains.kotlin.fir.symbols.FirBasedSymbol<*>): Pair<Resolved, org.jetbrains.kotlin.psi.KtDeclaration>? {
        val (path, declaration) = librarySources.declaration(symbol) ?: return null
        val resolved = analyse(Source(path.fileName.toString(), declaration.containingFile.text), checkDialects = false, passing = true) ?: return null
        val at = ((declaration as? org.jetbrains.kotlin.psi.KtNamedDeclaration)?.nameIdentifier ?: declaration).textRange.startOffset
        val again = org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil.getParentOfType(resolved.file.findElementAt(at), declaration::class.java, false) ?: return null
        return resolved to again
    }

    /**
     * Resolves [target] against [others], the module's other sources: every file's declarations, the target's bodies.
     * With [checks], the target is checked as the compiler checks it, its diagnostics (and, with [checkDialects], what
     * the compilers of the [KotlinDialect]s whose code it declares find) given; without, it is only resolved, as completion needs it, which IntelliJ's completion
     * does without diagnostics too: the checks are a quarter of a warm analysis. [stop], asked before each file of each
     * phase, ends it with a [java.util.concurrent.CancellationException], as when the text or its build changed.
     * The module is kept as resolved ([ownModule]) for the next analysis over the same sources, of any of its files; but
     * for [passing] text, not a file's as it stands (completion's placeholder in it), what was kept stays. With [at],
     * only the function, property or initializer that offset is in has its body resolved; where it is in none, all have.
     */
    /** Count of analyses answered by the in-block incremental fast path, for tests. */
    internal var incrementalHits = 0
        private set

    /** Count of passing (completion / parameter-info) analyses answered by the in-block incremental fast path, for tests. */
    internal var incrementalPassingHits = 0
        private set

    @Synchronized
    fun analyse(
        target: Source, others: List<Source> = emptyList(), checkDialects: Boolean = true, checks: Boolean = true,
        passing: Boolean = false, at: Int? = null, incremental: Boolean = false, stop: () -> Boolean = { false },
    ): Resolved? {
        val started = System.nanoTime()
        if (incremental && target.name.endsWith(".kt")) {
            if (checks && at == null && !passing) {
                tryIncremental(target, others, stop, started)?.let { return it }
            } else if (!checks && passing) {
                tryIncrementalPassing(target, others, stop, started)?.let { return it }
            }
        }
        val sources = listOf(target) + others
        val whole = wholeModules(sources) { false }
        val wholeFiles = BooleanArray(sources.size) { i -> sources[i].module.let { if (it == null) i == 0 else it in whole } }
        val reused = matchLastOwn(sources, wholeFiles)
        if (reused != null) for ((i, kt) in reused) wholeFiles[i] = kt.getUserData(FULL_SOURCE_TEXT) == null
        var all = parsedAll(sources, wholeFiles, keep = !passing)
        if (reused != null) for ((i, kt) in reused) all[i] = kt
        var file = all[0]
        val sessions = moduleSessions(sources, all, whole, stop)
        val sessionsMade = System.nanoTime()
        val reporter = DiagnosticsCollectorImpl()
        // Every file's declarations are resolved, so the target's references to them resolve, but only the target's
        // bodies; only the target is checked, as only its diagnostics show.
        val ownAllWhole = sources.indices.all { i -> sources[i].module != null || wholeFiles[i] }
        val ownPeerBodies = sources.indices.any { i -> i > 0 && sources[i].module == null && wholeFiles[i] }
        var own = ownModule(sources, all, sessions, ownWhole = ownAllWhole, peerBodies = ownPeerBodies, keep = !passing, stop = stop)
        // Code of a dialect with a compiler of its own is checked by that compiler too, over the module's IR, as
        // compiling it would: every file's body is resolved with the target's (its code may use other files'
        // declarations, and abstract classes give theirs to the objects deriving them).
        fun dialects() = if (checks && checkDialects && platform.jvm) KotlinDialects.all.filter { it.declares(own.session, own.firOf(file)) } else emptyList()
        // A file resolved in parts, to find what it uses, is not checked; a dialect needs every peer's body: rebuild whole.
        val needsWhole = checks && !own.whole && dialects().isNotEmpty()
        if (needsWhole || checks && own.isInParts() && (own.resolution.isInParts(own.firOf(file)) || dialects().isNotEmpty())) {
            lastOwn = null
            inBlock = null
            if (needsWhole) {
                all = parsedAll(sources, whole, ownWhole = true, keep = !passing)
                file = all[0]
            }
            own = ownModule(sources, all, sessions, ownWhole = needsWhole || ownAllWhole, peerBodies = needsWhole || ownPeerBodies, keep = !passing, stop = stop)
        }
        val session = own.session
        val scopeSession = own.scope
        val fir = own.firOf(file)
        val dialects = dialects()
        val checked = if (dialects.isEmpty()) emptyList() else listOf(fir) + own.fir.filter { it !== fir }
        for (each in checked.ifEmpty { listOf(fir) }) {
            if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")
            val there = at != null && own.resolution.resolveBodiesOf(each) { member -> member.source?.let { at in it.startOffset..it.endOffset } == true }
            if (!there) own.resolution.resolveBodies(each)
        }
        val resolvedAt = System.nanoTime()
        if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")
        if (checks) {
            own.resolution.inherited(fir)
            runAllCheckers(session, scopeSession, fir, reporter)
        }
        val checkedAt = System.nanoTime()
        return Resolved(file, session, fir, all.drop(1), scopeSession, classpath).also { resolved ->
            index(resolved, own.resolution)
            for (diagnostic in reporter.diagnostics) {
                val at = diagnostic as? KtDiagnosticWithSource ?: continue
                if (at.psiFile !== file) continue
                val message = runCatching { diagnostic.renderMessage() }.getOrDefault(diagnostic.factoryName)
                resolved.diagnostics += Diagnostic(diagnostic.factoryName, diagnostic.severity, at.textRanges, message)
            }
            // As the compiler, a dialect's compiler runs only on Kotlin without errors.
            if (checks && dialects.isNotEmpty() && resolved.diagnostics.none { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }) {
                val inKotlin = KotlinDialects.of(target.name) == null
                for (dialect in dialects) dialect.problems(configuration, session, scopeSession, checked, fir, inKotlin)?.let { resolved.diagnostics += it }
            }
            if (incremental && checks && at == null && !passing && target.name.endsWith(".kt") && dialects.isEmpty() && own === lastOwn && !own.bodyMutated) {
                val (firByKt, ancestors) = KotlinIncremental.indexFunctions(fir)
                val otherKeys = others.map { Triple(it.module?.name, it.name, it.text) }
                inBlock = InBlock(target.name, target.text, file, file, own, fir, otherKeys, resolved, firByKt, ancestors, null, null, null, null, 0)
            } else if (!passing) {
                inBlock = null
            }
            timings = Timings((sessionsMade - started) / 1e6, (resolvedAt - sessionsMade) / 1e6, (checkedAt - resolvedAt) / 1e6, (System.nanoTime() - checkedAt) / 1e6)
        }
    }

    /** State kept for in-block incremental re-analysis of the last target file ([tryIncremental]). */
    private class InBlock(
        val name: String,
        val text: String,
        val file: KtFile,
        val rootFile: KtFile,
        val own: Made,
        val fir: FirFile,
        val others: List<Triple<String?, String, String>>,
        val resolved: Resolved,
        val firByKt: java.util.IdentityHashMap<PsiElement, org.jetbrains.kotlin.fir.declarations.FirFunction>,
        val ancestors: java.util.IdentityHashMap<org.jetbrains.kotlin.fir.declarations.FirFunction, List<org.jetbrains.kotlin.fir.declarations.FirDeclaration>>,
        val rootToCurrent: java.util.IdentityHashMap<PsiElement, PsiElement>?,
        val editedFunction: org.jetbrains.kotlin.fir.declarations.FirFunction?,
        val outsideCalled: HashSet<org.jetbrains.kotlin.name.CallableId>?,
        val outsideImportUses: KotlinUnusedImports.OutsideUsesBox?,
        val switches: Int,
    )

    private var inBlock: InBlock? = null

    /**
     * Fast path for edits strictly inside a single non-local block-bodied function: swaps only that function's FIR
     * body inside [lastOwn], re-resolves and re-checks that single function, remaps outside PSI, and merges tables.
     * Falls back (returning null) on any structural, out-of-block, or peer change.
     */
    @OptIn(org.jetbrains.kotlin.fir.declarations.ResolveStateAccess::class)
    private fun tryIncremental(target: Source, others: List<Source>, stop: () -> Boolean, started: Long): Resolved? {
        val prev = inBlock ?: return null
        if (prev.name != target.name || prev.text == target.text || (prev.own !== lastOwn && (prev.own.hasPeerBodies || lastOwn?.hasPeerBodies != true)) || prev.own.resolution.isInParts(prev.fir)) return null
        if (others.size != prev.others.size) return null
        for (i in others.indices) {
            val o = others[i]
            val k = prev.others[i]
            if (o.module?.name != k.first || o.name != k.second || o.text != k.third) return null
        }
        val edit = KotlinIncremental.findEdit(prev.text, prev.file, target.text) ?: return null
        val oldFirDecl = prev.firByKt[edit.oldDeclaration] ?: return null
        val ancestors = prev.ancestors[oldFirDecl] ?: return null
        val switched = prev.editedFunction != null && prev.editedFunction !== oldFirDecl
        if (switched && prev.switches >= MAX_INCREMENTAL_SWITCHES) return null
        if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")

        val newFile = parse(target.name, target.text)
        val newDecl = findEditedDeclaration(newFile, edit) ?: return null
        val newBody = bodyOf(newDecl, edit.isBlock) ?: return null
        if (newBody.textRange.startOffset != edit.oldBodyStart || newBody.textRange.endOffset != edit.newBodyEnd) return null

        val oldToNew = KotlinIncremental.mapOutsidePsi(prev.file, newFile, edit.oldBody, newBody) ?: return null
        if (oldToNew[edit.oldDeclaration] !== newDecl) return null

        val session = prev.own.session
        val scopeSession = prev.own.scope
        val provider = session.firProvider as FirProviderImpl
        val newFirDecl = KotlinIncremental.buildSingleFunction(session, provider.kotlinScopeProvider, newFile, ancestors, newDecl) ?: return null
        val newFirBlock = newFirDecl.body ?: return null
        val ancestorSet = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<org.jetbrains.kotlin.fir.declarations.FirDeclaration, Boolean>()).apply { addAll(ancestors) }
        if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")

        // Collect outside CallableIds before mutating oldFirDecl (reused across consecutive edits in the same function).
        val outsideCalled = if (prev.editedFunction === oldFirDecl && prev.outsideCalled != null) prev.outsideCalled
        else KotlinIncremental.collectCalledOutside(prev.fir, oldFirDecl.body)
        val outsideImportUses = if (prev.editedFunction === oldFirDecl && prev.outsideImportUses != null) prev.outsideImportUses
        else KotlinUnusedImports.OutsideUsesBox()

        val prepAt = System.nanoTime()
        try {
            KotlinIncremental.rebindReturns(newFirBlock, newFirDecl, oldFirDecl)
            if (lastOwn !== prev.own) {
                val freed = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<FirSession, Boolean>())
                lastOwn?.let { freed += it.session }
                while (lastMade.values.removeIf { it.use == Module.Use.DEPENDENT && it.over.any(freed::contains) && freed.add(it.session) }) Unit
                lastOwn = prev.own
            }
            prev.own.bodyMutated = true
            oldFirDecl.replaceBody(newFirBlock)
            oldFirDecl.replaceControlFlowGraphReference(null)
            oldFirDecl.resolveState = FirResolvePhase.ANNOTATION_ARGUMENTS.asResolveState()
            prev.own.resolution.resolveOne(prev.fir, ancestorSet, oldFirDecl)
        } catch (cancelled: java.util.concurrent.CancellationException) {
            inBlock = null
            lastOwn = null
            throw cancelled
        } catch (_: Throwable) {
            inBlock = null
            lastOwn = null
            return null
        }
        val resolvedAt = System.nanoTime()
        if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")

        val reporter = DiagnosticsCollectorImpl()
        try {
            runCheckersFor(session, scopeSession, prev.fir, ancestorSet, oldFirDecl, reporter)
        } catch (cancelled: java.util.concurrent.CancellationException) {
            inBlock = null
            lastOwn = null
            throw cancelled
        } catch (_: Throwable) {
            inBlock = null
            lastOwn = null
            return null
        }
        val checkedAt = System.nanoTime()

        // Update root/previous -> current PSI remap so symbol.source.psi resolves into newFile.
        val nextRemap = java.util.IdentityHashMap<PsiElement, PsiElement>(oldToNew.size + 64)
        val prevRemap = prev.rootToCurrent
        if (prevRemap == null) {
            nextRemap.putAll(oldToNew)
        } else {
            for ((k, v) in prevRemap) oldToNew[v]?.let { nextRemap[k] = it }
            if (switched) {
                for ((k, v) in oldToNew) nextRemap.putIfAbsent(k, v)
            }
        }
        val nextFirByKt = java.util.IdentityHashMap<PsiElement, org.jetbrains.kotlin.fir.declarations.FirFunction>(prev.firByKt.size)
        for ((k, v) in prev.firByKt) oldToNew[k]?.let { nextFirByKt[it] = v }

        val resolved = Resolved(newFile, session, prev.fir, prev.resolved.others, scopeSession, classpath)
        resolved.jdkNames = prev.resolved.jdkNames
        resolved.psiRemap = nextRemap
        prev.resolved.cachedHints?.let { prevHints ->
            resolved.incrementalHints = Resolved.IncrementalHints(prevHints, edit.oldBodyStart, edit.oldBodyEnd, newBody, edit.newBodyEnd - edit.oldBodyEnd)
        }
        prev.resolved.cachedBaseMarks?.let { prevMarks ->
            resolved.incrementalMarks = Resolved.IncrementalMarks(prevMarks, edit.oldBodyStart, edit.oldBodyEnd, newBody, edit.newBodyEnd - edit.oldBodyEnd)
        }
        resolved.incrementalImports = Resolved.IncrementalImports(outsideImportUses, newBody)
        KotlinIncremental.copyOutsideMaps(prev.resolved, resolved, oldToNew)
        indexElement(resolved, newFirBlock, emptySet())
        resolved.called.addAll(outsideCalled)
        KotlinIncremental.copyOutsideDiagnostics(prev.resolved.diagnostics, edit, resolved.diagnostics)

        val rootDeclPsi = (oldFirDecl.source as? KtPsiSourceElement)?.psi as? org.jetbrains.kotlin.psi.KtDeclaration
        val rootDeclRange = rootDeclPsi?.textRange
        val rootBodyEnd = rootDeclPsi?.let { bodyOf(it, edit.isBlock) }?.textRange?.endOffset ?: rootDeclRange?.endOffset ?: 0
        val tailAt = if (edit.isBlock) rootBodyEnd - 1 else rootBodyEnd
        val headerShift = if (rootDeclRange != null) newDecl.textRange.startOffset - rootDeclRange.startOffset else 0
        val tailShift = if (rootDeclRange != null) newDecl.textRange.endOffset - rootDeclRange.endOffset else 0
        for (diagnostic in reporter.diagnostics) {
            val at = diagnostic as? KtDiagnosticWithSource ?: continue
            val psiFile = at.psiFile
            val ranges = when {
                psiFile === newFile -> at.textRanges
                psiFile === prev.rootFile -> {
                    val rawPsi = (at.element as? KtPsiSourceElement)?.psi
                    val mapped = rawPsi?.let(nextRemap::get)
                    if (mapped != null && mapped.containingFile === newFile && at.textRanges.size == 1 && at.textRanges[0] == rawPsi.textRange) {
                        listOf(mapped.textRange)
                    } else if (rootDeclRange != null) {
                        at.textRanges.map { r ->
                            val s = if (r.startOffset >= tailAt) r.startOffset + tailShift else r.startOffset + headerShift
                            val e = if (r.endOffset >= tailAt) r.endOffset + tailShift else r.endOffset + headerShift
                            org.jetbrains.kotlin.com.intellij.openapi.util.TextRange(s, maxOf(s, e))
                        }
                    } else continue
                }
                else -> continue
            }
            val message = runCatching { diagnostic.renderMessage() }.getOrDefault(diagnostic.factoryName)
            resolved.diagnostics += Diagnostic(diagnostic.factoryName, diagnostic.severity, ranges, message)
        }

        // Keep parsedLast fresh for target so usageCounts / parsed(source) sees newFile.
        parsedLast[Parsed(null, target.name, target.text, whole = true)] = newFile
        inBlock = InBlock(
            target.name, target.text, newFile, prev.rootFile, prev.own, prev.fir, prev.others, resolved,
            nextFirByKt, prev.ancestors, nextRemap, oldFirDecl, outsideCalled, outsideImportUses, if (switched) prev.switches + 1 else prev.switches,
        )
        incrementalHits++
        timings = Timings((prepAt - started) / 1e6, (resolvedAt - prepAt) / 1e6, (checkedAt - resolvedAt) / 1e6, (System.nanoTime() - checkedAt) / 1e6)
        return resolved
    }

    private fun findEditedDeclaration(newFile: KtFile, edit: KotlinIncremental.Edit): org.jetbrains.kotlin.psi.KtDeclaration? =
        if (edit.isAccessor) {
            org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil.findElementOfClassAtOffset(newFile, edit.oldDeclStart, org.jetbrains.kotlin.psi.KtPropertyAccessor::class.java, true)
                ?.takeIf { it.textRange.startOffset == edit.oldDeclStart && it.isGetter == edit.isGetter && it.hasBlockBody() == edit.isBlock }
        } else {
            org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil.findElementOfClassAtOffset(newFile, edit.oldDeclStart, org.jetbrains.kotlin.psi.KtNamedFunction::class.java, true)
                ?.takeIf { it.textRange.startOffset == edit.oldDeclStart && it.hasBlockBody() == edit.isBlock && (edit.isBlock || it.hasDeclaredReturnType()) }
        }

    private fun bodyOf(decl: org.jetbrains.kotlin.psi.KtDeclaration, isBlock: Boolean): org.jetbrains.kotlin.psi.KtExpression? = when (decl) {
        is org.jetbrains.kotlin.psi.KtNamedFunction -> if (isBlock) decl.bodyBlockExpression else decl.bodyExpression
        is org.jetbrains.kotlin.psi.KtPropertyAccessor -> if (isBlock) decl.bodyBlockExpression else decl.bodyExpression
        else -> null
    }

    private fun sameNonDependentOthers(prevOthers: List<Triple<String?, String, String>>, sources: List<Source>, startIndex: Int = 0): Boolean {
        var kIndex = 0
        for (i in startIndex until sources.size) {
            val o = sources[i]
            if (o.module?.use == Module.Use.DEPENDENT) continue
            if (kIndex >= prevOthers.size) return false
            val k = prevOthers[kIndex++]
            if (o.module?.name != k.first || o.name != k.second || o.text != k.third) return false
        }
        return kIndex == prevOthers.size
    }

    /**
     * Returns the already-resolved [Resolved] for [target] against the non-dependent [others] from [inBlock] if warm
     * and up to date, without re-parsing or mutating [lastOwn]; null otherwise. Used by `usageCounts` to count in-file
     * uses in milliseconds while keeping [inBlock] warm across in-block edits.
     */
    @Synchronized
    internal fun cachedResolved(target: Source, others: List<Source>): Resolved? {
        val prev = inBlock ?: return null
        if (prev.name != target.name || prev.text != target.text || (prev.own !== lastOwn && (prev.own.hasPeerBodies || lastOwn?.hasPeerBodies != true)) || prev.own.resolution.isInParts(prev.fir)) return null
        return if (sameNonDependentOthers(prev.others, others)) prev.resolved else null
    }

    /**
     * Fast path for passing analyses (completion with placeholder, parameter info) whose diff from [inBlock] lies
     * strictly inside a single non-local function body (or matches [inBlock]'s text verbatim): resolves only that
     * function without running checkers, builds a fresh [Resolved], and immediately restores the FIR body so [inBlock]
     * stays clean for subsequent edits and completions.
     */
    @OptIn(org.jetbrains.kotlin.fir.declarations.ResolveStateAccess::class)
    private fun tryIncrementalPassing(target: Source, others: List<Source>, stop: () -> Boolean, started: Long): Resolved? {
        val prev = inBlock ?: return null
        if (prev.name != target.name || (prev.own !== lastOwn && (prev.own.hasPeerBodies || lastOwn?.hasPeerBodies != true)) || prev.own.resolution.isInParts(prev.fir)) return null
        if (others.size != prev.others.size) return null
        for (i in others.indices) {
            val o = others[i]
            val k = prev.others[i]
            if (o.module?.name != k.first || o.name != k.second || o.text != k.third) return null
        }
        if (prev.text == target.text) {
            incrementalPassingHits++
            timings = Timings(0.0, (System.nanoTime() - started) / 1e6, 0.0, 0.0)
            return prev.resolved
        }
        val edit = KotlinIncremental.findEdit(prev.text, prev.file, target.text) ?: return null
        val oldFirDecl = prev.firByKt[edit.oldDeclaration] ?: return null
        val ancestors = prev.ancestors[oldFirDecl] ?: return null
        if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")

        val newFile = parse(target.name, target.text)
        val newDecl = findEditedDeclaration(newFile, edit) ?: return null
        val newBody = bodyOf(newDecl, edit.isBlock) ?: return null
        if (newBody.textRange.startOffset != edit.oldBodyStart || newBody.textRange.endOffset != edit.newBodyEnd) return null

        val oldToNew = KotlinIncremental.mapOutsidePsi(prev.file, newFile, edit.oldBody, newBody) ?: return null
        if (oldToNew[edit.oldDeclaration] !== newDecl) return null

        val session = prev.own.session
        val scopeSession = prev.own.scope
        val provider = session.firProvider as FirProviderImpl
        val newFirDecl = KotlinIncremental.buildSingleFunction(session, provider.kotlinScopeProvider, newFile, ancestors, newDecl) ?: return null
        val newFirBlock = newFirDecl.body ?: return null
        val ancestorSet = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<org.jetbrains.kotlin.fir.declarations.FirDeclaration, Boolean>()).apply { addAll(ancestors) }
        if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")

        val savedBody = oldFirDecl.body
        val savedCfg = oldFirDecl.controlFlowGraphReference
        val savedState = oldFirDecl.resolveState
        val prepAt = System.nanoTime()
        var mutated = false
        var failed = false
        val resolved = try {
            KotlinIncremental.rebindReturns(newFirBlock, newFirDecl, oldFirDecl)
            mutated = true
            oldFirDecl.replaceBody(newFirBlock)
            oldFirDecl.replaceControlFlowGraphReference(null)
            oldFirDecl.resolveState = FirResolvePhase.ANNOTATION_ARGUMENTS.asResolveState()
            prev.own.resolution.resolveOne(prev.fir, ancestorSet, oldFirDecl)

            val nextRemap = java.util.IdentityHashMap<PsiElement, PsiElement>(oldToNew.size + 64)
            val prevRemap = prev.rootToCurrent
            if (prevRemap == null) {
                nextRemap.putAll(oldToNew)
            } else {
                for ((k, v) in prevRemap) oldToNew[v]?.let { nextRemap[k] = it }
                if (prev.editedFunction != null && prev.editedFunction !== oldFirDecl) {
                    for ((k, v) in oldToNew) nextRemap.putIfAbsent(k, v)
                }
            }
            Resolved(newFile, session, prev.fir, prev.resolved.others, scopeSession, classpath).also { out ->
                out.jdkNames = prev.resolved.jdkNames
                out.psiRemap = nextRemap
                KotlinIncremental.copyOutsideMaps(prev.resolved, out, oldToNew)
                indexElement(out, newFirBlock, emptySet())
            }
        } catch (cancelled: java.util.concurrent.CancellationException) {
            failed = true
            inBlock = null
            lastOwn = null
            throw cancelled
        } catch (_: Throwable) {
            failed = true
            inBlock = null
            lastOwn = null
            null
        } finally {
            if (mutated && !failed) {
                oldFirDecl.replaceBody(savedBody)
                oldFirDecl.replaceControlFlowGraphReference(savedCfg)
                oldFirDecl.resolveState = savedState
            }
        } ?: return null

        val resolvedAt = System.nanoTime()
        incrementalPassingHits++
        timings = Timings((prepAt - started) / 1e6, (resolvedAt - prepAt) / 1e6, 0.0, 0.0)
        return resolved
    }

    /**
     * A module as it was made: of [texts] (each source's name and text), parsed as [files] ([whole], or its declarations) and built as [fir], over the
     * sessions [over] (its dependencies', friends' and the modules' it depends on), its declarations resolved, and its
     * bodies as they are asked for ([resolution]). Made again only where one of those changes, so what an analysis
     * resolved is there for the next: the modules the analysed one uses are not made on every keystroke, nor is its own
     * for another of its files, or to count the uses of what one declares.
     */
    private class Made(
        val use: Module.Use?, val whole: Boolean, val texts: List<Pair<String, String>>, val over: List<FirSession>,
        val files: List<KtFile>, val fir: List<FirFile>, val session: FirSession, val scope: ScopeSession, val resolution: KotlinLazyResolution,
        val plugins: Plugins?, val hasPeerBodies: Boolean = whole,
    ) {
        /** True once an in-block edit mutated a function body in [fir]; full-module/usage callers rebuild fresh. */
        var bodyMutated: Boolean = false

        fun firOf(file: KtFile): FirFile = fir[files.indexOfFirst { it === file }]

        /** Whether a file of it was resolved in parts ([KotlinLazyResolution.isInParts]). */
        fun isInParts(): Boolean = fir.any(resolution::isInParts)
    }

    /** The analysed module as last made ([ownModule]). */
    private var lastOwn: Made? = null

    /**
     * The modules last made, by name, one each: those of the last analysis that had any. A module is freed before
     * another is made in its place: an analysis holds no more modules than it uses.
     */
    private val lastMade = HashMap<String, Made>()

    /**
     * Frees the modules kept ([lastMade], [lastOwn]) and the used ones' trees last parsed ([parsedLast]), hundreds of
     * megabytes for a source set using many projects: the next analysis makes those it uses again. The analysed module's
     * own trees are kept, but where [own], for a module that is not analysed again.
     */
    @Synchronized
    fun releaseModules(own: Boolean = false) {
        lastOwn = null
        inBlock = null
        lastMade.clear()
        parsedLast.keys.removeIf { own || it.module != null }
    }

    /** Frees the modules made to find the analysed one's uses ([Module.Use.DEPENDENT]) and their trees: as many as use it, so often most of a project. */
    @Synchronized
    fun releaseDependents() {
        lastMade.values.removeIf { it.use == Module.Use.DEPENDENT }
        parsedLast.keys.removeIf { it.module in dependents }
        dependents = emptySet()
    }

    /**
     * Whether [failure], which an analysis ended with, came of one of its compiler plugins, now left out
     * ([CompilerPlugins.leaveOutFailed]): the code is then analysed again, by an analysis made without it.
     */
    internal fun leaveOutFailed(failure: Throwable): Boolean =
        failure !is java.util.concurrent.CancellationException && CompilerPlugins.leaveOutFailed(failure, listOf(compilerPlugins) + otherRegistrars.keys)

    /** What [analyse] gives; where the compiler fails on some code, what it left half resolved is not kept for the next analysis. */
    private inline fun <T> releasedOnFailure(analyse: () -> T): T = try {
        analyse()
    } catch (stopped: java.util.concurrent.CancellationException) {
        throw stopped
    } catch (failure: Exception) {
        releaseModules()
        throw failure
    }

    /** The modules the analysed one compiles against, as made: those it uses as each [Module.Use] says, each file's by its tree. */
    private class Sessions(val used: Map<Module.Use, List<FirSession>>, val ofFile: java.util.IdentityHashMap<KtFile, Made>, val made: java.util.IdentityHashMap<Module, FirSession>)

    /**
     * The other modules [sources] (parsed as [parsed]) are code of, made, a module after those it depends on, as their
     * classes are before the module that compiles against them is: their declarations resolved. A module made as before,
     * of the same sources over the same sessions, is the one kept ([lastMade]), its files in [parsed]; one of [whole]
     * is made with all its code, and serves the analyses that need its declarations alone too. Those that use the analysed
     * module ([Module.Use.DEPENDENT]) are left out, and made after it: given [over], the sessions made before and
     * the analysed module's, those [asked] for, with what they are compiled against.
     */
    private fun moduleSessions(sources: List<Source>, parsed: MutableList<KtFile>, whole: Set<Module>, stop: () -> Boolean = { false }, over: Pair<Sessions, FirSession>? = null, asked: (Module) -> Boolean = { true }): Sessions =
        moduleSessions(sources, parsed, BooleanArray(sources.size) { i -> sources[i].module?.let { it in whole } == true }, stop, over, asked)

    private fun moduleSessions(sources: List<Source>, parsed: MutableList<KtFile>, wholeFiles: BooleanArray, stop: () -> Boolean = { false }, over: Pair<Sessions, FirSession>? = null, asked: (Module) -> Boolean = { true }): Sessions {
        val byModule = java.util.IdentityHashMap<Module, MutableList<Int>>()
        for (i in sources.indices) sources[i].module?.let { byModule.getOrPut(it) { ArrayList() } += i }
        val made = java.util.IdentityHashMap<Module, FirSession>()
        val ofFile = java.util.IdentityHashMap<KtFile, Made>(parsed.size)
        if (over != null) {
            made.putAll(over.first.made)
            made[Module.OWN] = over.second
            ofFile.putAll(over.first.ofFile)
        }
        val wanted = byModule.keys.filter { (it.use == Module.Use.DEPENDENT) == (over != null) && asked(it) }
        val making = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Module, Boolean>())
        fun make(module: Module): FirSession {
            made[module]?.let { return it }
            check(making.add(module)) { "${module.name} depends on itself" }
            // What it refers to that holds no code is passed over: what that depends on stands in its place.
            fun present(of: Module, seen: MutableSet<Module>): List<Module> = when {
                !seen.add(of) -> emptyList()
                of === Module.OWN -> listOf(of)
                of in byModule -> listOf(of)
                else -> (of.dependsOn + of.dependencies).flatMap { present(it, seen) }
            }
            fun withDependsOn(of: Module): List<Module> = listOf(of) + of.dependsOn.flatMap(::withDependsOn)
            fun sessions(of: List<Module>) = of.flatMap { present(it, java.util.Collections.newSetFromMap(java.util.IdentityHashMap())) }.distinct().map(::make)
            // With the source sets those depend on, whose code is part of what they give their users.
            val dependencies = sessions(module.dependencies.flatMap(::withDependsOn))
            val friends = sessions(module.friends.flatMap(::withDependsOn))
            val dependsOn = sessions(module.dependsOn)
            val own = byModule.getValue(module)
            val texts = own.map { sources[it].name to sources[it].text }
            val over = dependencies + friends + dependsOn
            val built = lastMade[module.name]?.takeIf { kept ->
                kept.use == module.use && kept.plugins == module.compilerPlugins && kept.texts == texts && kept.over.size == over.size &&
                    kept.over.indices.all { kept.over[it] === over[it] } &&
                    own.indices.all { j -> !wholeFiles[own[j]] || kept.files[j].getUserData(FULL_SOURCE_TEXT) == null }
            } ?: run {
                lastMade.remove(module.name)
                val session = sourceSession(dependencies, Name.special("<${module.name} of $MODULE>"), friends, dependsOn, extensionRegistrars = registrarsOf(module))
                val files = own.map(parsed::get)
                made(module.use, own.all { wholeFiles[it] }, texts, over, files, session, stop, module.compilerPlugins).also { lastMade[module.name] = it }
            }
            for ((j, i) in own.withIndex()) {
                parsed[i] = built.files[j]
                ofFile[built.files[j]] = built
            }
            made[module] = built.session
            return built.session
        }
        // In the order first met, so what is made is made the same way each time.
        if (byModule.isNotEmpty()) byModule.keys.mapTo(HashSet()) { it.name }.let { names -> lastMade.entries.removeIf { it.key !in names && (over != null || it.value.use != Module.Use.DEPENDENT) } }
        for (module in wanted.sortedBy { byModule.getValue(it).first() }) make(module)
        // A module before those it depends on: where a module gives the `actual` of an `expect` another declares, the
        // `actual` is what its users resolve to, as the compiler reads the platform module's classes.
        // Through every level (`linuxMain`, then `nativeMain`, then `commonMain`): how many modules stand between it and
        // the furthest one that depends on it.
        val depth = java.util.IdentityHashMap<Module, Int>()
        fun below(module: Module, at: Int) { for (it in module.dependsOn) if ((depth[it] ?: 0) < at) { depth[it] = at; below(it, at + 1) } }
        wanted.forEach { below(it, 1) }
        fun used(use: Module.Use) = wanted.filter { it.use == use && it.seen }.sortedWith(compareBy({ depth[it] ?: 0 }, { byModule.getValue(it).first() })).map(made::getValue)
        return Sessions(Module.Use.entries.associateWith(::used), ofFile, made)
    }

    private fun diagnosticComponents(session: FirSession, pending: org.jetbrains.kotlin.diagnostics.PendingDiagnosticReporter): DiagnosticCollectorComponents {
        val header = session.languageVersionSettings.getFlag(AnalysisFlags.headerMode)
        val components = ArrayList<AbstractDiagnosticCollectorComponent>(if (header) 6 else 10)
        components += DeclarationCheckersDiagnosticComponent(session, pending, MppCheckerKind.Common)
        components += ExpressionCheckersDiagnosticComponent(session, pending, MppCheckerKind.Common)
        components += TypeCheckersDiagnosticComponent(session, pending, MppCheckerKind.Common)
        components += ControlFlowAnalysisDiagnosticComponent(session, pending, MppCheckerKind.Common)
        components += ErrorNodeDiagnosticCollectorComponent(session, pending)
        components += LanguageVersionSettingsDiagnosticComponent(session, pending)
        if (!header) {
            components += DeclarationCheckersDiagnosticComponent(session, pending, MppCheckerKind.Platform)
            components += ExpressionCheckersDiagnosticComponent(session, pending, MppCheckerKind.Platform)
            components += TypeCheckersDiagnosticComponent(session, pending, MppCheckerKind.Platform)
            components += ControlFlowAnalysisDiagnosticComponent(session, pending, MppCheckerKind.Platform)
        }
        return DiagnosticCollectorComponents(components.toTypedArray(), ReportCommitterDiagnosticComponent(session, pending))
    }

    /**
     * Runs the common and platform diagnostic checkers over [fir] in a single tree pass: same components as
     * `runCheckers(Common)` followed by `runPlatformCheckers`, without walking [fir] and building contexts twice.
     */
    private fun runAllCheckers(session: FirSession, scopeSession: ScopeSession, fir: FirFile, reporter: DiagnosticsCollectorImpl) {
        val collector = CliDiagnosticsCollector(session, scopeSession) { pending -> diagnosticComponents(session, pending) }
        val pending = PendingDiagnosticsReporterImpl(reporter)
        withFileAnalysisExceptionWrapping(fir) { collector.collectDiagnostics(fir, pending) }
        collector.collectDiagnosticsInSettings(pending)
    }

    /** Runs the full diagnostic checker set over only [target] within its enclosing [ancestors] in [fir]. */
    private fun runCheckersFor(
        session: FirSession, scopeSession: ScopeSession, fir: FirFile,
        ancestors: Set<org.jetbrains.kotlin.fir.declarations.FirDeclaration>, target: org.jetbrains.kotlin.fir.declarations.FirFunction, reporter: DiagnosticsCollectorImpl,
    ) {
        val collector = object : AbstractDiagnosticCollector(session, scopeSession, { pending -> diagnosticComponents(session, pending) }) {
            override fun createVisitor(components: DiagnosticCollectorComponents): CheckerRunningDiagnosticCollectorVisitor =
                object : CheckerRunningDiagnosticCollectorVisitor(MutableCheckerContext(this, ReturnTypeCalculatorForFullBodyResolve.Default), components) {
                    private var inside = 0

                    override fun shouldVisitDeclaration(declaration: org.jetbrains.kotlin.fir.declarations.FirDeclaration): Boolean =
                        inside > 0 || declaration === target || declaration in ancestors

                    override fun visitNamedFunction(namedFunction: FirNamedFunction, data: Nothing?) {
                        val entering = namedFunction === target
                        if (entering) inside++
                        try {
                            super.visitNamedFunction(namedFunction, data)
                        } finally {
                            if (entering) inside--
                        }
                    }

                    override fun visitPropertyAccessor(propertyAccessor: org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor, data: Nothing?) {
                        val entering = propertyAccessor === target
                        if (entering) inside++
                        try {
                            super.visitPropertyAccessor(propertyAccessor, data)
                        } finally {
                            if (entering) inside--
                        }
                    }

                    override fun checkElement(element: FirElement) {
                        if (inside > 0) super.checkElement(element)
                    }
                }
        }
        val pending = PendingDiagnosticsReporterImpl(reporter)
        withFileAnalysisExceptionWrapping(fir) { collector.collectDiagnostics(fir, pending) }
    }

    /**
     * The analysed module, of those of [sources] (parsed as [parsed]) that are its own, over [sessions]: the one last
     * made where it is of the same files over the same modules, whichever of them is analysed; else made, and kept where
     * [keep]. The first file's declarations stand before others' of the same name and kind, as in a directory of loose
     * files that belong to no one program: where it has such, a module made for another file is not its.
     */
    private fun ownModule(
        sources: List<Source>, parsed: List<KtFile>, sessions: Sessions, ownWhole: Boolean = true, peerBodies: Boolean = ownWhole, keep: Boolean, stop: () -> Boolean,
    ): Made {
        val ownTexts = ArrayList<Pair<String, String>>()
        val files = ArrayList<KtFile>()
        for (i in sources.indices) {
            if (!sources[i].dependency) {
                ownTexts += sources[i].name to sources[i].text
                files += parsed[i]
            }
        }
        val used = sessions.used
        val over = Module.Use.entries.flatMap(used::getValue)
        lastOwn?.takeIf { kept ->
            val trees = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<KtFile, Boolean>()).apply { addAll(kept.files) }
            !kept.bodyMutated &&
                files.size == kept.files.size && files.all { it in trees } && kept.over.size == over.size && over.indices.all { kept.over[it] === over[it] } &&
                (files.isEmpty() || kept.files.first() === files.first() || !declaredTwice(files.first(), files))
        }?.let { return it }
        // Freed before another is made in its place, with the modules made over it.
        if (keep) {
            val keepInBlock = inBlock?.let { kept ->
                !kept.own.bodyMutated && !kept.own.hasPeerBodies && peerBodies &&
                    sources.isNotEmpty() && kept.name == sources[0].name && kept.text == sources[0].text &&
                    kept.own.over.size == over.size && over.indices.all { kept.own.over[it] === over[it] } &&
                    sameNonDependentOthers(kept.others, sources, startIndex = 1)
            } == true
            val freed = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<FirSession, Boolean>())
            lastOwn?.let { freed += it.session }
            while (lastMade.values.removeIf { it.use == Module.Use.DEPENDENT && it.over.any(freed::contains) && freed.add(it.session) }) Unit
            lastOwn = null
            if (!keepInBlock) inBlock = null
        }
        val session = sourceSession(
            used.getValue(Module.Use.DEPENDENCY), rootName, used.getValue(Module.Use.FRIEND), used.getValue(Module.Use.DEPENDS_ON), moduleLibraries,
        )
        return made(null, ownWhole, ownTexts, over, files, session, stop, hasPeerBodies = peerBodies).also { if (keep) lastOwn = it }
    }

    /** Whether another of [files] declares what [file] does at its top level: a class of the same name, or a function or property that would be called the same. */
    private fun declaredTwice(file: KtFile, files: List<KtFile>): Boolean {
        fun declared(of: KtFile): List<String> = of.declarations.mapNotNull { declaration ->
            when (declaration) {
                is org.jetbrains.kotlin.psi.KtClassLikeDeclaration -> declaration.name
                is org.jetbrains.kotlin.psi.KtCallableDeclaration -> if (declaration.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.PRIVATE_KEYWORD)) null else {
                    val parameters = if (declaration is org.jetbrains.kotlin.psi.KtNamedFunction) declaration.valueParameters.joinToString(prefix = "(") { it.typeReference?.text.orEmpty() } else ""
                    "${declaration.receiverTypeReference?.text.orEmpty()}.${declaration.name}$parameters"
                }
                else -> null
            }
        }
        val own = declared(file).toSet()
        return own.isNotEmpty() && files.any { it !== file && it.packageFqName == file.packageFqName && declared(it).any(own::contains) }
    }

    /** The module of [files] in [session], over the sessions [over]: its trees built, its declarations resolved. */
    private fun made(
        use: Module.Use?, whole: Boolean, texts: List<Pair<String, String>>, over: List<FirSession>, files: List<KtFile>, session: FirSession,
        stop: () -> Boolean, plugins: Plugins? = null, hasPeerBodies: Boolean = whole,
    ): Made {
        KotlinFailures.of(session)
        val fir = buildFir(session, files, stop)
        val (scope, resolution) = resolveDeclarations(session, fir, stop)
        return Made(use, whole, texts, over, files, fir, session, scope, resolution, plugins, hasPeerBodies)
    }

    /**
     * [files]' trees, built side by side ([treeBuilders]) and recorded in [session] in their order, as
     * `buildFirFromKtFiles` builds and records them one by one: a file's tree is built from its text alone, which is a third
     * of a module's first analysis. [stop], asked on this thread before each is recorded, ends it with a [java.util.concurrent.CancellationException].
     */
    private fun buildFir(session: FirSession, files: List<KtFile>, stop: () -> Boolean): List<FirFile> {
        val provider = session.firProvider as FirProviderImpl
        if (files.size <= 1) {
            if (files.isEmpty()) return emptyList()
            if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")
            return listOf(PsiRawFirBuilder(session, provider.kotlinScopeProvider).buildFirFile(files[0]).also(provider::recordFile))
        }
        val ended = java.util.concurrent.atomic.AtomicBoolean()
        val building = files.map { file ->
            java.util.concurrent.CompletableFuture.supplyAsync({
                if (ended.get()) throw java.util.concurrent.CancellationException("the analysis was stopped")
                PsiRawFirBuilder(session, provider.kotlinScopeProvider).buildFirFile(file)
            }, treeBuilders)
        }
        try {
            return building.map { each ->
                if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")
                each.join().also(provider::recordFile)
            }
        } catch (failed: java.util.concurrent.CompletionException) {
            throw failed.cause ?: failed
        } finally {
            // None is left reading the trees, whose environment may be freed once this returns.
            ended.set(true)
            for (each in building) runCatching { each.join() }
        }
    }

    /**
     * Resolves the declarations of [firFiles] through FirTotalResolveProcessor's phases before the bodies'; the types they
     * leave out and their bodies are resolved as they are asked for, by the [KotlinLazyResolution] given. [stop] is asked
     * before each file a phase resolves, and where it says so the resolving ends with a [java.util.concurrent.CancellationException].
     */
    private fun resolveDeclarations(session: FirSession, firFiles: List<FirFile>, stop: () -> Boolean = { false }): Pair<ScopeSession, KotlinLazyResolution> {
        val scopeSession = ScopeSession()
        val phases = PROCESSABLE_PHASES
        val processors = createAllCompilerResolveProcessors(session, scopeSession)
        check(phases.size == processors.size) { "${processors.size} resolve processors for ${phases.size} phases" }
        fun check() { if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped") }
        var resolution: KotlinLazyResolution? = null
        for ((phase, processor) in phases.zip(processors)) {
            if (phase == FirResolvePhase.BODY_RESOLVE) break
            if (phase == FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE) {
                val lazily = KotlinLazyResolution.of(session, scopeSession).also { resolution = it }
                for (file in firFiles) { check(); lazily.constants(file) }
                continue
            }
            processor.beforePhase()
            try {
                when (processor) {
                    is FirTransformerBasedResolveProcessor -> for (file in firFiles) { check(); processor.processFile(file) }
                    is FirGlobalResolveProcessor -> { check(); processor.process(firFiles) }
                }
            } finally {
                processor.afterPhase()
            }
        }
        return scopeSession to resolution!!
    }

    /**
     * Resolves every one of [sources] in full, in one session, so a symbol is the same object in each file's analysis,
     * as finding a declaration's uses across the module needs; no checks run. Each file's analysis, in [sources]' order.
     * Only the files [bodies] names (by their index in [sources]) have their bodies resolved, every file's declarations
     * resolved as they must be for those; [stop], asked before each file of each phase, ends the analysis with a
     * [java.util.concurrent.CancellationException], as when what it was for has changed.
     */
    @Synchronized
    fun analyseModule(sources: List<Source>, bodies: (Int) -> Boolean = { true }, stop: () -> Boolean = { false }): List<Resolved> {
        val whole = wholeModules(sources, bodies)
        val wholeFiles = BooleanArray(sources.size) { i -> sources[i].module.let { if (it == null) (i == 0 || bodies(i)) else it in whole } }
        val reused = matchLastOwn(sources, wholeFiles)
        if (reused != null) for ((i, kt) in reused) wholeFiles[i] = kt.getUserData(FULL_SOURCE_TEXT) == null
        val files = parsedAll(sources, wholeFiles)
        if (reused != null) for ((i, kt) in reused) files[i] = kt
        val before = moduleSessions(sources, files, whole, stop)
        val ownAllWhole = sources.indices.all { i -> sources[i].module != null || wholeFiles[i] }
        val ownPeerBodies = sources.indices.any { i -> i > 0 && sources[i].module == null && wholeFiles[i] }
        val own = ownModule(sources, files, before, ownWhole = ownAllWhole, peerBodies = ownPeerBodies, keep = true, stop = stop)
        for (file in own.files) before.ofFile[file] = own
        val sessions = if (sources.none { it.module?.use == Module.Use.DEPENDENT }) before else moduleSessions(sources, files, whole, stop, before to own.session)
        return files.mapIndexed { i, file ->
            val made = sessions.ofFile.getValue(file)
            val fir = made.firOf(file)
            if (bodies(i)) {
                if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")
                made.resolution.resolveBodies(fir)
            }
            Resolved(file, made.session, fir, if (i == 0) files - file else emptyList(), made.scope, classpath).also { index(it, made.resolution) }
        }
    }

    /** Makes ready the module of [sources], its declarations resolved, for the analyses of its files that follow. */
    @Synchronized
    internal fun declare(sources: List<Source>, stop: () -> Boolean = { false }) {
        val whole = wholeModules(sources) { false }
        val files = parsedAll(sources, whole, ownWhole = false)
        ownModule(sources, files, moduleSessions(sources, files, whole, stop), ownWhole = false, keep = true, stop = stop)
    }

    /**
     * Resolves [sources] as [analyseModule], but only the bodies that may use what [mentions] says, of the sources
     * [within] says (by their index); of the first, all where [at] is null (none where it is not [within]), else the one
     * that offset is in besides. A source left out, or that mentions none, is null; the first never is. [next] says the
     * sources whose bodies the analysis after this one asks for, so the modules of those are made once for both.
     */
    @Synchronized
    internal fun analyseMentions(
        sources: List<Source>, mentions: KotlinMentions?, at: Int? = null, within: (Int) -> Boolean, next: (Int) -> Boolean = within, stop: () -> Boolean = { false },
    ): List<Resolved?> = releasedOnFailure {
        val whole = wholeModules(sources, next)
        val allOwnRequested = mentions == null && sources.indices.any { it > 0 && sources[it].module == null && (within(it) || next(it)) }
        val wholeFiles = BooleanArray(sources.size) { i ->
            val module = sources[i].module
            when {
                module == null -> i == 0 || allOwnRequested
                module.use == Module.Use.DEPENDENT -> mentions == null
                else -> module in whole
            }
        }
        val reusedBefore = if (mentions == null) matchLastOwn(sources, wholeFiles) else null
        if (reusedBefore != null) for ((i, kt) in reusedBefore) wholeFiles[i] = kt.getUserData(FULL_SOURCE_TEXT) == null
        val files = parsedAll(sources, wholeFiles)
        if (reusedBefore != null) for ((i, kt) in reusedBefore) files[i] = kt
        val using = mentions?.let { namesRead(files); if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped"); it.within(files, others = hasJava) }
        val mentionFiles = files.toList()
        // Of the modules that can use this one, those whose code asked for may: no other gives a use, but as what those are over.
        val may = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Module, Boolean>())
        val matched = BooleanArray(sources.size)
        val upgrade = ArrayList<Int>()
        if (using != null) for (i in 1 until sources.size) {
            if (!within(i)) continue
            if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")
            val module = sources[i].module
            val inFile = using.inFile(mentionFiles[i], seesInternals(module))
            matched[i] = inFile
            if (inFile) {
                if (module != null && module.use == Module.Use.DEPENDENT) may += module
                if (!wholeFiles[i]) {
                    wholeFiles[i] = true
                    upgrade += i
                }
            }
        }
        // If lastOwn already holds every matched peer file parsed whole, reuse it directly and skip upgrading own files.
        val reusedAfter = if (mentions != null) matchLastOwn(sources, wholeFiles) else null
        if (reusedAfter != null) {
            for ((i, kt) in reusedAfter) {
                files[i] = kt
                wholeFiles[i] = kt.getUserData(FULL_SOURCE_TEXT) == null
            }
            upgrade.removeAll { sources[it].module == null }
        }
        // Parse full bodies only for files that actually matched mentions (both own peers and dependent modules).
        if (upgrade.isNotEmpty()) {
            val upgraded = if (upgrade.size > 1) upgrade.associateWith { idx ->
                val src = sources[idx]
                val key = Parsed(src.module?.name, src.name, src.text, whole = true)
                parsedLast[key]?.let { java.util.concurrent.CompletableFuture.completedFuture(it) }
                    ?: java.util.concurrent.CompletableFuture.supplyAsync({ parse(src.name, src.text) }, treeBuilders)
            } else emptyMap()
            for (each in upgraded.values) runCatching { each.join() }
            for (idx in upgrade) {
                val src = sources[idx]
                val key = Parsed(src.module?.name, src.name, src.text, whole = true)
                val tree = upgraded[idx]?.join() ?: parsedLast[key] ?: parse(src.name, src.text)
                parsedLast[key] = tree
                files[idx] = tree
            }
        }
        val before = moduleSessions(sources, files, wholeFiles, stop)
        val ownAllWhole = sources.indices.all { i -> sources[i].module != null || wholeFiles[i] }
        val ownPeerBodies = sources.indices.any { i -> i > 0 && sources[i].module == null && wholeFiles[i] }
        val own = ownModule(sources, files, before, ownWhole = ownAllWhole, peerBodies = ownPeerBodies, keep = true, stop = stop)
        for (file in own.files) before.ofFile[file] = own
        val sessions = if (may.isEmpty()) before else moduleSessions(sources, files, wholeFiles, stop, before to own.session, may::contains)
        files.mapIndexed { i, file ->
            if (i != 0 && (using == null || !matched[i])) return@mapIndexed null
            if (stop()) throw java.util.concurrent.CancellationException("the analysis was stopped")
            val made = sessions.ofFile[file] ?: return@mapIndexed null
            val fir = made.firOf(file)
            if (i == 0 && at == null) {
                if (within(0)) made.resolution.resolveBodies(fir)
            } else {
                val internals = seesInternals(sources[i].module)
                val mentionFile = mentionFiles[i]
                val any = made.resolution.resolveBodiesOf(fir, stop) { member ->
                    val range = member.source?.let { org.jetbrains.kotlin.com.intellij.openapi.util.TextRange(it.startOffset, it.endOffset) }
                    range != null && (i == 0 && at!! in range.startOffset..range.endOffset || using?.inMember(mentionFile, range, internals) == true)
                }
                if (!any && i != 0 && !using!!.betweenMembers(mentionFile, internals)) return@mapIndexed null
            }
            Resolved(file, made.session, fir, if (i == 0) files - file else emptyList(), made.scope, classpath).also { index(it, made.resolution) }
        }
    }

    /** Whether the code of [module] (null, the analysed one) sees the analysed module's `internal` declarations: one compiled over it, or its friend, as its tests are. */
    private fun seesInternals(module: Module?): Boolean {
        fun over(of: Module): Boolean = of === Module.OWN || of.dependsOn.any(::over)
        return module == null || over(module) || module.friends.any(::over) || module.dependsOn.any(::seesInternals)
    }

    /** Reads the names in [files] side by side ([treeBuilders]), before they are looked through. */
    private fun namesRead(files: List<KtFile>) {
        val reading = files.map { file -> java.util.concurrent.CompletableFuture.runAsync({ KotlinMentions.read(file) }, treeBuilders) }
        // None is left reading the trees, whose environment may be freed once this returns.
        for (each in reading) runCatching { each.join() }
    }

    /** Whether one of [sources] that [within] says may use what [mentions] says, by their text: nothing is resolved, and their trees are not kept. */
    @Synchronized
    internal fun mayMention(sources: List<Source>, mentions: KotlinMentions, within: (Int) -> Boolean): Boolean {
        val candidate = sources.indices.any { i ->
            val source = sources[i]
            (within(i) && mentions.mayBeIn(source.name, source.text, seesInternals(source.module))) ||
                ("typealias" in source.text && mentions.mayBeIn(source.name, source.text, internals = true))
        }
        if (!candidate) return false
        // KotlinMentions inspects declarations and FULL_SOURCE_TEXT, so blanked trees give identical results
        // without parsing function bodies of every dependent module.
        val wholeFiles = BooleanArray(sources.size) { i ->
            val s = sources[i]
            !parsedLast.containsKey(Parsed(s.module?.name, s.name, s.text, whole = false)) &&
                parsedLast.containsKey(Parsed(s.module?.name, s.name, s.text, whole = true))
        }
        val files = parsedAll(sources, wholeFiles, keep = false)
        namesRead(files)
        val using = mentions.within(files, others = hasJava)
        return files.indices.any { within(it) && using.inFile(files[it], seesInternals(sources[it].module)) }
    }

    /** Whether Java code is read with the module's, whose values can be of any of its types. */
    private val hasJava: Boolean get() = javaDirectories.any { directory -> directory.walk().any { it.extension == "java" } }

    /**
     * Checks every one of [sources] but those of modules depended on, as the compiler compiles the module: one session,
     * every body resolved, the common and the JVM's checks run over all of them. Each source's diagnostics, in [sources]'
     * order; empty for a dependency's. What a check of a whole project counts ([KotlinColouring.problemsOf]).
     */
    @Synchronized
    fun checkModule(sources: List<Source>): List<List<Diagnostic>> {
        val whole = wholeModules(sources) { false }
        val files = parsedAll(sources, whole)
        if (lastOwn?.isInParts() == true) { lastOwn = null; inBlock = null }
        val module = ownModule(sources, files, moduleSessions(sources, files, whole), keep = true, stop = { false })
        val session = module.session
        val scopeSession = module.scope
        val firFiles = module.fir
        firFiles.forEach(module.resolution::resolveBodies)
        val byFile = java.util.IdentityHashMap<org.jetbrains.kotlin.com.intellij.psi.PsiFile, ArrayList<Diagnostic>>()
        // Each file checked on its own, as the editor checks it: one the compiler fails on is that file's failure.
        for (fir in firFiles) {
            val psi = (fir.source as? KtPsiSourceElement)?.psi as? KtFile ?: continue
            val reporter = DiagnosticsCollectorImpl()
            try {
                module.resolution.inherited(fir)
                runAllCheckers(session, scopeSession, fir, reporter)
            } catch (failure: Exception) {
                if (failure is java.util.concurrent.CancellationException || leaveOutFailed(failure)) throw failure
                byFile.getOrPut(psi) { ArrayList() } += Diagnostic(FAILED, org.jetbrains.kotlin.diagnostics.Severity.ERROR, emptyList(), "the compiler failed checking it: ${failureText(failure)}")
            }
            for (diagnostic in reporter.diagnostics) {
                val at = diagnostic as? KtDiagnosticWithSource ?: continue
                val message = runCatching { diagnostic.renderMessage() }.getOrDefault(diagnostic.factoryName)
                byFile.getOrPut(at.psiFile ?: continue) { ArrayList() } += Diagnostic(diagnostic.factoryName, diagnostic.severity, at.textRanges, message)
            }
        }
        return files.map { byFile[it].orEmpty() }
    }

    /**
     * [arguments] with the last language and API version they name, as `kotlinc` reads them, without one later than this
     * compiler's own: code of a later Kotlin is read as the latest it knows.
     */
    private fun read(arguments: List<String>): List<String> {
        val out = ArrayList<String>()
        val versions = LinkedHashMap<String, String>()
        var i = 0
        while (i < arguments.size) {
            val argument = arguments[i++]
            if (argument != "-language-version" && argument != "-api-version") { out += argument; continue }
            versions[argument] = arguments.getOrNull(i++) ?: break
        }
        for ((argument, version) in versions) if (LanguageVersion.fromVersionString(version)?.isStable == true) { out += argument; out += version }
        return out
    }

    /** The file a diagnostic is in. */
    private val KtDiagnosticWithSource.psiFile get() = (element as? KtPsiSourceElement)?.psi?.containingFile

    // Bodies the analysis skipped have no types: reading them as unresolved is the case being handled, not hidden.
    private fun index(resolved: Resolved, resolution: KotlinLazyResolution) {
        // A klib platform's code calls no JDK.
        resolved.jdkNames = if (platform.jvm) jdkNames else null
        indexElement(resolved, resolved.fir, resolution.unresolved(resolved.fir))
    }

    @OptIn(org.jetbrains.kotlin.fir.expressions.UnresolvedExpressionTypeAccess::class)
    private fun indexElement(resolved: Resolved, root: FirElement, unresolved: Set<org.jetbrains.kotlin.fir.declarations.FirDeclaration>) {
        // Of a member whose body is not resolved, only what is declared outside it: a class in it has no supertypes yet.
        var within = false
        // An implicit `invoke`'s reference has the callee's name as its source: the name refers to the variable.
        val invokes = HashSet<FirElement>()
        root.accept(object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                if (within && element is org.jetbrains.kotlin.fir.expressions.FirExpression) return
                val source = element.source as? KtPsiSourceElement
                val real = source != null && source.kind == KtRealSourceElementKind
                if (element is FirImplicitInvokeCall) invokes += element.calleeReference
                if (element is FirResolvedNamedReference) (element.resolvedSymbol as? org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>)?.callableId?.let { if (!it.isLocal) resolved.called += it }
                if (element is org.jetbrains.kotlin.fir.declarations.FirDeclaration && source != null &&
                    (real || source.kind == KtFakeSourceElementKind.PropertyFromParameter || element is org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction)) {
                    resolved.declarations.getOrPut(source.psi) { ArrayList(2) } += element.symbol
                }
                if (element is org.jetbrains.kotlin.fir.expressions.FirWhenExpression && real) resolved.whens[source.psi] = element
                if (element is org.jetbrains.kotlin.fir.expressions.FirExpression && real && element !is org.jetbrains.kotlin.fir.expressions.FirBlock) {
                    // Null where its body was not resolved: `resolvedType` would throw, each throw rendering the file's text.
                    element.coneTypeOrNull?.let { resolved.expressionTypes.putIfAbsent(source.psi, it) }
                }
                when (element) {
                    // A name's reference may come from code the compiler writes around it (a name read alone, the
                    // receiver of an implicit `invoke`): the name's own, real one wins where there are both.
                    // Nor is it the variable the compiler makes of what a name read stands for (`<receiver>`, for `a.b += 1`).
                    is FirResolvedNamedReference -> if (source != null && element !in invokes &&
                        (element.resolvedSymbol as? org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol<*>)?.name?.isSpecial != true) {
                        if (real) resolved.references[source.psi] = element.resolvedSymbol else resolved.references.putIfAbsent(source.psi, element.resolvedSymbol)
                    }
                    is FirResolvedTypeRef -> if (real) (source.psi as? KtTypeReference)?.let { resolved.types.putIfAbsent(it, element.coneType) }
                    is FirResolvedQualifier -> if (real) element.qualifierSymbol?.let {
                        resolved.references.putIfAbsent(qualifierName(source.psi), it)
                        if (element.resolvedToCompanionObject) resolved.companionQualifiers += qualifierName(source.psi)
                    }
                    // A constructor's delegation (`this(0)`, `super()`) or a supertype's call (`: Base(1)`).
                    is org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall -> if (source != null &&
                        (source.psi is org.jetbrains.kotlin.psi.KtConstructorDelegationCall || source.psi is org.jetbrains.kotlin.psi.KtSuperTypeCallEntry)) {
                        (element.calleeReference as? FirResolvedNamedReference)?.let { resolved.calls.putIfAbsent(source.psi, it.resolvedSymbol) }
                    }
                    // An expression smart-cast (not a `when` branch's condition, which shares the source).
                    is FirSmartCastExpression -> if (element.isStable && source != null && source.psi is org.jetbrains.kotlin.psi.KtExpression) {
                        resolved.smartCasts += source.psi
                        element.coneTypeOrNull?.let { resolved.smartCastTypes.putIfAbsent(source.psi, it) }
                    }
                    // `this@Outer`'s label names the class `this` is bound to.
                    is org.jetbrains.kotlin.fir.references.FirThisReference -> {
                        val label = (source?.psi as? org.jetbrains.kotlin.psi.KtInstanceExpressionWithLabel)?.getTargetLabel()
                        val bound = element.boundSymbol
                        if (label != null && bound is org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol<*>) resolved.references.putIfAbsent(label, bound)
                        // `this` itself names the class it is bound to, as IntelliJ resolves it.
                        val instance = (source?.psi as? org.jetbrains.kotlin.psi.KtInstanceExpressionWithLabel)?.instanceReference
                        if (instance != null && bound is org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol<*>) resolved.references.putIfAbsent(instance, bound)
                        (source?.psi as? org.jetbrains.kotlin.psi.KtThisExpression)?.let { if (bound != null) resolved.thisBound.putIfAbsent(it, bound) }
                    }
                    is FirResolvedImport -> element.source?.let { (it as? KtPsiSourceElement)?.psi }?.let { resolved.imports[it] = element }
                    else -> {}
                }
                // What is read or called of a `this` the code leaves out, by its own PSI.
                if (element is org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression && source != null) {
                    val d = element.dispatchReceiver.let { (it as? FirSmartCastExpression)?.originalExpression ?: it }
                    if (d is org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression && d.isImplicit) {
                        resolved.implicitReceivers.getOrPut(source.psi) { ArrayList(1) } += d
                    }
                    val e = element.extensionReceiver.let { (it as? FirSmartCastExpression)?.originalExpression ?: it }
                    if (e is org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression && e.isImplicit) {
                        resolved.implicitReceivers.getOrPut(source.psi) { ArrayList(1) } += e
                    }
                    // A value of a function type with a receiver called on a `this` left out (`block()`): that `this` is invoke's first argument.
                    if (element is FirImplicitInvokeCall) {
                        val first = element.argumentList.arguments.firstOrNull()?.let { (it as? FirSmartCastExpression)?.originalExpression ?: it }
                        if (first is org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression && first.isImplicit) {
                            resolved.implicitReceivers.getOrPut(source.psi) { ArrayList(1) } += first
                        }
                    }
                }
                // A call written with arguments, by the PSI that holds them.
                if (element is org.jetbrains.kotlin.fir.expressions.FirCall && element.argumentList is org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList && source != null) {
                    val holder = when (val psi = source.psi) {
                        is org.jetbrains.kotlin.psi.KtCallElement -> psi
                        is KtQualifiedExpression -> psi.selectorExpression as? KtCallExpression
                        else -> null
                    }
                    if (holder != null) resolved.argumentCalls.putIfAbsent(holder, element)
                }
                if (element is org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression && real && element.contextArguments.isNotEmpty()) {
                    val named = when (val psi = source.psi) {
                        is KtQualifiedExpression -> psi.selectorExpression.let { (it as? org.jetbrains.kotlin.psi.KtCallExpression)?.calleeExpression ?: it }
                        is org.jetbrains.kotlin.psi.KtCallExpression -> psi.calleeExpression
                        else -> psi
                    }
                    if (named != null) resolved.contextArguments.putIfAbsent(named, element.contextArguments)
                }
                if (element is FirFunctionCall && real) {
                    val call = when (val psi = source.psi) {
                        is org.jetbrains.kotlin.psi.KtCallExpression -> psi
                        is KtQualifiedExpression -> psi.selectorExpression as? org.jetbrains.kotlin.psi.KtCallExpression
                        else -> null
                    }
                    if (call != null) resolved.functionCalls.putIfAbsent(call, element)
                }
                if (element is FirFunctionCall && source != null) {
                    val operator = (element.calleeReference as? FirResolvedNamedReference)?.resolvedSymbol as? org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
                    if (operator != null && runCatching { operator.resolvedStatus.isOperator }.getOrDefault(false)) {
                        operatorUse(source.psi, element is FirImplicitInvokeCall, real)?.let { use ->
                            val uses = resolved.operatorUses.getOrPut(use) { ArrayList(1) }
                            if (operator !in uses) uses += operator
                        }
                    }
                    val binary = source.psi as? org.jetbrains.kotlin.psi.KtBinaryExpression
                    if (binary != null && binary.operationToken in org.jetbrains.kotlin.lexer.KtTokens.AUGMENTED_ASSIGNMENTS) {
                        (element.calleeReference as? FirResolvedNamedReference)?.let { resolved.assignmentOperators.putIfAbsent(binary, it.resolvedSymbol) }
                    }
                }
                // Only calls written in the source (a safe call's, desugared): a `for` loop's `iterator()` or a
                // comparison's `compareTo` share their expression's source.
                if (element is FirFunctionCall && (real || source?.kind == KtFakeSourceElementKind.DesugaredSafeCallExpression)) {
                    val call = when (val psi = source!!.psi) {
                        is KtCallExpression -> psi
                        is KtQualifiedExpression -> psi.selectorExpression as? KtCallExpression ?: psi
                        else -> psi
                    }
                    (element.calleeReference as? FirResolvedNamedReference)?.let {
                        resolved.calls.putIfAbsent(call, it.resolvedSymbol)
                        resolved.callExpressions.putIfAbsent(call, element)
                    }
                    if (element is FirImplicitInvokeCall) resolved.implicitInvokes += call
                }
                val left = !within && element in unresolved
                if (left) within = true
                element.acceptChildren(this)
                if (left) within = false
            }
        })
    }

    /**
     * Where a call of an operator function from [psi], its source, is written as the operator: null where it is called
     * by its name (`a.plus(b)`, `plus(b)`, `a plus b`), which the name's own reference counts.
     */
    private fun operatorUse(psi: PsiElement, invoke: Boolean, real: Boolean): PsiElement? = when (psi) {
        is org.jetbrains.kotlin.psi.KtBinaryExpression -> psi.operationReference.takeIf { it.getReferencedNameElementType() != org.jetbrains.kotlin.lexer.KtTokens.IDENTIFIER }
        is org.jetbrains.kotlin.psi.KtUnaryExpression -> psi.operationReference
        is org.jetbrains.kotlin.psi.KtArrayAccessExpression -> psi.indicesNode
        is KtCallExpression -> if (invoke) psi.valueArgumentList ?: psi.lambdaArguments.firstOrNull() ?: psi else null
        is org.jetbrains.kotlin.psi.KtPropertyDelegate -> psi.byKeywordNode.psi
        // Called by its name where the code writes the call; else a loop's range or a delegate the compiler calls it on.
        is KtQualifiedExpression, is org.jetbrains.kotlin.psi.KtSimpleNameExpression -> when {
            real -> null
            psi.parent is org.jetbrains.kotlin.psi.KtPropertyDelegate -> (psi.parent as org.jetbrains.kotlin.psi.KtPropertyDelegate).byKeywordNode.psi
            else -> psi
        }
        else -> if (psi.parent is org.jetbrains.kotlin.psi.KtPropertyDelegate) (psi.parent as org.jetbrains.kotlin.psi.KtPropertyDelegate).byKeywordNode.psi else psi
    }

    /** A qualifier's source is its whole expression (`a.b.C`); its name is the selector's. */
    private fun qualifierName(psi: PsiElement): PsiElement = (psi as? KtQualifiedExpression)?.selectorExpression ?: psi

    override fun close() = Disposer.dispose(disposable)

    /** [failure] and each cause, with where the last was thrown. */
    private fun failureText(failure: Throwable): String {
        val chain = generateSequence(failure) { it.cause }.toList()
        return chain.joinToString(" / caused by ") { it.toString() } + chain.last().stackTrace.take(12).joinToString("") { "\n        at $it" }
    }

    companion object {
        /** Original unblanked source text attached to declarations-only [KtFile]s ([parseDeclarations]), for on-demand body inspection ([InterfaceInline]). */
        internal val FULL_SOURCE_TEXT = org.jetbrains.kotlin.com.intellij.openapi.util.Key.create<String>("ditto.ide.fullSourceText")

        /** Source text attached to every parsed [KtFile] so [KotlinMentions] never reconstructs `file.text` from the PSI tree. */
        internal val SOURCE_TEXT = org.jetbrains.kotlin.com.intellij.openapi.util.Key.create<String>("ditto.ide.sourceText")

        /** The name of the diagnostic a file the compiler failed on is given. */
        const val FAILED = "ANALYSIS_FAILED"

        private const val MODULE = "ditto-editor"

        /** How many distinct functions may be edited incrementally before a full pass refreshes PSI remapping. */
        private const val MAX_INCREMENTAL_SWITCHES = 16

        /** How many klibs are kept open at most, those last read. */
        private const val KLIBS_OPEN = 64

        private val PROCESSABLE_PHASES = FirResolvePhase.entries.filter { !it.noProcessor }

        /** The threads a module's trees are built on ([buildFir]): a core is left for the interface. Ended once idle. */
        private val treeBuilders = Runtime.getRuntime().availableProcessors().let { cores ->
            val threads = (cores - 1).coerceIn(1, 6)
            java.util.concurrent.ThreadPoolExecutor(threads, threads, 10, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(), analysisThreads)
                .apply { allowCoreThreadTimeOut(true) }
        }
    }
}
