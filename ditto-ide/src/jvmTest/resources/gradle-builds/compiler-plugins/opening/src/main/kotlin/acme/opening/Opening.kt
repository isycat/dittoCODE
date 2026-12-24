package acme.opening

import org.jetbrains.kotlin.compiler.plugin.AbstractCliOption
import org.jetbrains.kotlin.compiler.plugin.CliOption
import org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.registerExtension
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.copy
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationStatus
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.extensions.FirStatusTransformerExtension

private val NAME = CompilerConfigurationKey<String>("the class to open")

class OpeningOptions : CommandLineProcessor {
    override val pluginId = "acme.opening"
    override val pluginOptions = listOf(CliOption("name", "<name>", "the class to open"))
    override fun processOption(option: AbstractCliOption, value: String, configuration: CompilerConfiguration) = configuration.put(NAME, value)
}

class OpeningRegistrar : CompilerPluginRegistrar() {
    override val pluginId = "acme.opening"
    override val supportsK2 = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        val name = configuration.get(NAME)!!
        FirExtensionRegistrar.registerExtension(object : FirExtensionRegistrar() {
            override fun ExtensionRegistrarContext.configurePlugin() { +{ session: FirSession -> Opening(session, name) } }
        })
    }
}

class Opening(session: FirSession, private val open: String) : FirStatusTransformerExtension(session) {
    override fun needTransformStatus(declaration: FirDeclaration) = declaration is FirRegularClass && declaration.name.asString() == open
    override fun transformStatus(status: FirDeclarationStatus, declaration: FirDeclaration): FirDeclarationStatus = status.copy(modality = Modality.OPEN)
}
