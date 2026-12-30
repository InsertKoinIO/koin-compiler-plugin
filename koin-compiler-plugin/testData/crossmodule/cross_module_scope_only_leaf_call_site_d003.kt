// RUN_PIPELINE_TILL: BACKEND
// A leaf module (no Koin entry point) resolves two library classes the app's typed graph never
// loads: nothing scans `lib`. Both calls fail at runtime.
//
// `@Scope` alone: the leaf defers the call site to the app, which reports it. `@Scope` + `@Scoped`:
// the leaf accepts the call site because the class carries a definition annotation, and nothing
// is reported. This test pins the difference: `@Scope` alone is the stricter of the two here, and
// must not become silent.
//
// EXPECTED: KOIN-D003 for lib.AloneTarget only.

// MODULE: lib
// FILE: lib/Lib.kt
package lib

import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class LibScope

@Scope(LibScope::class)
class AloneTarget

@Scope(LibScope::class)
@Scoped
class PairTarget

// MODULE: leaf(lib)
// FILE: leaf/Leaf.kt
package leaf

import lib.AloneTarget
import lib.PairTarget
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

class Reader : KoinComponent {
    val alone: AloneTarget = get()
    val pair: PairTarget = get()
}

// MODULE: app(leaf, lib)
// FILE: app/App.kt
package app

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import org.koin.plugin.module.dsl.startKoin

@Module
@ComponentScan("app")
class AppModule

@Single
class AppThing

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, propertyDeclaration, stringLiteral */
