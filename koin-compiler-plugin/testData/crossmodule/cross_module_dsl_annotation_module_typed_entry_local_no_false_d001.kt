// RUN_PIPELINE_TILL: BACKEND
// Same as `typed_entry`, with the @Module declared next to the entry point but outside its closure.
//
// EXPECTED: nothing.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

interface PaymentGateway

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.PaymentGateway
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single
import org.koin.plugin.module.dsl.startKoin

class CheckoutService(val gateway: PaymentGateway)

class StripeGateway : PaymentGateway

@Module
class PaymentsModule {
    @Singleton
    fun gateway(): PaymentGateway = StripeGateway()
}

val appModule = module {
    includes(PaymentsModule().module())
    single<CheckoutService>()
}

@Module
class AppModule

@KoinApplication(modules = [AppModule::class])
class CheckoutApp

fun main() {
    startKoin<CheckoutApp> { modules(appModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, interfaceDeclaration,
lambdaLiteral, primaryConstructor, propertyDeclaration */
