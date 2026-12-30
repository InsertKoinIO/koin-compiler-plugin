// RUN_PIPELINE_TILL: BACKEND
// A `@Scope`-only ViewModel class of a library is not a definition (KOIN-W016 in the library),
// so the library must not export a hint for it. Here the app cannot check that itself: the class
// inherits androidx.lifecycle.ViewModel through a base class of a module the app does not depend
// on (`app` sees `lib` only, as with an `implementation` dependency). Only the library's own
// decision not to export keeps the KOIN-D001 below.
//
// EXPECTED: the library's KOIN-W016, and KOIN-D001 for lib.LibViewModel in the app.

// MODULE: base
// FILE: androidx/lifecycle/ViewModel.kt
package androidx.lifecycle

abstract class ViewModel

// FILE: base/BaseViewModel.kt
package base

import androidx.lifecycle.ViewModel

abstract class BaseViewModel : ViewModel()

// MODULE: lib(base)
// FILE: lib/Lib.kt
package lib

import base.BaseViewModel
import org.koin.core.annotation.Scope

class LibScope

@Scope(LibScope::class)
class LibViewModel : BaseViewModel()

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.LibScope
import lib.LibViewModel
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
class NeedsViewModel(val viewModel: LibViewModel)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
