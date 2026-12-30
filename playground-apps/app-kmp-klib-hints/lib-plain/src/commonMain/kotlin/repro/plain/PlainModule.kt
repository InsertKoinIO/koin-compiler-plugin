package repro.plain

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Single
import repro.orphan.OrphanSession

// #106: @ComponentScan module WITHOUT @Configuration (already broken on 2.4.10).
@Single
class Clock

class PlainLedger

@Module
@ComponentScan("repro.plain")
class PlainModule {
    // `@Scope` alone on a @Module function: :app counts it only if its `moduledef_*` hint is in the KLIB.
    @Scope(OrphanSession::class)
    fun plainLedger(): PlainLedger = PlainLedger()
}
