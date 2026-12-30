// RUN_PIPELINE_TILL: BACKEND
// The library declares a DSL module and a @Module class, and the app loads both, through includes() and
// through listOf(). The binds of PaymentsModule must count because it is loaded, not because they leaked
// onto networkModule's last definition (GH #160).
//
// EXPECTED: nothing.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class HttpClient

val networkModule = module {
    single<HttpClient>()
}

interface PaymentGateway

@Singleton
class StripeGateway : PaymentGateway

@Module
class LeafModule

@Module(includes = [LeafModule::class])
@ComponentScan("lib")
class PaymentsModule

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.PaymentGateway
import lib.PaymentsModule
import lib.module
import lib.networkModule
import org.koin.core.context.startKoin
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway)

val includingModule = module {
    includes(networkModule, PaymentsModule().module())
    single<CheckoutService>()
}

val listedModule = module {
    single<CheckoutService>()
}

fun main() {
    val koin = startKoin { modules(includingModule) }.koin
    koin.get<PaymentGateway>()
}

fun listed() {
    koinApplication { modules(listOf(networkModule, listedModule, PaymentsModule().module())) }
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, interfaceDeclaration,
lambdaLiteral, localProperty, primaryConstructor, propertyDeclaration, stringLiteral */
