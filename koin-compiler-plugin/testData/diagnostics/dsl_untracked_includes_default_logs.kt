// DISABLE_USER_LOGS
// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// dsl_untracked_includes_w012 in a default build (userLogs off). Both KOIN-W012 are hidden, yet the
// false KOIN-W001/D001 they cause still show: one trailing line must point at the hidden notes.
//
// EXPECTED: both KOIN-D001 and KOIN-W001, no KOIN-W012 (INFO, see .locations.txt), one "2 notes
// hidden" line naming userLogs.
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
