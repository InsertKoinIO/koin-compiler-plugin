// RUN_PIPELINE_TILL: BACKEND
// PaymentsModule scans nothing the hints can show, and its plugin predates the completion marker: its
// definitions are unknown, not absent.
//
// EXPECTED: KOIN-W008 naming lib.PaymentsModule, no KOIN-D001.

// MODULE: lib
// OMIT_SCAN_COMPLETION_MARKERS
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

interface PaymentGateway

@Module
@ComponentScan("lib")
class PaymentsModule

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.PaymentGateway
import lib.PaymentsModule
import lib.module
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class CheckoutService(val gateway: PaymentGateway)

val appModule = module {
    includes(PaymentsModule().module())
    single<CheckoutService>()
}

fun main() {
    startKoin { modules(appModule) }
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, primaryConstructor,
propertyDeclaration, stringLiteral */
