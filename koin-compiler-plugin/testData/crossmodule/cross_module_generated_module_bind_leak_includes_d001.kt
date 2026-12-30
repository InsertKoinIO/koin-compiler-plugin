// RUN_PIPELINE_TILL: BACKEND
// On JVM, the definitions of an @Module with `includes` are generated in the member `__koinOwnModule`,
// not in `fun T.module()`: their `.bind(...)` calls must not leak onto the last DSL definition either. An
// open class gets a suffixed member name.
//
// EXPECTED: KOIN-D001 for lib.PaymentGateway and lib.Ledger. Nothing loads their modules.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class HttpClient

val networkModule = module {
    single<HttpClient>()
}

interface PaymentGateway

@Singleton
class StripeGateway : PaymentGateway

@Module
class LeafModule

@Module(includes = [LeafModule::class])
@ComponentScan("lib")
class PaymentsModule

interface Ledger

class FileLedger : Ledger

@Module(includes = [LeafModule::class])
open class LedgerModule {
    @Singleton(binds = [Ledger::class])
    fun ledger(): FileLedger = FileLedger()
}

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

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, interfaceDeclaration,
lambdaLiteral, primaryConstructor, propertyDeclaration, stringLiteral */
