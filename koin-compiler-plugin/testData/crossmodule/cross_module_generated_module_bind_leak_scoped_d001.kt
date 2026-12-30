// RUN_PIPELINE_TILL: BACKEND
// A @Scoped definition is generated one lambda deeper, inside `scope { }`: its `.bind(...)` must not leak
// onto the last DSL definition either.
//
// EXPECTED: KOIN-D001 for lib.PaymentGateway and lib.Ledger. Nothing loads PaymentsModule.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class HttpClient

val networkModule = module {
    single<HttpClient>()
}

class SessionScope

interface PaymentGateway

@Scope(SessionScope::class)
@Scoped
class StripeGateway : PaymentGateway

interface Ledger

@Scope(name = "session")
@Scoped
class FileLedger : Ledger

@Module
@ComponentScan("lib")
class PaymentsModule

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.Ledger
import lib.PaymentGateway
import lib.networkModule
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway, val ledger: Ledger)

val appModule = module {
    includes(networkModule)
    single<CheckoutService>()
}

fun runApp() {
    koinApplication { modules(appModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, functionDeclaration, interfaceDeclaration, lambdaLiteral,
primaryConstructor, propertyDeclaration, stringLiteral */
