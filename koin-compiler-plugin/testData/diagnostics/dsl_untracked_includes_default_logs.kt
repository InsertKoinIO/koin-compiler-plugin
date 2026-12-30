// DISABLE_USER_LOGS
// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// dsl_untracked_includes_w012 in a default build (userLogs off). The KOIN-W012 notes explain the false
// KOIN-W001/D001, and a failing build drops warnings: the notes come out at STRONG_WARNING.
//
// EXPECTED: same output as dsl_untracked_includes_w012: both KOIN-D001, both KOIN-W001 and both
// KOIN-W012. No "notes hidden" line.
package testpkg

import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class Repository
class Cache
class Service(val repo: Repository, val cache: Cache)

val dataModule = module { single<Repository>() }
val cacheModule = module { single<Cache>() }

fun Module.wire() {
    includes(cacheModule)
}

fun main() {
    startKoin {
        modules(module {
            includes(dataModule)
            wire()
            single<Service>()
        })
    }
}

/* GENERATED_FIR_TAGS: classDeclaration, funWithExtensionReceiver, functionDeclaration, lambdaLiteral,
primaryConstructor, propertyDeclaration */
