// RUN_PIPELINE_TILL: BACKEND
// The loaded @Module is off the app's classpath, and so are its definitions: a missing type may come
// from it.
//
// EXPECTED: KOIN-W008 naming payments.PaymentsModule, no KOIN-D001 and no KOIN-D002.

// MODULE: api
// FILE: api/Api.kt
package api

interface PaymentGateway

// MODULE: payments(api)
// FILE: payments/Payments.kt
package payments

import api.PaymentGateway
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

@Singleton
class StripeGateway : PaymentGateway

@Module
@ComponentScan("payments")
class PaymentsModule

// MODULE: network(payments)
// FILE: network/Network.kt
package network

import org.koin.dsl.module
import org.koin.plugin.module.dsl.single
import payments.PaymentsModule
import payments.module

class HttpClient

val networkModule = module {
    includes(PaymentsModule().module())
    single<HttpClient>()
}

// MODULE: feature(network)
// FILE: feature/Feature.kt
package feature

import network.networkModule
import org.koin.dsl.module

val featureModule = module { includes(networkModule) }

// MODULE: app(feature, api)
// FILE: app/App.kt
package app

import api.PaymentGateway
import feature.featureModule
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway)

val appModule = module {
    includes(featureModule)
    single<CheckoutService>()
}

fun main() {
    val koin = startKoin { modules(appModule) }.koin
    koin.get<PaymentGateway>()
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, localProperty,
primaryConstructor, propertyDeclaration, stringLiteral */
