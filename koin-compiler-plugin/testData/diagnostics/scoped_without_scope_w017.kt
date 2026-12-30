// RUN_PIPELINE_TILL: BACKEND
// FILE: test.kt
// `@Scoped` with no scope has nowhere to go: no `scope { }` block takes it and `Module` has no
// scoped builder, so the definition is dropped and is missing only at runtime.
//
// EXPECTED: one KOIN-W017 per @Scoped class with no scope (no @Scope, bare @Scope, empty name),
// top-level function and @Module function. None when a typed or named scope is given.
package testpkg

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class SessionScope
class SessionClock
class SessionTicker

@Scoped
class OrphanCache

@Scope
@Scoped
class BareScopeCache

@Scope(name = "")
@Scoped
class EmptyNameCache

@Scoped
fun orphanTicker(): SessionTicker = SessionTicker()

@Module
@ComponentScan
class AppModule {
    @Scoped
    fun orphanClock(): SessionClock = SessionClock()
}

@Scope(SessionScope::class)
@Scoped
class SessionCache

@Scope(name = "session")
@Scoped
class NamedSessionCache

/* GENERATED_FIR_TAGS: classDeclaration, classReference, functionDeclaration, stringLiteral */
