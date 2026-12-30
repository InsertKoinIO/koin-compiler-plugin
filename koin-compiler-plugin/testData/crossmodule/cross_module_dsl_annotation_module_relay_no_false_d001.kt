// RUN_PIPELINE_TILL: BACKEND
// `network` is off the app's classpath: `feature` relays its hints, and must relay the annotation
// module it includes with them.
//
// EXPECTED: nothing.

// MODULE: payments
// FILE: payments/Payments.kt
package payments

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

interface PaymentGateway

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

// MODULE: app(feature, payments)
// FILE: app/App.kt
package app

import feature.featureModule
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single
import payments.PaymentGateway

class CheckoutService(val gateway: PaymentGateway)

val appModule = module {
    includes(featureModule)
    single<CheckoutService>()
}

fun main() {
    startKoin { modules(appModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, primaryConstructor,
propertyDeclaration, stringLiteral */
