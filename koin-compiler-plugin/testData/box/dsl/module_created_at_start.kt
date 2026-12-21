// FILE: test.kt
// Regression test for koin#2477, DSL shape: `module(createdAtStart = true) { single<T>() }`
// must make eager the singletons declared with the plugin's `single<T>()`, which carry no
// `createdAtStart` of their own. Requires koin-core 4.3 or later (fails on 4.2.x with
// `singleCtor=0`).
//
// Negative control: `factory<T>()` in the same module is NOT created by
// `createEagerInstances()`, so the module flag cannot be read as "everything is eager".
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single

object Counter {
    var singleCtor = 0
    var factoryCtor = 0
}

class EagerSingle { init { Counter.singleCtor++ } }
class NotEagerFactory { init { Counter.factoryCtor++ } }

val eagerModule = module(createdAtStart = true) {
    single<EagerSingle>()
    factory<NotEagerFactory>()
}

fun box(): String {
    val app = koinApplication { modules(eagerModule) }
    app.createEagerInstances()

    if (Counter.singleCtor != 1) return "FAIL: single<T>() not eagerly initialized by its module (singleCtor=${Counter.singleCtor})"
    if (Counter.factoryCtor != 0) return "FAIL: factory<T>() was created at start (factoryCtor=${Counter.factoryCtor})"

    val koin = app.koin
    koin.get<EagerSingle>()
    if (Counter.singleCtor != 1) return "FAIL: single<T>() re-instantiated on get<>() (singleCtor=${Counter.singleCtor})"

    koin.get<NotEagerFactory>()
    if (Counter.factoryCtor != 1) return "FAIL: factory<T>() missing after get<>() (factoryCtor=${Counter.factoryCtor})"

    return "OK"
}
