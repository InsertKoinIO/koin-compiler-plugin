// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone on a class whose constructor has an `@Inject` that is not JSR-330 (Guice,
// kotlin-inject, or the user's own): Koin does not know it, so `@Scope` alone decides. The
// library's IR makes LibData a scoped definition (no KOIN-W016), and the app's @ComponentScan
// must see it.
//
// EXPECTED: empty .errors.txt.

// MODULE: lib
// FILE: legacy/di/Inject.kt
package legacy.di

annotation class Inject

// FILE: lib/Lib.kt
package lib

import legacy.di.Inject
import org.koin.core.annotation.Scope

class LibScope

@Scope(LibScope::class)
class LibData @Inject constructor()

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.LibData
import lib.LibScope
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
class NeedsLib(val data: LibData)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: annotationDeclaration, classDeclaration, classReference, collectionLiteral, functionDeclaration,
lambdaLiteral, objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
