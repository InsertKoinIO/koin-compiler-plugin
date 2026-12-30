// A local provider of the same type in a SCOPE doesn't replace a scanned dependency function at
// root: both are registered, as two local definitions would be.
//
// `lib` provides Tracker and Counter at root; `app` provides them in a named and a typed scope.
// A (type, qualifier) "local wins" check dropped the root ones: compile safety counted the scoped
// provider as root, so the build was green and the root get() threw NoDefinitionFoundException.

// MODULE: lib
// FILE: lib/Tracker.kt
package lib

import org.koin.core.annotation.Singleton

interface Tracker
interface Counter

class RootTracker : Tracker
class RootCounter : Counter

@Singleton
fun provideRootTracker(): Tracker = RootTracker()

@Singleton
fun provideRootCounter(): Counter = RootCounter()

// MODULE: app(lib)
// FILE: app/Session.kt
package app

import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class Session

class SessionTracker : lib.Tracker
class SessionCounter : lib.Counter

@Scope(name = "session")
@Scoped
fun provideSessionTracker(): lib.Tracker = SessionTracker()

@Scope(Session::class)
@Scoped
fun provideSessionCounter(): lib.Counter = SessionCounter()

// FILE: appmodule.kt
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

@Module
@ComponentScan("lib", "app")
class AppModule

// FILE: test.kt
import app.Session
import app.SessionCounter
import app.SessionTracker
import lib.Counter
import lib.RootCounter
import lib.RootTracker
import lib.Tracker
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication

fun box(): String {
    val koin = koinApplication {
        modules(AppModule().module())
    }.koin

    val rootTracker = koin.getOrNull<Tracker>()
    if (rootTracker !is RootTracker) return "FAIL: root Tracker = $rootTracker"
    val rootCounter = koin.getOrNull<Counter>()
    if (rootCounter !is RootCounter) return "FAIL: root Counter = $rootCounter"

    val sessionTracker = koin.createScope("s1", named("session")).get<Tracker>()
    if (sessionTracker !is SessionTracker) return "FAIL: session Tracker = $sessionTracker"
    val sessionCounter = koin.createScope<Session>("s2").get<Counter>()
    return if (sessionCounter is SessionCounter) "OK" else "FAIL: session Counter = $sessionCounter"
}
