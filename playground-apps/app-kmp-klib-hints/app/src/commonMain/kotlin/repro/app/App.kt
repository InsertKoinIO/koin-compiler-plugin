package repro.app

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Single
import org.koin.core.module.Module as KoinModule
import org.koin.dsl.module
import org.koin.mp.KoinPlatform.getKoin
import org.koin.plugin.module.dsl.startKoin
import repro.config.Counter
import repro.dsl.LoggerService
import repro.dsl.libDslModule
import repro.orphan.OrphanClock
import repro.orphan.OrphanPair
import repro.orphan.OrphanPlatform
import repro.orphan.OrphanSession
import repro.orphan.OrphanState
import repro.plain.Clock
import repro.plain.PlainLedger
import repro.plain.PlainModule

@Single
class Local

// `@Scope` alone: needs the scope-only definitions of :lib-plain, found by the scan of repro.orphan
// and, for PlainLedger, declared by a function of PlainModule.
@Scope(OrphanSession::class)
class NeedsOrphans(
    val state: OrphanState,
    val clock: OrphanClock,
    val pair: OrphanPair,
    val platform: OrphanPlatform,
    val ledger: PlainLedger,
)

@Module
@ComponentScan("repro.app", "repro.orphan")
class AppModule

@KoinApplication(modules = [AppModule::class, PlainModule::class])
class App

class Client(val logger: LoggerService)

fun appDslModule(): KoinModule = module {
    single { Client(get<LoggerService>()) }
}

fun initKoin() {
    startKoin<App> {
        modules(libDslModule(), appDslModule())
    }
}

fun counter(): Counter = getKoin().get()
fun clock(): Clock = getKoin().get()
fun local(): Local = getKoin().get()
