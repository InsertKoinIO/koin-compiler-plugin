package repro.app

import org.koin.core.annotation.Scope
import repro.orphan.OrphanImplicit
import repro.orphan.OrphanSession

// Needs the `@Scope`-only function of :lib-plain whose return type is implicit.
@Scope(OrphanSession::class)
class NeedsImplicit(val implicit: OrphanImplicit)
