// RUN_PIPELINE_TILL: BACKEND
// `@Scope` with no definition annotation is a scoped definition since 1.3.0, except where that
// cannot be what the code means, or cannot be built. Those keep KOIN-W016: without it the
// definition is missing only at runtime.
//
// koin-core-viewmodel and androidx aren't on the test classpath: the stubs have the real FqNames.
//
// EXPECTED: one KOIN-W016 per declaration of the first block, with its cause: a ViewModel (direct
// or inherited), a Worker, a function returning a ViewModel, a class Koin cannot build (no primary
// or @Inject constructor, inner class), a function whose @Scope names no scope. None for the second
// block: a plain @Scope-only class or function (a scoped definition), @Scope plus a definition
// annotation, @Scope on an interface or abstract class.

// FILE: viewmodel.kt
package androidx.lifecycle

abstract class ViewModel

// FILE: worker.kt
package androidx.work

abstract class ListenableWorker

// FILE: test.kt
package testpkg

import androidx.lifecycle.ViewModel
import androidx.work.ListenableWorker
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class SessionScope
class SessionClock
class Dep

abstract class BaseViewModel : ViewModel()

@Scope(SessionScope::class)
class DirectViewModel : ViewModel()

@Scope(name = "session")
class InheritedViewModel : BaseViewModel()

@Scope(SessionScope::class)
class SessionWorker : ListenableWorker()

class ProvidedViewModel : BaseViewModel()

@Scope(SessionScope::class)
fun providedViewModel(): ProvidedViewModel = ProvidedViewModel()

@Scope(SessionScope::class)
class NoPrimaryConstructor {
    constructor(dep: Dep)
}

class Outer {
    @Scope(SessionScope::class)
    inner class Inner
}

@Module
@ComponentScan
class AppModule {
    @Scope
    fun noScope(): Dep = Dep()
}

// Second block: no warning.

@Scope(SessionScope::class)
class SessionCache

@Scope(SessionScope::class)
fun sessionClock(): SessionClock = SessionClock()

@Scope(SessionScope::class)
@Scoped
class ScopedSessionData

@Scope(SessionScope::class)
@Factory
class SessionPresenter

@Scope(SessionScope::class)
interface SessionStore

@Scope(SessionScope::class)
abstract class BaseSessionData

/* GENERATED_FIR_TAGS: classDeclaration, classReference, functionDeclaration, inner, interfaceDeclaration,
secondaryConstructor, stringLiteral */
