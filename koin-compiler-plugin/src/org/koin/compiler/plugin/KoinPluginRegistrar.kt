package org.koin.compiler.plugin

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.koin.compiler.plugin.fir.FirKoinLookupRecorder
import org.koin.compiler.plugin.fir.KoinModuleFirGenerator

/**
 * [moduleName]: the compilation's module name, which names its KLIB marker (see [KoinModuleFirGenerator]).
 * No default value: a caller that forgets it would drop every marker, and no JVM test can see that.
 */
class KoinPluginRegistrar(
    private val flattenModules: Boolean = false,
    private val moduleName: String?,
) : FirExtensionRegistrar() {
    override fun ExtensionRegistrarContext.configurePlugin() {
        val generator = { session: FirSession -> KoinModuleFirGenerator(session, flattenModules, moduleName) }
        +generator
        +::FirKoinLookupRecorder
    }
}
