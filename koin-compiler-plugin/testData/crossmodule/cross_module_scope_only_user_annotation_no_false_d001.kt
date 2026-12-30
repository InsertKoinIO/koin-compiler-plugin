// RUN_PIPELINE_TILL: BACKEND
// `@Scope` alone next to an annotation of the user's own that has the short name of a Koin
// annotation: a Dagger-style `@ActivityScope` from `legacy.di`, not
// `org.koin.android.annotation.ActivityScope`. Koin does not know it, so `@Scope` alone still
// decides: the library's IR makes LibData a scoped definition (no KOIN-W016), and the app's
// @ComponentScan must see it.
//
// EXPECTED: empty .errors.txt.

// MODULE: lib
// FILE: legacy/di/ActivityScope.kt
package legacy.di

annotation class ActivityScope

// FILE: lib/Lib.kt
package lib

import legacy.di.ActivityScope
import org.koin.core.annotation.Scope

class LibScope

@ActivityScope
@Scope(LibScope::class)
class LibData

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
