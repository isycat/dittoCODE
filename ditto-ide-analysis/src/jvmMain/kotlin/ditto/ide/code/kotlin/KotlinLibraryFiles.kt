package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.utils.sourceElement
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol
import org.jetbrains.kotlin.library.metadata.KlibDeserializedContainerSource
import org.jetbrains.kotlin.load.kotlin.JvmPackagePartSource
import org.jetbrains.kotlin.load.kotlin.KotlinJvmBinarySourceElement

/** Which file of the classpath a library's declaration was read from. */
internal object KotlinLibraryFiles {
    /** The path of the file [symbol] is in, or of one inside it; null for one that is no library's, or doesn't say. */
    @OptIn(SymbolInternals::class)
    fun of(symbol: FirBasedSymbol<*>, session: FirSession): String? {
        // A member's class says where it is from.
        val owner = (symbol as? FirCallableSymbol<*>)?.callableId?.classId?.let { session.symbolProvider.getClassLikeSymbolByClassId(it) } ?: symbol
        val source = when (owner) {
            is FirRegularClassSymbol -> owner.fir.sourceElement
            is FirTypeAliasSymbol -> owner.fir.sourceElement
            is FirCallableSymbol<*> -> owner.fir.containerSource
            else -> null
        }
        return when (source) {
            is KlibDeserializedContainerSource -> source.klib.path.toString()
            is KotlinJvmBinarySourceElement -> source.binaryClass.location
            is JvmPackagePartSource -> source.knownJvmBinaryClass?.location
            else -> null
        }
    }
}
