package org.koin.compiler.plugin

import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.template.services.configureAnnotations
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.test.FirParser
import org.jetbrains.kotlin.test.builders.TestConfigurationBuilder
import org.jetbrains.kotlin.test.directives.CodegenTestDirectives
import org.jetbrains.kotlin.test.directives.JvmEnvironmentConfigurationDirectives
import org.jetbrains.kotlin.test.model.TestModule
import org.jetbrains.kotlin.test.runners.codegen.AbstractFirBlackBoxCodegenTestBase
import org.jetbrains.kotlin.test.services.EnvironmentBasedStandardLibrariesPathProvider
import org.jetbrains.kotlin.test.services.EnvironmentConfigurator
import org.jetbrains.kotlin.test.services.TestServices
import org.junit.jupiter.api.Test

/** Module collection near the JVM method size limit. No IR dumps: the generated code is thousands of lines. */
class ModuleCollectorSizeBoxTest : AbstractFirBlackBoxCodegenTestBase(FirParser.LightTree) {
    override fun createKotlinStandardLibrariesPathProvider() = EnvironmentBasedStandardLibrariesPathProvider

    override fun configure(builder: TestConfigurationBuilder) = with(builder) {
        super.configure(this)
        defaultDirectives {
            +JvmEnvironmentConfigurationDirectives.FULL_JDK
            +CodegenTestDirectives.IGNORE_DEXING
        }
        configureAnnotations()
        useConfigurators(::FlattenedModulesConfigurator)
    }

    @Test
    fun manyStarts() = runTest("koin-compiler-plugin/testData/moduleCollectorSize/manyStarts.kt")

    @Test
    fun argumentHeavyIncludes() = runTest("koin-compiler-plugin/testData/moduleCollectorSize/argumentHeavyIncludes.kt")

    @Test
    fun argumentHeavyStart() = runTest("koin-compiler-plugin/testData/moduleCollectorSize/argumentHeavyStart.kt")

    @Test
    fun argumentHeavyBudget() = runTest("koin-compiler-plugin/testData/moduleCollectorSize/argumentHeavyBudget.kt")

    @Test
    fun inlineStart() = runTest("koin-compiler-plugin/testData/moduleCollectorSize/inlineStart.kt")

    @Test
    fun inlineStartWithinBudget() =
        runTest("koin-compiler-plugin/testData/moduleCollectorSize/inlineStartWithinBudget.kt")
}

private class FlattenedModulesConfigurator(services: TestServices) : EnvironmentConfigurator(services) {
    override fun CompilerPluginRegistrar.ExtensionStorage.registerCompilerExtensions(
        module: TestModule,
        configuration: CompilerConfiguration,
    ) {
        configuration.put(KoinConfigurationKeys.FLATTEN_MODULES, true)
        with(KoinPluginComponentRegistrar()) { registerExtensions(configuration) }
    }
}
