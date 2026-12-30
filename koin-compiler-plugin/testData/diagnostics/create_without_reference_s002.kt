// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// create() is a stub the plugin rewrites from its `::constructor` / `::function` argument. With an
// anonymous function or a value it cannot, and the stub throws when the definition is resolved (GH #148:
// silent on Kotlin 2.5 before the plugin read its reference shape).
//
// EXPECTED: KOIN-S002 on each create() the plugin leaves untransformed, none on create(::Repository).
package testpkg

import org.koin.dsl.module
import org.koin.plugin.module.dsl.create

class Repository
class Service
class Client

val clientConstructor: () -> Client = ::Client

val appModule = module {
    single { create(::Repository) }
    single { create(fun(): Service = Service()) }
    single { create(clientConstructor) }
}

/* GENERATED_FIR_TAGS: callableReference, classDeclaration, functionalType, lambdaLiteral, propertyDeclaration */
