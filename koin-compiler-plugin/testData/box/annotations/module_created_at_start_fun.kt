// FILE: test.kt
// Regression test for koin#2477, function-definition shape: `@Module(createdAtStart = true)`
// must make eager every singleton of the module, including a `@Single` function that carries
// no `createdAtStart` of its own. Requires koin-core 4.3 or later (fails on 4.2.x with
// `singleCtor=0`).
//
// Negative control: a `@Factory` function of the same module is NOT created by
// `createEagerInstances()`, so the module flag cannot be read as "everything is eager".
//
// The module is loaded twice, with the counters reset between the two:
//   - directly, `modules(EagerModule().module())`;
//   - through a typed entry point, `koinApplication<EagerApp>()`. On JVM, `flattenModules`
//     builds a module that has `includes` there through `__koinOwnModule` instead of
//     `module()`, and the flag of the module must survive that path too. `EagerModule`
//     includes `SharedModule` for that reason: without `includes` the collector falls back
//     to `module()` and this path is not exercised.
import org.koin.core.annotation.Factory
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import org.koin.dsl.koinApplication
import org.koin.plugin.module.dsl.koinApplication

object Counter {
    var singleCtor = 0
    var factoryCtor = 0
    fun reset() { singleCtor = 0; factoryCtor = 0 }
}

class SingleFromFun
class FactoryFromFun

class Shared

@Module
class SharedModule {
    @Single
    fun shared(): Shared = Shared()
}

@Module(includes = [SharedModule::class], createdAtStart = true)
class EagerModule {
    @Single
    fun singleFromFun(): SingleFromFun { Counter.singleCtor++; return SingleFromFun() }

    @Factory
    fun factoryFromFun(): FactoryFromFun { Counter.factoryCtor++; return FactoryFromFun() }
}

@KoinApplication(modules = [EagerModule::class])
object EagerApp

private fun check(label: String, app: org.koin.core.KoinApplication): String? {
    app.createEagerInstances()

    if (Counter.singleCtor != 1) return "FAIL [$label]: unflagged @Single not eagerly initialized by its module (singleCtor=${Counter.singleCtor})"
    if (Counter.factoryCtor != 0) return "FAIL [$label]: @Factory was created at start (factoryCtor=${Counter.factoryCtor})"

    val koin = app.koin
    koin.get<SingleFromFun>()
    if (Counter.singleCtor != 1) return "FAIL [$label]: @Single re-instantiated on get<>() (singleCtor=${Counter.singleCtor})"

    koin.get<FactoryFromFun>()
    if (Counter.factoryCtor != 1) return "FAIL [$label]: @Factory missing after get<>() (factoryCtor=${Counter.factoryCtor})"
    return null
}

fun box(): String {
    Counter.reset()
    check("module()", koinApplication { modules(EagerModule().module()) })?.let { return it }

    Counter.reset()
    check("koinApplication<EagerApp>()", koinApplication<EagerApp> { })?.let { return it }

    return "OK"
}
