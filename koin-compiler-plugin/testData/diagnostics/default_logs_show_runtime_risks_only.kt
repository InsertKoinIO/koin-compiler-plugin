// DISABLE_USER_LOGS
// RUN_PIPELINE_TILL: BACKEND
// A default build (userLogs off) shows only the warnings that flag a runtime risk. What compile
// safety could not follow is a note for userLogs: a module stored `by lazy` (KOIN-W015), a module
// function choosing a module at runtime (W011), activityViewModel with no creator in view (W010).
//
// koin-android and androidx aren't on the test classpath: the stubs below have the real FqNames.
//
// EXPECTED: KOIN-W016, W017 shown; W010, W011, W015 at INFO (.locations.txt). No "notes hidden" line.

// FILE: stub.kt
package org.koin.androidx.viewmodel.ext.android

import org.koin.core.parameter.ParametersHolder

inline fun <reified T : Any> activityViewModel(
    noinline parameters: (() -> ParametersHolder)? = null,
): Lazy<T> = lazy { TODO() }

// FILE: viewmodel.kt
package androidx.lifecycle

abstract class ViewModel

// FILE: test.kt
package testpkg

import androidx.lifecycle.ViewModel
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Factory
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.core.context.startKoin
import org.koin.core.module.Module as KoinModule
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

class SessionScope
class Repository
class LocalClock
class RemoteClock

@Module
@ComponentScan("testpkg")
class TestModule

@Factory
class MyViewModel(@InjectedParam val url: String)

// `@Scope` alone is a scoped definition, but not on a ViewModel: that stays a runtime risk.
@Scope(SessionScope::class)
class SessionViewModel : ViewModel()

@Scoped
class OrphanCache

val lazyModule by lazy {
    module { single<Repository>() }
}

val localModule = module { single<LocalClock>() }
val remoteModule = module { single<RemoteClock>() }

fun clockModule(local: Boolean): KoinModule = if (local) localModule else remoteModule

fun main() {
    startKoin { modules(TestModule().module(), lazyModule, clockModule(true)) }
}

fun fragment() {
    val viewModel = activityViewModel<MyViewModel>()
}

/* GENERATED_FIR_TAGS: classDeclaration, classReference, functionDeclaration, functionalType, ifExpression, inline,
lambdaLiteral, localProperty, noinline, nullableType, primaryConstructor, propertyDeclaration, propertyDelegate, reified,
stringLiteral, typeConstraint, typeParameter */
