package examples.crossmodule

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Singleton

/**
 * Test cross-module discovery.
 * This module scans both "featureutil" (cross-module function hint) and "examples.crossmodule" (local),
 * and explicitly includes FeatureModule from sample-feature-module to validate cross-Gradle-module
 * provider function bindings.
 * The scan registers featureutil.provideFeatureConfig(), which nothing in sample-feature-module registers.
 */
@Module(includes = [feature.FeatureModule::class])
@ComponentScan("featureutil", "examples.crossmodule")
class CrossModuleFunctionModule

/**
 * A service that depends on FeatureConfig from the cross-module function.
 */
@Singleton
class CrossModuleConsumer(val config: featureutil.FeatureConfig)

/**
 * A service that depends on FeatureLogger from the cross-module provider function with explicit bindings.
 * This validates that explicit bindings make FeatureLogger visible for safety checks.
 */
@Singleton
class CrossModuleBoundFunctionConsumer(val logger: feature.FeatureLogger)

/**
 * Depends on a `@Scope`-only function of FeatureModule, another Gradle module: compile safety must
 * see it as a scoped definition of FeatureSession.
 */
@Scope(featureutil.FeatureSession::class)
class CrossModuleLedgerConsumer(val ledger: feature.FeatureSessionLedger)

@KoinApplication(modules = [CrossModuleFunctionModule::class])
interface CrossModuleFunctionApp
