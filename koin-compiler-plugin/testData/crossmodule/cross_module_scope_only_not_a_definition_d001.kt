// RUN_PIPELINE_TILL: BACKEND
// What `@Scope` alone does NOT export from a library: a marker (`@Scope` with no argument, a class
// that is its own scope) and a ViewModel. A hint for any of them would make the app register a
// definition the library says it does not generate, and hide the KOIN-D001 below.
//
// EXPECTED: one KOIN-D001 per consumer in the app, and the library's KOIN-W016 for its ViewModel.

// MODULE: lib
// FILE: androidx/lifecycle/ViewModel.kt
package androidx.lifecycle

abstract class ViewModel

// FILE: lib/Lib.kt
package lib

import androidx.lifecycle.ViewModel
import org.koin.core.annotation.Scope

class LibScope

@Scope
class BareMarker

@Scope(SelfScope::class)
class SelfScope

abstract class BaseViewModel : ViewModel()

@Scope(LibScope::class)
class LibViewModel : BaseViewModel()

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.BareMarker
import lib.LibScope
import lib.LibViewModel
import lib.SelfScope
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.core.annotation.Single
import org.koin.plugin.module.dsl.startKoin

@Module
@ComponentScan("lib", "app")
class AppModule

@Single
class NeedsMarker(val marker: BareMarker)

@Single
class NeedsSelf(val self: SelfScope)

@Scope(LibScope::class)
@Scoped
class NeedsViewModel(val viewModel: LibViewModel)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
