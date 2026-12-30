package featureutil

import androidx.lifecycle.ViewModel
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.core.annotation.Singleton

/**
 * A utility class provided by a top-level function in a different package.
 * This package is NOT covered by FeatureModule's @ComponentScan("feature"),
 * so the function hint will be generated as "orphan" for cross-module discovery.
 */
data class FeatureConfig(val name: String = "feature", val version: Int = 1)

@Singleton
fun provideFeatureConfig(): FeatureConfig = FeatureConfig()

// --- `@Scope` alone, no `@Scoped`: scoped definitions that no @ComponentScan of this module covers ---

class FeatureSession

/** `@Scope` alone on a class: a scoped definition, like `@Scope` + `@Scoped`. */
@Scope(FeatureSession::class)
class FeatureSessionState(val config: FeatureConfig)

class FeatureSessionClock

/** `@Scope` alone on a top-level function. */
@Scope(FeatureSession::class)
fun provideFeatureSessionClock(): FeatureSessionClock = FeatureSessionClock()

/** The explicit pair still gives one definition. */
@Scope(FeatureSession::class)
@Scoped
class FeatureSessionPair

/** `@Scope` alone on a ViewModel defines nothing (KOIN-W016): its scope would keep it after onCleared. */
@Scope(FeatureSession::class)
class FeatureSessionViewModel : ViewModel()

/** `@Scope` with no argument marks a scope class: no definition. */
@Scope
class FeatureMarker

/** A class that is its own scope marks it: no definition, although it gets a hint. */
@Scope(FeatureSelfScope::class)
class FeatureSelfScope
