// RUN_PIPELINE_TILL: BACKEND
// A library module containing both a DSL module and an @Module class must not attach the
// @Module's generated `.bind(...)` calls onto the last collected DSL definition.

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
@ComponentScan("lib")
class PaymentsModule

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.PaymentGateway
import lib.networkModule
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway)

val appModule = module {
    includes(networkModule)
    single<CheckoutService>()
}

fun runApp() {
    val koin = koinApplication {
        modules(appModule)
    }.koin
    koin.get<PaymentGateway>()
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, localProperty,
primaryConstructor, propertyDeclaration, stringLiteral */
