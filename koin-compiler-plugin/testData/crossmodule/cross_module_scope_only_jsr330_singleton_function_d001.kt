// RUN_PIPELINE_TILL: BACKEND
// `@Scope` next to a JSR-330 `@Singleton` on a library function: `@Singleton` decides the
// definition type, so this is not a `@Scope`-only scoped definition and the library must not
// export a `definition_function_scoped` hint for it. A hint would make the app count
// `lib.LibThing` as provided in `LibScope`, while the library generates no scoped definition.
//
// EXPECTED: KOIN-D001 for lib.LibThing in the app.

// MODULE: lib
// FILE: jakarta/inject/Singleton.kt
package jakarta.inject

annotation class Singleton

// FILE: lib/Lib.kt
package lib

import jakarta.inject.Singleton
import org.koin.core.annotation.Scope

class LibScope

class LibThing

@Scope(LibScope::class)
@Singleton
fun libThing(): LibThing = LibThing()

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.LibScope
import lib.LibThing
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
class NeedsThing(val thing: LibThing)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: annotationDeclaration, classDeclaration, classReference, collectionLiteral, functionDeclaration,
lambdaLiteral, objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
