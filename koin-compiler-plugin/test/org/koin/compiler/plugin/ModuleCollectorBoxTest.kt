package org.koin.compiler.plugin

import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.template.services.KoinTestDirectives
import org.jetbrains.kotlin.compiler.plugin.template.services.configureAnnotations
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.test.FirParser
import org.jetbrains.kotlin.test.builders.TestConfigurationBuilder
import org.jetbrains.kotlin.test.directives.CodegenTestDirectives
import org.jetbrains.kotlin.test.directives.FirDiagnosticsDirectives
import org.jetbrains.kotlin.test.directives.JvmEnvironmentConfigurationDirectives
import org.jetbrains.kotlin.test.model.TestModule
import org.jetbrains.kotlin.test.runners.codegen.AbstractFirBlackBoxCodegenTestBase
import org.jetbrains.kotlin.test.services.EnvironmentBasedStandardLibrariesPathProvider
import org.jetbrains.kotlin.test.services.EnvironmentConfigurator
import org.jetbrains.kotlin.test.services.TestServices
import org.junit.jupiter.api.Test

/** Exercise the production registrar with its default options, module collection included. */
class ModuleCollectorBoxTest : AbstractFirBlackBoxCodegenTestBase(FirParser.LightTree) {
    override fun createKotlinStandardLibrariesPathProvider() = EnvironmentBasedStandardLibrariesPathProvider

    override fun configure(builder: TestConfigurationBuilder) = with(builder) {
        super.configure(this)
        defaultDirectives {
            +CodegenTestDirectives.DUMP_IR
            +FirDiagnosticsDirectives.FIR_DUMP
            +JvmEnvironmentConfigurationDirectives.FULL_JDK
            +CodegenTestDirectives.IGNORE_DEXING
        }
        configureAnnotations()
        useDirectives(KoinTestDirectives)
        useConfigurators(::CollectorConfigurator)
    }

    @Test
    fun largeStart() = runTest("koin-compiler-plugin/testData/moduleCollector/largeStart.kt")

    @Test
    fun diamond() = runTest("koin-compiler-plugin/testData/moduleCollector/diamond.kt")

    @Test
    fun inherited() = runTest("koin-compiler-plugin/testData/moduleCollector/inherited.kt")

    @Test
    fun stateful() = runTest("koin-compiler-plugin/testData/moduleCollector/stateful.kt")

    @Test
    fun strict() = runTest("koin-compiler-plugin/testData/moduleCollector/strict.kt")

    @Test
    fun statefulStarts() = runTest("koin-compiler-plugin/testData/moduleCollector/statefulStarts.kt")

    @Test
    fun objectModule() = runTest("koin-compiler-plugin/testData/moduleCollector/objectModule.kt")

    @Test
    fun companionModule() = runTest("koin-compiler-plugin/testData/moduleCollector/companionModule.kt")

    @Test
    fun overrideWinner() = runTest("koin-compiler-plugin/testData/moduleCollector/overrideWinner.kt")

    @Test
    fun overrideWinnerPlain() = runTest("koin-compiler-plugin/testData/moduleCollector/overrideWinnerPlain.kt")
}

private class CollectorConfigurator(services: TestServices) : EnvironmentConfigurator(services) {
    override fun CompilerPluginRegistrar.ExtensionStorage.registerCompilerExtensions(
        module: TestModule,
        configuration: CompilerConfiguration,
    ) {
        if (KoinTestDirectives.DISABLE_FLATTEN_MODULES in module.directives) {
            configuration.put(KoinConfigurationKeys.FLATTEN_MODULES, false)
        }
        with(KoinPluginComponentRegistrar()) { registerExtensions(configuration) }
    }
}
