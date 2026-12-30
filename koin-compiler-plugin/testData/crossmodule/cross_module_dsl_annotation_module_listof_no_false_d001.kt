// RUN_PIPELINE_TILL: BACKEND
// `X().module()` inside a `listOf(...)` given to `modules()` loads X like the plain argument does.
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

val appModule = module {
    single<CheckoutService>()
}

fun main() {
    val koin = startKoin { modules(listOf(networkModule, appModule, PaymentsModule().module())) }.koin
    koin.get<PaymentGateway>()
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, localProperty,
primaryConstructor, propertyDeclaration, stringLiteral */
