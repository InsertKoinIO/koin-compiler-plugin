// RUN_PIPELINE_TILL: BACKEND
// Both branches count as loaded, the annotation module included: the choice is disclosed.
//
// EXPECTED: KOIN-W011, no KOIN-D001.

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

fun gatewayModule(live: Boolean) = if (live) PaymentsModule().module() else networkModule

val appModule = module {
    includes(gatewayModule(true))
    single<CheckoutService>()
}

fun main() {
    startKoin { modules(appModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, ifExpression, interfaceDeclaration, lambdaLiteral,
primaryConstructor, propertyDeclaration, stringLiteral */
