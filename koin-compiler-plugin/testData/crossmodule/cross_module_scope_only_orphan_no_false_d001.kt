// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone in a library that no local @ComponentScan covers: the app's @ComponentScan sees the
// class and the top-level function as providers in their scope. Before 1.3.0 the library exported
// nothing for them, so the app got a KOIN-D001 per consumer (and the library a KOIN-W016 each).
//
// EXPECTED: empty .errors.txt.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Scope

class LibScope
class LibClock

@Scope(LibScope::class)
class LibData

@Scope(name = "session")
class LibSession

@Scope(LibScope::class)
fun libClock(): LibClock = LibClock()

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.LibClock
import lib.LibData
import lib.LibScope
import lib.LibSession
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.plugin.module.dsl.startKoin

@Module
@ComponentScan("lib", "app")
class AppModule

@Scope(LibScope::class)
@Scoped
class NeedsLib(val data: LibData, val clock: LibClock)

@Scope(name = "session")
@Scoped
class NeedsSession(val session: LibSession)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
