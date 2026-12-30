package examples.crossmodule

import org.junit.After
import org.junit.Test
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.startKoin
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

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

    /** `@Scope` alone in sample-feature-module, scanned from here: scoped definitions of FeatureSession. */
    @Test
    fun scope_only_definitions_from_another_module_resolve_in_their_scope() {
        val koin = startKoin<CrossModuleFunctionApp> {}.koin
        val session = koin.createScope<featureutil.FeatureSession>("feature-session")

        val state = session.get<featureutil.FeatureSessionState>()
        assertSame(state, session.get<featureutil.FeatureSessionState>())
        assertEquals("feature", state.config.name)
        assertSame(session.get<featureutil.FeatureSessionClock>(), session.get<featureutil.FeatureSessionClock>())
        assertSame(session.get<featureutil.FeatureSessionPair>(), session.get<featureutil.FeatureSessionPair>())
        val ledger = session.get<feature.FeatureSessionLedger>()
        assertSame(ledger, session.get<CrossModuleLedgerConsumer>().ledger, "@Scope alone on a @Module function")

        assertNull(koin.getOrNull<featureutil.FeatureSessionState>(), "scoped, not at root")
        assertNull(session.getOrNull<featureutil.FeatureSessionViewModel>(), "a ViewModel is not defined by @Scope alone")
        assertNull(session.getOrNull<featureutil.FeatureMarker>(), "a scope marker is not a definition")
        val selfScope = koin.createScope<featureutil.FeatureSelfScope>("feature-self-scope")
        assertNull(selfScope.getOrNull<featureutil.FeatureSelfScope>(), "a class that is its own scope is not a definition")
    }
}
