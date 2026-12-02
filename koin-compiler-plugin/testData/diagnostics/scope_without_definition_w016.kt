// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// `@Scope` with no definition annotation declares nothing with the Compiler Plugin (KSP makes it a
// `scoped` definition). Without a warning the definition is missing only at runtime.
//
// EXPECTED: one KOIN-W016 per @Scope-only class (typed, named, bare), top-level function and
// @Module function. None for @Scope plus a definition annotation, or for @Scope on an interface or
// abstract class.
package testpkg

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class SessionScope
class SessionClock
class SessionTicker

@Scope(SessionScope::class)
class SessionCache

@Scope(name = "session")
class NamedSessionData

@Scope
class BareScopeData

@Scope(SessionScope::class)
fun sessionTicker(): SessionTicker = SessionTicker()

@Module
@ComponentScan
class AppModule {
    @Scope(SessionScope::class)
    fun sessionClock(): SessionClock = SessionClock()
}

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

/* GENERATED_FIR_TAGS: classDeclaration, classReference, functionDeclaration, interfaceDeclaration, stringLiteral */
