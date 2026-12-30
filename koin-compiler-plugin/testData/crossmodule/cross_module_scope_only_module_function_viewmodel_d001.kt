// RUN_PIPELINE_TILL: BACKEND
// A `@Scope`-only @Module function returning a ViewModel is not a definition (KOIN-W016 in the
// library). The ViewModel inherits androidx.lifecycle.ViewModel through a base class of a module
// the app does not depend on (`app` sees `lib` only, as with an `implementation` dependency).
// `LibModule.module()` registers nothing for it, so `NeedsViewModel` fails at runtime.
//
// `libClock()` next to it is a scoped definition: the app must still see it.
//
// EXPECTED: the library's KOIN-W016, and KOIN-D001 for lib.LibViewModel in the app. Nothing for
// lib.LibClock.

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
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope

class LibScope

class LibViewModel : BaseViewModel()

class LibClock

@Module
class LibModule {
    @Scope(LibScope::class)
    fun libViewModel(): LibViewModel = LibViewModel()

    @Scope(LibScope::class)
    fun libClock(): LibClock = LibClock()
}

// MODULE: app(lib)
// FILE: app/App.kt
package app

import lib.LibClock
import lib.LibModule
import lib.LibScope
import lib.LibViewModel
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
class NeedsViewModel(val viewModel: LibViewModel)

@Scope(LibScope::class)
@Scoped
class NeedsClock(val clock: LibClock)

@KoinApplication(modules = [AppModule::class])
object MyApp

fun main() {
    startKoin<MyApp> {}
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, collectionLiteral, functionDeclaration, lambdaLiteral,
objectDeclaration, primaryConstructor, propertyDeclaration, stringLiteral */
