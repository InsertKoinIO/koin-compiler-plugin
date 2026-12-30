package repro.orphan

import org.koin.core.annotation.Scope

// `@Scope` alone on an expect class: each target exports ONE hint, for its actual class.
@Scope(OrphanSession::class)
expect class OrphanPlatform()
