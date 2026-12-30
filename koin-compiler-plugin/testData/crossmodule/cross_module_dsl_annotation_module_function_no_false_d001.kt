// RUN_PIPELINE_TILL: BACKEND
// `fun x() = X().module()` loads what it returns, declared in the library or in the app. A computed
// property and a private helper of the module do too.
//
// EXPECTED: nothing.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

interface PaymentGateway

@Singleton
class StripeGateway : PaymentGateway

@Module
@ComponentScan("lib")
class PaymentsModule

// MODULE: network(lib)
// FILE: network/Network.kt
package network

import lib.PaymentsModule
import lib.module
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class HttpClient

val networkModule = module {
    single<HttpClient>()
}

fun paymentsModule() = PaymentsModule().module()

// MODULE: app(lib, network)
// FILE: app/App.kt
package app

import lib.PaymentGateway
import lib.PaymentsModule
import lib.module
import network.networkModule
import network.paymentsModule
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway)

fun localPaymentsModule() = PaymentsModule().module()

val appModule = module {
    includes(networkModule, paymentsModule())
    single<CheckoutService>()
}

val otherModule = module {
    includes(networkModule, localPaymentsModule())
    single<CheckoutService>()
}

val computedPaymentsModule: Module get() = PaymentsModule().module()

val computedModule = module {
    includes(computedPaymentsModule)
    single<CheckoutService>()
}

private fun Module.payments() {
    includes(PaymentsModule().module())
}

val helperModule = module {
    payments()
    single<CheckoutService>()
}

fun main() {
    startKoin { modules(appModule) }
}

fun other() {
    startKoin { modules(otherModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, primaryConstructor,
propertyDeclaration, stringLiteral */

fun computed() {
    startKoin { modules(computedModule) }
}

fun helper() {
    startKoin { modules(helperModule) }
}
