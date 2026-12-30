package org.koin.compiler.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.koin.compiler.plugin.fir.FirKoinLookupRecorder
import org.koin.compiler.plugin.fir.KoinModuleFirGenerator

class KoinPluginRegistrar(
    private val flattenModules: Boolean = false,
    private val moduleName: String? = null,
) : FirExtensionRegistrar() {
    override fun ExtensionRegistrarContext.configurePlugin() {
        val generator = { session: FirSession -> KoinModuleFirGenerator(session, flattenModules, moduleName) }
        +generator
        +::FirKoinLookupRecorder
    }
}
