// RUN_PIPELINE_TILL: BACKEND
// A typed entry point counts the DSL modules of its lambda as providers: a leaked `.bind(...)` hid the
// missing type there too.
//
// EXPECTED: KOIN-D001 and KOIN-D002 for lib.PaymentGateway. Nothing loads PaymentsModule.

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
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.plugin.module.dsl.startKoin

@Singleton
class CheckoutService(val gateway: PaymentGateway)

@Module
@ComponentScan("app")
class AppModule

@KoinApplication(modules = [AppModule::class])
class MyApp

fun main() {
    val koin = startKoin<MyApp> { modules(networkModule) }.koin
    koin.get<PaymentGateway>()
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, interfaceDeclaration,
lambdaLiteral, localProperty, primaryConstructor, propertyDeclaration, stringLiteral */
