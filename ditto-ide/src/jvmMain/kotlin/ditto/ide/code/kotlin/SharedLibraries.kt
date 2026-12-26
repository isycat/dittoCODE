package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.openapi.vfs.VirtualFile
import org.jetbrains.kotlin.config.LanguageVersionSettings
import org.jetbrains.kotlin.fir.FirModuleData
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.deserialization.FirDeserializationContext
import org.jetbrains.kotlin.fir.deserialization.ModuleDataProvider
import org.jetbrains.kotlin.fir.deserialization.PackagePartsCacheData
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.java.FirJavaFacade
import org.jetbrains.kotlin.fir.java.deserialization.JvmClassFileBasedSymbolProvider
import org.jetbrains.kotlin.fir.resolve.providers.FirSymbolProvider
import org.jetbrains.kotlin.fir.resolve.scopes.wrapScopeWithJvmMapped
import org.jetbrains.kotlin.fir.scopes.FirKotlinScopeProvider
import org.jetbrains.kotlin.fir.session.FirAbstractSessionFactory
import org.jetbrains.kotlin.fir.session.FirJvmSessionFactory
import org.jetbrains.kotlin.fir.session.FirSessionConfigurator
import org.jetbrains.kotlin.load.java.structure.JavaClass
import org.jetbrains.kotlin.load.kotlin.JvmPackagePartSource
import org.jetbrains.kotlin.load.kotlin.KotlinClassFinder
import org.jetbrains.kotlin.load.kotlin.KotlinJvmBinaryClass
import org.jetbrains.kotlin.load.kotlin.KotlinJvmBinarySourceElement
import org.jetbrains.kotlin.load.kotlin.PackagePartProvider
import org.jetbrains.kotlin.load.kotlin.VirtualFileKotlinClass
import org.jetbrains.kotlin.load.kotlin.header.KotlinClassHeader
import org.jetbrains.kotlin.metadata.deserialization.MetadataVersion
import org.jetbrains.kotlin.metadata.deserialization.NameResolver
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.StandardClassIds
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * What the libraries' class files say of their Kotlin declarations, held once for all analyses: each analysis has its own
 * session of its libraries, whose declarations are its own, but the descriptions these are made from are the same for all,
 * and take about half of what a session holds. Each is kept as long as a session that read it.
 */
internal object SharedLibraries {
    private val classes = WeakHashMap<VirtualFile, ConcurrentHashMap<MetadataVersion, WeakReference<KotlinJvmBinaryClass>>>()
    private val parsed = WeakHashMap<KotlinClassHeader, Pair<Any, NameResolver>>()

    /** How many classes' descriptions are held. */
    internal val held: Int get() = synchronized(parsed) { parsed.size }

    /** [finder], which gives every analysis the same class for the same file. */
    fun finder(finder: KotlinClassFinder): KotlinClassFinder = object : KotlinClassFinder by finder {
        override fun findKotlinClassOrContent(classId: ClassId, metadataVersion: MetadataVersion) = shared(finder.findKotlinClassOrContent(classId, metadataVersion), metadataVersion)
        override fun findKotlinClassOrContent(javaClass: JavaClass, metadataVersion: MetadataVersion) = shared(finder.findKotlinClassOrContent(javaClass, metadataVersion), metadataVersion)
    }

    private fun shared(found: KotlinClassFinder.Result?, version: MetadataVersion): KotlinClassFinder.Result? {
        val own = (found as? KotlinClassFinder.Result.KotlinClass)?.kotlinJvmBinaryClass as? VirtualFileKotlinClass ?: return found
        // What a header holds depends on the version it is read for: a newer class' data is set apart as incompatible.
        val versions = synchronized(classes) { classes.getOrPut(own.file) { ConcurrentHashMap() } }
        val first = versions.compute(version) { _, known -> known?.takeIf { it.get() != null } ?: WeakReference(own) }!!.get() ?: own
        return KotlinClassFinder.Result.KotlinClass(first, found.byteContent)
    }

    /** The description [read] from the class of [header], with its names: the first read of that class, by any analysis. */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> first(header: KotlinClassHeader, read: T, names: NameResolver): Pair<T, NameResolver> =
        synchronized(parsed) { parsed.getOrPut(header) { read to names } } as Pair<T, NameResolver>

    /** The compiler's provider of the declarations of class files, holding the shared descriptions in place of those it read itself. */
    private class Declarations(
        session: FirSession, moduleDataProvider: ModuleDataProvider, scopes: FirKotlinScopeProvider, packages: PackagePartProvider, finder: KotlinClassFinder, java: FirJavaFacade,
    ) : JvmClassFileBasedSymbolProvider(session, moduleDataProvider, scopes, packages, finder, java) {
        /** How the compiler makes the types of Java's kind (`String!`): its own, private to its provider, which says it with each class. */
        private val flexibleTypes by lazy { (super.extractClassMetadata(StandardClassIds.Unit, null) as? ClassMetadataFindResult.Metadata)?.flexibleTypeFactory }

        override fun extractClassMetadata(classId: ClassId, parentContext: FirDeserializationContext?): ClassMetadataFindResult? {
            val own = super.extractClassMetadata(classId, parentContext)
            if (own !is ClassMetadataFindResult.Metadata) return own
            val header = (own.sourceElement as? KotlinJvmBinarySourceElement)?.binaryClass?.classHeader ?: return own
            val (description, names) = first(header, own.classProto, own.nameResolver)
            return own.copy(nameResolver = names, classProto = description)
        }

        override fun computePackagePartsInfos(packageFqName: FqName): List<PackagePartsCacheData> = super.computePackagePartsInfos(packageFqName).map { own ->
            val context = own.context
            val header = (context.containerSource as? JvmPackagePartSource)?.knownJvmBinaryClass?.classHeader ?: return@map own
            val (description, names) = first(header, own.proto, context.nameResolver)
            if (description === own.proto) return@map own
            val flexible = flexibleTypes ?: return@map own
            PackagePartsCacheData(
                description,
                FirDeserializationContext.createForPackage(
                    packageFqName, description, names, context.moduleData, context.annotationDeserializer, flexible,
                    context.constDeserializer, context.kdocDeserializer, context.containerSource,
                ),
                own.extra, own.fileAnnotations,
            )
        }
    }

    /** The compiler's factory of library sessions ([FirJvmSessionFactory]), with [Declarations] for its own provider. */
    private object Factory : FirAbstractSessionFactory<FirJvmSessionFactory.Context>() {
        fun session(
            shared: FirSession, moduleDataProvider: ModuleDataProvider, extensions: List<FirExtensionRegistrar>, language: LanguageVersionSettings, context: FirJvmSessionFactory.Context,
        ): FirSession = createLibrarySession(context, shared, moduleDataProvider, language, extensions, false) { session, scopes ->
            val environment = context.projectEnvironment
            val module = moduleDataProvider.allModuleData.last()
            val finder = finder(environment.getKotlinClassFinder(context.librariesClasspath))
            listOf(
                Declarations(session, moduleDataProvider, scopes, context.packagePartProviderForLibraries, finder, context.javaInterop.createBinaryJavaFacade(session, module, context.librariesClasspath)),
                FirJvmSessionFactory.initializeBuiltinsProvider(session, module, scopes, finder),
            )
        }

        /** As the compiler's own: Kotlin's types with what Java's beneath them have besides (`List.stream()`). */
        override fun createKotlinScopeProviderForLibrarySession() = FirKotlinScopeProvider(::wrapScopeWithJvmMapped)
        override fun FirSession.registerLibrarySessionComponents(c: FirJvmSessionFactory.Context) = with(FirJvmSessionFactory) { registerLibrarySessionComponents(c) }

        // It makes library sessions alone.
        override fun createPlatformSpecificSharedProviders(session: FirSession, moduleData: FirModuleData, scopeProvider: FirKotlinScopeProvider, context: FirJvmSessionFactory.Context): List<FirSymbolProvider> = throw UnsupportedOperationException()
        override fun createKotlinScopeProviderForSourceSession(moduleData: FirModuleData, languageVersionSettings: LanguageVersionSettings) = throw UnsupportedOperationException()
        override fun FirSessionConfigurator.registerPlatformCheckers() = throw UnsupportedOperationException()
        override fun FirSessionConfigurator.registerExtraPlatformCheckers() = throw UnsupportedOperationException()
        override fun FirSession.registerSourceSessionComponents(c: FirJvmSessionFactory.Context) = throw UnsupportedOperationException()
        override val requiresSpecialSetupOfSourceProvidersInHmppCompilation get() = false
        override val isFactoryForMetadataCompilation get() = false
    }

    /** A session of a classpath's libraries, as [FirJvmSessionFactory.createLibrarySession] makes one, over the shared descriptions. */
    fun session(
        shared: FirSession, moduleDataProvider: ModuleDataProvider, extensions: List<FirExtensionRegistrar>, language: LanguageVersionSettings, context: FirJvmSessionFactory.Context,
    ): FirSession = Factory.session(shared, moduleDataProvider, extensions, language, context)
}
