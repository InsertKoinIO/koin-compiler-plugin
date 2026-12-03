package org.koin.compiler.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.koin.compiler.plugin.fir.FirKoinLookupRecorder
import org.koin.compiler.plugin.fir.KoinModuleFirGenerator

/** [moduleName]: the compilation's module name, which names its KLIB marker (see [KoinModuleFirGenerator]). */
class KoinPluginRegistrar(private val moduleName: String? = null) : FirExtensionRegistrar() {
    override fun ExtensionRegistrarContext.configurePlugin() {
        val moduleGenerator: (FirSession) -> KoinModuleFirGenerator = { KoinModuleFirGenerator(it, moduleName) }
        +moduleGenerator
        +::FirKoinLookupRecorder
    }
}
