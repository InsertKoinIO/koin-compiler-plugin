// RUN_PIPELINE_TILL: BACKEND
// A definition annotation next to `@Scope` decides the definition: `@Factory` + `@Scope` on a
// @Module function is a factory in that scope, whatever `@Scope` alone means. The app must count
// it even when the library exported no `moduledef_*` hint for it, which is the case for a function
// with an implicit return type and for a function the @Module class inherits.
//
// Only a function whose `scoped` type comes from `@Scope` alone needs that hint as a proof.
//
// EXPECTED: empty .errors.txt.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Factory
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Single

class LibScope

class LibClock

class LibTimer

class LibLedger

open class BaseModule {
    @Factory
    @Scope(LibScope::class)
    fun libTimer(): LibTimer = LibTimer()
}

@Module
class LibModule : BaseModule() {
    @Factory
    @Scope(LibScope::class)
    fun libClock() = LibClock()

    @Single
    @Scope(LibScope::class)
    fun libLedger() = LibLedger()
}

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.LibClock
import lib.LibLedger
import lib.LibModule
import lib.LibScope
import lib.LibTimer
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.plugin.module.dsl.startKoin

@Module(includes = [LibModule::class])
@ComponentScan("app")
class AppModule

@Scope(LibScope::class)
@Scoped
class NeedsLib(val clock: LibClock, val timer: LibTimer, val ledger: LibLedger)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
