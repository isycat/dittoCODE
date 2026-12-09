package ditto.ide.code.kotlin

import ditto.ide.toml.TomlCatalog
import ditto.ide.toml.TomlSyntax
import ditto.ide.toml.TomlTables
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import java.nio.file.Files
import java.nio.file.Path

/**
 * A Gradle version catalog's accessors in a build script (`libs.kotlin.stdlib`, `libs.versions.kotlin`,
 * `libs.plugins.shadow`, `libs.bundles.tests`) going to their entries in the catalog, as IntelliJ's Gradle support
 * takes them: Gradle makes the accessors as classes (`org.gradle.accessors.dm.LibrariesFor<Name>`), which have no
 * source; the alias they stand for is the chain of names up to the one asked for, found in `gradle/<name>.versions.toml`
 * of the build. A group's name (`libs.kotlin` of `kotlin-stdlib`) goes to the first entry under it.
 */
internal object CatalogAccessors {
    private const val PACKAGE = "org.gradle.accessors.dm"
    private const val PREFIX = "LibrariesFor"
    private val SECTIONS = setOf("versions", "plugins", "bundles")

    /** Where the accessor at [name], whose [symbol] it resolved to, is in the catalog; null where it is no accessor. */
    fun definition(path: Path, name: KtSimpleNameExpression, symbol: FirBasedSymbol<*>): KotlinColouring.Location? {
        if (!path.fileName.toString().endsWith(".gradle.kts")) return null
        val owner = (symbol as? FirCallableSymbol<*>)?.callableId?.classId ?: return null
        if (owner.packageFqName.asString() != PACKAGE) return null
        val catalog = owner.outerClassId?.let { generateSequence(owner) { it.outerClassId }.last() } ?: owner
        val catalogName = catalog.shortClassName.asString().takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.replaceFirstChar { it.lowercase() } ?: return null
        // The names after the catalog's own, up to the one asked for: `libs.kotlin.stdlib` at stdlib, kotlin.stdlib.
        val names = arrayListOf(name.getReferencedName())
        var receiver = (name.parent as? KtDotQualifiedExpression)?.takeIf { it.selectorExpression === name }?.receiverExpression ?: return null
        while (receiver is KtDotQualifiedExpression) {
            names += (receiver.selectorExpression as? KtSimpleNameExpression)?.getReferencedName() ?: return null
            receiver = receiver.receiverExpression
        }
        if (receiver !is KtSimpleNameExpression) return null
        names.reverse()
        val parts = names.filter { it != "asProvider" }
        if (parts.isEmpty()) return null
        val section = parts.first().takeIf { it in SECTIONS }
        val alias = (if (section != null) parts.drop(1) else parts).joinToString(".")
        val toml = catalogFile(path, catalogName) ?: return null
        val read = TomlCatalog.read(TomlTables.of(TomlSyntax.read(Files.readString(toml))))
        val entries = when (section) {
            "versions" -> read.versions
            "plugins" -> read.plugins
            "bundles" -> read.bundles
            else -> read.libraries
        }
        if (alias.isEmpty()) return null
        val key = entries[alias] ?: entries.entries.firstOrNull { it.key.startsWith("$alias.") }?.value ?: return null
        return KotlinColouring.Location(toml, key.start)
    }

    /** The catalog [name] of the build [script] is in: `gradle/<name>.versions.toml` beside its settings script. */
    private fun catalogFile(script: Path, name: String): Path? {
        val root = generateSequence(script.toAbsolutePath().normalize().parent) { it.parent }
            .firstOrNull { Files.isRegularFile(it.resolve("settings.gradle.kts")) || Files.isRegularFile(it.resolve("settings.gradle")) } ?: return null
        return root.resolve("gradle").resolve("$name.versions.toml").takeIf { Files.isRegularFile(it) }
    }
}
