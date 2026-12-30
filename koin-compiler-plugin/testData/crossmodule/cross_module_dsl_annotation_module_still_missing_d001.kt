// RUN_PIPELINE_TILL: BACKEND
// Loading X must not hide what X does not provide.
//
// EXPECTED: KOIN-D001 and KOIN-D002 for lib.Audit, nothing for lib.PaymentGateway.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

interface Audit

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

import lib.Audit
import lib.PaymentGateway
import lib.PaymentsModule
import lib.module
import network.networkModule
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway, val audit: Audit)

val appModule = module {
    includes(networkModule, PaymentsModule().module())
    single<CheckoutService>()
}

fun main() {
    val koin = startKoin { modules(appModule) }.koin
    koin.get<Audit>()
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, localProperty,
primaryConstructor, propertyDeclaration, stringLiteral */
