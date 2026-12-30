// `@Scope` alone on a class or top-level function of a library that no local @ComponentScan covers
// (an orphan): the library exports it with a FIR hint, and the app's @ComponentScan registers it.
//
// Golden `.fir.txt`: exactly ONE `definition_scoped` hint per class, the explicit pair included
// (two predicates match it), ONE `definition_function_scoped`, and none for `@Scope` with no
// argument or for a ViewModel. JVM tolerates a duplicated hint signature; KLIB does not.
//
// A class that is its own scope gets a hint here: this harness declares hints before
// `SelfScope::class` resolves (as `debugLogs = true` does). A default build exports none. Either
// way the app re-applies the rule on the resolved class and registers nothing for it.

// MODULE: lib
// FILE: androidx/lifecycle/ViewModel.kt
package androidx.lifecycle

abstract class ViewModel

// FILE: lib/Lib.kt
package lib

import androidx.lifecycle.ViewModel
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

class LibScope
class LibClock

@Scope(LibScope::class)
class TypedOnly

@Scope(name = "named")
class NamedOnly

@Scope(LibScope::class)
@Scoped
class ExplicitPair

@Scope
class BareMarker

@Scope(SelfScope::class)
class SelfScope

abstract class BaseViewModel : ViewModel()

@Scope(LibScope::class)
class LibViewModel : BaseViewModel()

@Scope(LibScope::class)
fun libClock(): LibClock = LibClock()

// MODULE: app(lib)
// FILE: appmodule.kt
import org.koin.core.annotation.Module
import org.koin.core.annotation.ComponentScan

@Module
@ComponentScan("lib")
class AppModule

// FILE: test.kt
import org.koin.dsl.koinApplication
import org.koin.core.qualifier.named
import lib.BareMarker
import lib.ExplicitPair
import lib.LibClock
import lib.LibScope
import lib.LibViewModel
import lib.NamedOnly
import lib.SelfScope
import lib.TypedOnly

fun box(): String {
    val koin = koinApplication { modules(AppModule().module()) }.koin
    val typed = koin.createScope("t", named<LibScope>())
    val namedScope = koin.createScope("n", named("named"))
    val self = koin.createScope("s", named<SelfScope>())

    if (typed.get<TypedOnly>() !== typed.get<TypedOnly>()) return "FAIL: typed scope"
    if (namedScope.get<NamedOnly>() !== namedScope.get<NamedOnly>()) return "FAIL: named scope"
    if (typed.get<ExplicitPair>() !== typed.get<ExplicitPair>()) return "FAIL: explicit pair"
    if (typed.get<LibClock>() !== typed.get<LibClock>()) return "FAIL: top-level function"
    if (typed.getOrNull<LibViewModel>() != null) return "FAIL: a ViewModel became a scoped definition"
    if (koin.getOrNull<BareMarker>() != null) return "FAIL: @Scope with no argument became a definition"
    if (self.getOrNull<SelfScope>() != null) return "FAIL: a class that is its own scope became a definition"
    return "OK"
}
