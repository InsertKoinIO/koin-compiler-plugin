package repro.orphan

import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

// `@Scope` alone, no `@Scoped`, in a package no @ComponentScan of this library covers: these reach
// :app only through a definition hint, which must survive the KLIB.
class OrphanSession

@Scope(OrphanSession::class)
class OrphanState

class OrphanClock

@Scope(OrphanSession::class)
fun provideOrphanClock(): OrphanClock = OrphanClock()

// The explicit pair: still one hint (a KLIB rejects two with the same signature).
@Scope(OrphanSession::class)
@Scoped
class OrphanPair

// Scope markers: no definition, and no hint (check with `klib dump-abi`). The last two name their own
// class as the scope.
@Scope
class OrphanMarker

@Scope(OrphanSelf::class)
class OrphanSelf

class OrphanSelfProvided

@Scope(OrphanSelfProvided::class)
fun provideOrphanSelf(): OrphanSelfProvided = OrphanSelfProvided()

// Implicit return type: read only by app/src/scopeImplicit (-PscopeImplicit=true).
class OrphanImplicit

@Scope(OrphanSession::class)
fun provideOrphanImplicit() = OrphanImplicit()
