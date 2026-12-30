// RUN_PIPELINE_TILL: BACKEND
// `modules(X().module())` verifies X's graph by itself, and the call site is checked after it: the module
// whose definitions can't be seen is named once.
//
// EXPECTED: one KOIN-W008, no KOIN-D002 for lib.PaymentGateway.

// MODULE: lib
// OMIT_SCAN_COMPLETION_MARKERS
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

interface PaymentGateway

class Known

@Module
class OtherModule {
    @Singleton
    fun known(): Known = Known()
}

@Module
@ComponentScan("lib")
class PaymentsModule

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.OtherModule
import lib.PaymentGateway
import lib.PaymentsModule
import lib.module
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

val appModule = module {
    single<Local>()
}

class Local

fun main() {
    val koin = startKoin { modules(appModule, PaymentsModule().module(), OtherModule().module()) }.koin
    koin.get<PaymentGateway>()
}

/* GENERATED_FIR_TAGS: classDeclaration, functionDeclaration, interfaceDeclaration, lambdaLiteral, localProperty,
propertyDeclaration, stringLiteral */
