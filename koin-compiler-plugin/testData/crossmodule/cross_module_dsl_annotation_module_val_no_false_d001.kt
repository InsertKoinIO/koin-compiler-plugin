// RUN_PIPELINE_TILL: BACKEND
// `val x = X().module()` is a module of its own whose content is X.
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

import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class HttpClient

val networkModule = module {
    single<HttpClient>()
}

// MODULE: app(lib, network)
// FILE: app/App.kt
package app

import lib.PaymentGateway
import lib.PaymentsModule
import lib.module
import network.networkModule
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway)

val paymentsModule = PaymentsModule().module()

val appModule = module {
    includes(networkModule, paymentsModule)
    single<CheckoutService>()
}

fun main() {
    startKoin { modules(appModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, primaryConstructor,
propertyDeclaration, stringLiteral */
