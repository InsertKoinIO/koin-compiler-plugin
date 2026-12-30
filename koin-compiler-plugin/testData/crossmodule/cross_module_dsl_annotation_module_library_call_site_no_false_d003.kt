// RUN_PIPELINE_TILL: BACKEND
// A library call site is judged by the app, whose only modules come from dependencies.
//
// EXPECTED: KOIN-W013 for the DSL graph (nothing local to check), no KOIN-D003 for lib.PaymentGateway.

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

// MODULE: feature(lib)
// FILE: feature/Feature.kt
package feature

import lib.PaymentGateway
import org.koin.core.Koin

fun pay(koin: Koin) = koin.get<PaymentGateway>()

// MODULE: app(lib, network, feature)
// FILE: app/App.kt
package app

import lib.PaymentsModule
import lib.module
import network.networkModule
import org.koin.core.context.startKoin

fun main() {
    startKoin { modules(listOf(networkModule, PaymentsModule().module())) }
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, propertyDeclaration,
stringLiteral */
