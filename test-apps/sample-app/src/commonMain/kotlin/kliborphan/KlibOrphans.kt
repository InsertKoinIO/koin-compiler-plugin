package kliborphan

import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

/**
 * No @ComponentScan covers this package, so each definition gets a hint for other modules.
 * A KLIB rejects two hints with the same signature, which JVM tolerates: `@Scope` + `@Scoped`
 * must still give one hint, and a scope marker none.
 */
class OrphanSession

@Scope(OrphanSession::class)
class OrphanScopeOnly

@Scope(OrphanSession::class)
@Scoped
class OrphanExplicitPair

class OrphanClock

@Scope(OrphanSession::class)
fun provideOrphanClock(): OrphanClock = OrphanClock()

@Scope
class OrphanMarker

@Scope(OrphanSelfScope::class)
class OrphanSelfScope
