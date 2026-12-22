// RUN_PIPELINE_TILL: BACKEND
// A scanned library function provides Clock; the scanning module's own SystemClock binds Clock too.
// Koin keeps a module's last mapping for a type, and the library function is registered first, so
// Clock resolves to SystemClock: SystemClock -> Ticker -> Clock (= SystemClock), a runtime cycle.
// EXPECTED: KOIN-D004. The cycle check must follow the same registration order.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Singleton

interface Clock

@Singleton
fun provideClock(): Clock = object : Clock {}

// MODULE: app(lib)
// FILE: app/App.kt
package app

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton
import org.koin.plugin.module.dsl.startKoin

@Singleton
class SystemClock(val ticker: Ticker) : lib.Clock

@Singleton
class Ticker(val clock: lib.Clock)

@Module
@ComponentScan("lib", "app")
class AppModule

@KoinApplication(modules = [AppModule::class])
object MainApplication

fun main() {
    startKoin<MainApplication> {}
}

/* GENERATED_FIR_TAGS: anonymousObjectExpression, classDeclaration, classReference, collectionLiteral,
functionDeclaration, interfaceDeclaration, lambdaLiteral, objectDeclaration, primaryConstructor, propertyDeclaration,
stringLiteral */
