// FILE: test.kt
// Regression test for koin#2415 and koin#2477.
//
// koin#2415: `@Module(createdAtStart = true)` and `@Single(createdAtStart = true)` were both
// silently ignored — the generated `module(...)` and `buildSingle(...)` calls used
// Kotlin's `$default` trampoline with the bit set for `createdAtStart`, so the runtime
// substituted the parameter default (false) regardless of the annotation value. The
// reporter's KMP setup put these on an `actual class` body; the underlying defect
// applied to any `@Module class` though, so we exercise the same code path here
// without needing expect/actual machinery.
//
// koin#2477: even with the module flag delivered, koin-core only made eager the definitions
// that carried their own `createdAtStart`; the module's flag was ignored by the singletons
// the plugin generates. Since koin-core 4.3 the flag of the module applies to every
// singleton of the module, flagged or not. This test requires koin-core 4.3 or later:
// it fails on 4.2.x with `unflaggedCtor=0`.
//
// Verification: `module(createdAtStart = true)` must make both singletons of `TestModule`
// constructed at `koinApplication { ... }.createEagerInstances()`: `EagerService` (flagged
// itself) and `UnflaggedService` (flagged by nobody but its module). `EagerService` alone no
// longer proves the module flag reaches codegen, since the module flag eager-inits it too:
// `UnflaggedService` does. The per-definition flag, which an eager module masks here, is
// covered by `single_fun_created_at_start.kt` (a module that is NOT eager).
import org.koin.dsl.koinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Singleton

object Counter {
    var eagerCtor = 0
    var unflaggedCtor = 0
    fun reset() { eagerCtor = 0; unflaggedCtor = 0 }
}

@Singleton(createdAtStart = true)
class EagerService {
    init { Counter.eagerCtor++ }
}

@Singleton
class UnflaggedService {
    init { Counter.unflaggedCtor++ }
}

@Module(createdAtStart = true)
@ComponentScan
class TestModule

fun box(): String {
    Counter.reset()

    val app = koinApplication { modules(TestModule().module()) }
    app.createEagerInstances()

    // After createEagerInstances: both singletons must be constructed, the one flagged by its
    // module only included (koin#2477).
    if (Counter.eagerCtor != 1) return "FAIL: EagerService not eagerly initialized (eagerCtor=${Counter.eagerCtor})"
    if (Counter.unflaggedCtor != 1) return "FAIL: UnflaggedService not eagerly initialized by its module (unflaggedCtor=${Counter.unflaggedCtor})"

    val koin = app.koin
    val unflaggedFromGet = koin.get<UnflaggedService>()
    if (Counter.unflaggedCtor != 1) return "FAIL: UnflaggedService re-instantiated on get<>() (unflaggedCtor=${Counter.unflaggedCtor})"
    if (unflaggedFromGet === null) return "FAIL: UnflaggedService get<>() returned null"

    // Eager service should still be a singleton — same instance returned on get<>().
    val eagerFromGet = koin.get<EagerService>()
    if (Counter.eagerCtor != 1) return "FAIL: EagerService re-instantiated on get<>() (eagerCtor=${Counter.eagerCtor})"
    if (eagerFromGet === null) return "FAIL: EagerService get<>() returned null"

    return "OK"
}
