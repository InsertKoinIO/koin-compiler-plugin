package examples.crossmodule

import org.junit.After
import org.junit.Test
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.startKoin
import kotlin.test.assertEquals

/**
 * `featureutil.provideFeatureConfig()` is a top-level @Singleton in sample-feature-module that no
 * @ComponentScan there covers: CrossModuleFunctionModule's scan registers it. Before 1.2.4 the scan
 * only counted it for compile safety, so this build was green and `get()` threw NoDefinitionFoundException.
 */
class CrossModuleFunctionTest {

    @After
    fun tearDown() = stopKoin()

    @Test
    fun scanned_function_from_another_module_resolves() {
        val koin = startKoin<CrossModuleFunctionApp> {}.koin

        assertEquals("feature", koin.get<CrossModuleConsumer>().config.name)
        koin.get<CrossModuleBoundFunctionConsumer>()
    }
}
