// RUN_PIPELINE_TILL: BACKEND
// Same graph as `hidden_w008`, but nothing is missing without the hidden module: an ordinary
// `implementation` chain must not warn on every build.
//
// EXPECTED: nothing.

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
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway)

class LocalGateway : PaymentGateway

val appModule = module {
    includes(featureModule)
    single<LocalGateway>() bind PaymentGateway::class
    single<CheckoutService>()
}

fun main() {
    startKoin { modules(appModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, functionDeclaration, interfaceDeclaration, lambdaLiteral,
outProjection, primaryConstructor, propertyDeclaration, stringLiteral */
