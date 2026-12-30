// RUN_PIPELINE_TILL: BACKEND
// The typed entry point verifies its own closure: what the DSL modules of its lambda load counts too.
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
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single
import org.koin.plugin.module.dsl.startKoin

class CheckoutService(val gateway: PaymentGateway)

val appModule = module {
    includes(networkModule, PaymentsModule().module())
}

@Singleton
class Checkout(val gateway: PaymentGateway)

@Module
@ComponentScan("app")
class AppModule

@KoinApplication(modules = [AppModule::class])
class CheckoutApp

fun main() {
    val koin = startKoin<CheckoutApp> { modules(appModule) }.koin
    koin.get<PaymentGateway>()
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, interfaceDeclaration,
lambdaLiteral, localProperty, primaryConstructor, propertyDeclaration, stringLiteral */
